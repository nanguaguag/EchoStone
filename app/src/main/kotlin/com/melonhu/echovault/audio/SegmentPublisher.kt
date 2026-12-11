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
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Commits a sealed native file and its metadata outside the PCM processing call. */
internal class SegmentPublisher(
    private val storage: StorageTierManager,
    private val paths: StorageTierPaths,
    private val index: SegmentIndex,
    private val sourceTag: String
) {
    val captureDir = File(paths.audioOutputDir, ".capture-$sourceTag")

    fun prepare() {
        Files.createDirectories(captureDir.toPath())
        if (paths.tier == StorageTier.CE_HOT_VAULT) {
            captureDir.listFiles { file -> file.name.endsWith(".opus.meta") }.orEmpty().forEach { journal ->
                val staged = File(captureDir, journal.name.removeSuffix(".meta"))
                handleStorageFailures {
                    val record = SegmentSidecar.read(staged) ?: return@handleStorageFailures
                    publishCe(staged, File(paths.audioOutputDir, record.relativePath), record)
                }
            }
        }
    }

    fun publish(event: NativeCompletedSegment, anchors: CaptureContext, peer: PeerMetadata?): Boolean {
        val sealed = File(event.filePath)
        val name = sealed.name
        val day = StorageTierManager.dateBucket(name) ?: return false
        if (sealed.parentFile != captureDir || event.sourceTag != sourceTag) return false
        val ce = paths.tier == StorageTier.CE_HOT_VAULT
        val relativePath = if (ce) "$day/${name.substringAfter('_')}" else name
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
            wifiSsid = anchors.wifiSsid,
            cellId = anchors.cellId,
            flags = event.flags
        )
        return handleStorageFailures {
            val target = File(paths.audioOutputDir, relativePath)
            if (ce) {
                SegmentSidecar.write(sealed, record)
                publishCe(sealed, target, record)
            } else {
                if (target.exists()) throw IOException("Staging path already exists")
                index.persist(target, record)
                Files.move(sealed.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                if (storage.currentTier() == StorageTier.CE_HOT_VAULT) index.migrateStaging()
            }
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
        StorageTierManager.withPublicationLock(action)
        true
    } catch (_: IOException) {
        false
    } catch (_: SQLiteException) {
        false
    }
}
