package com.melonhu.echovault.audio

import android.database.sqlite.SQLiteException
import com.melonhu.echovault.audio.nativeengine.NativeCompletedSegment
import com.melonhu.echovault.storage.PeerMetadata
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SegmentSidecar
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.storage.StorageTierPaths
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Commits a sealed native file and its metadata outside the PCM processing call. */
internal class SegmentPublisher(
    private val storage: StorageTierManager,
    private val paths: StorageTierPaths,
    private val index: SegmentIndex,
    private val sourceTag: String,
    @Volatile
    var sleep: Boolean = false
) {
    val tier get() = paths.tier
    val captureDir = File(paths.audioOutputDir, ".capture-$sourceTag")

    fun relativeName(path: String): String {
        val name = File(path).name
        return "${StorageTierManager.dateBucket(name)}/${name.substringAfter('_')}.enc"
    }

    fun sileroModel(): ByteArray? = SileroVadVerifier.load(
        paths.tier == StorageTier.CE_HOT_VAULT, storage::ceModelsDir
    )

    fun prepare(): Boolean = handleStorageFailures {
        storage.prepareKeys(paths.tier)
        Files.createDirectories(captureDir.toPath())
        for (journal in captureDir.listFiles().orEmpty()) {
            if (!journal.name.endsWith(".opus.meta") && !journal.name.endsWith(".opus.enc.meta")) continue
            val staged = File(captureDir, journal.name.removeSuffix(".meta"))
            val record = SegmentSidecar.read(staged) ?: continue
            if (record.storageTier != paths.tier) throw IOException("Unexpected tier")
            if (staged.name.endsWith(".enc")) {
                finish(staged, record)
            } else {
                publishCe(staged, File(paths.audioOutputDir, record.relativePath), record)
            }
        }
    }

    fun publish(
        event: NativeCompletedSegment,
        anchors: CaptureContext,
        peer: PeerMetadata?,
        extraFlags: Int = 0
    ): Boolean {
        val sealed = File(event.filePath)
        val name = sealed.name
        val day = StorageTierManager.dateBucket(name) ?: return false
        if (sealed.parentFile != captureDir || event.sourceTag != sourceTag) return false
        val ce = paths.tier == StorageTier.CE_HOT_VAULT
        val relativePath = (if (ce) "$day/${name.substringAfter('_')}" else name) + ".enc"
        val record = SegmentRecord(
            relativePath = relativePath,
            storageTier = paths.tier,
            sourceType = event.sourceTag,
            startEpochMs = event.startEpochMs,
            durationMs = event.durationMs,
            sampleRateHz = event.sampleRateHz,
            channels = event.channels,
            sizeBytes = event.sizeBytes,
            peerNumberHash = peer?.numberHash,
            peerDisplayRedacted = peer?.displayRedacted,
            foregroundAppPkg = anchors.foregroundAppPkg,
            btDeviceName = anchors.btDeviceName,
            wifiSsid = if (ce) anchors.wifiSsid else null,
            cellId = if (ce) anchors.cellId else null,
            latE5 = if (ce) anchors.latE5 else null,
            lonE5 = if (ce) anchors.lonE5 else null,
            flags = event.flags or extraFlags or (if (sleep) SegmentRecord.FLAG_SLEEP else 0)
        )
        return handleStorageFailures {
            val encrypted = File(captureDir, "$name.enc")
            if (SegmentSidecar.pathFor(encrypted).exists()) throw IOException("Pending segment")
            SegmentSidecar.write(encrypted, record)
            finish(encrypted, record)
        }
    }

    private fun finish(encrypted: File, record: SegmentRecord) {
        val target = File(paths.audioOutputDir, record.relativePath)
        val plain = File(captureDir, encrypted.name.removeSuffix(".enc"))
        if (plain.exists()) {
            if (!encrypted.exists()) storage.sealCapture(plain, encrypted, paths.tier)
            SegmentSidecar.write(encrypted, record.copy(sizeBytes = encrypted.length()))
            Files.delete(plain.toPath())
        }
        val published = SegmentSidecar.read(encrypted) ?: throw IOException("Missing journal")
        if (paths.tier == StorageTier.CE_HOT_VAULT) {
            publishCe(encrypted, target, published)
        } else {
            if (encrypted.exists()) {
                if (target.exists()) throw IOException("Duplicate segment")
                index.persist(target, published)
                Files.move(encrypted.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            Files.deleteIfExists(SegmentSidecar.pathFor(encrypted).toPath())
            if (storage.currentTier() == StorageTier.CE_HOT_VAULT) index.migrateStaging()
        }
    }

    private fun publishCe(sealed: File, target: File, record: SegmentRecord) {
        storage.requireCeAvailable()
        if (sealed.exists()) {
            if (target.exists()) throw IOException("Vault path already exists")
            Files.createDirectories(requireNotNull(target.parentFile).toPath())
            Files.move(sealed.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        if (target.length() != record.sizeBytes) throw IOException("Sealed segment is missing or incomplete")
        index.persist(target, record)
        Files.deleteIfExists(SegmentSidecar.pathFor(sealed).toPath())
    }

    private fun handleStorageFailures(action: () -> Unit): Boolean = try {
        storage.withPublicationLock(action)
        true
    } catch (_: IOException) {
        false
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: java.security.ProviderException) {
        false
    } catch (_: SQLiteException) {
        false
    }
}
