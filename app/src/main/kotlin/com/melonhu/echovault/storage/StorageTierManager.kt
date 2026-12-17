package com.melonhu.echovault.storage

import android.content.Context
import android.os.UserManager
import com.melonhu.echovault.crypto.DeSealingEnvelope
import com.melonhu.echovault.crypto.HotVaultKeyManager
import com.melonhu.echovault.crypto.atomicWrite
import java.security.GeneralSecurityException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

enum class StorageTier {
    DE_STAGING,
    CE_HOT_VAULT
}

data class StorageTierPaths(
    val tier: StorageTier,
    val configDir: File,
    val audioOutputDir: File
)

/**
 * Enforces Direct Boot DE vs. CE storage isolation.
 * Components running before USER_UNLOCKED must never open CE files.
 */
internal class StorageTierManager(
    private val deRootDir: File,
    private val ceRootDirProvider: () -> File,
    private val isUserUnlockedProvider: () -> Boolean
) {
    internal val deConfigDir get() = File(deRootDir, "de_files/config")
    private val deStagingDir get() = File(deRootDir, "de_files/staging")

    private val publicFile get() = File(deConfigDir, "sealing.pub")
    private val envelope get() = DeSealingEnvelope(publicFile)
    private val manager get() = HotVaultKeyManager({ File(ceFilesRoot(), "ce_files/vault") }, publicFile)
    var keys: () -> HotVaultKeyManager.Keys = {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            throw IOException("Vault wiped")
        }
        requireCeAvailable()
        keyLock.run(deConfigDir) { manager.keys() }
    }
        internal set

    fun <T> withPublicationLock(block: () -> T): T = publication.run(deConfigDir, block)

    fun <T> withKeyLock(block: () -> T): T = keyLock.run(deConfigDir, block)

    fun <T> withDatabaseOpenLock(block: () -> T): T {
        requireCeAvailable()
        return SqlcipherSegmentStore.withOpenLock(ceDatabaseDir(), block)
    }

    fun prepareKeys(tier: StorageTier) {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            throw IOException("Vault wiped")
        }
        if (tier == StorageTier.CE_HOT_VAULT) {
            requireCeAvailable()
            keys()
        } else if (!publicFile.isFile) {
            throw IOException("DE sealing key unavailable")
        }
    }

    fun sealCapture(source: File, target: File, tier: StorageTier) {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            throw IOException("Vault wiped")
        }
        if (target.exists()) throw IOException("Duplicate segment")
        if (tier == StorageTier.DE_STAGING) {
            envelope.seal(source, target)
        } else {
            requireCeAvailable()
            val cipher = keys().audio
            atomicWrite(target) { output ->
                source.inputStream().use { cipher.seal(it, source.length(), output) }
            }
        }
    }

    fun currentTier(): StorageTier =
        if (isUserUnlockedProvider()) StorageTier.CE_HOT_VAULT else StorageTier.DE_STAGING

    fun requireCeAvailable() {
        check(isUserUnlockedProvider()) { "Credential-encrypted storage requires user unlock" }
    }

    fun stagingRoot(): File = deStagingDir

    fun ceModelsDir(): File = File(ceFilesRoot(), "ce_files/models")

    fun ceAudioRoot(): File = File(ceFilesRoot(), "ce_files/vault/audio")

    fun ceDatabaseDir(): File = File(ceFilesRoot(), "ce_files/vault/db")

    private fun ceFilesRoot(): File {
        requireCeAvailable()
        return ceRootDirProvider()
    }

    fun resolveActivePaths(): StorageTierPaths = when (val tier = currentTier()) {
        StorageTier.CE_HOT_VAULT -> StorageTierPaths(tier, deConfigDir, ceAudioRoot())
        StorageTier.DE_STAGING -> StorageTierPaths(tier, deConfigDir, deStagingDir)
    }

    fun ensureActiveTierDirectories(): StorageTierPaths = resolveActivePaths().also { paths ->
        paths.configDir.mkdirs()
        paths.audioOutputDir.mkdirs()
    }

    /**
     * Publishes finalized OggOpus files atomically in CE, then removes the DE copy.
     * Safe no-op if the device is still locked. Call from an I/O worker.
     */
    fun migrateDeStagingToCeIfUnlocked(
        indexPublishedFile: ((source: File, target: File) -> Unit)? = null
    ): List<File> = withPublicationLock {
        if (currentTier() == StorageTier.DE_STAGING) return@withPublicationLock emptyList()
        val staged = deStagingDir.listFiles { file ->
            file.name.isAudioName() && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        }.orEmpty()
        val audioRoot = ceAudioRoot()
        staged.mapNotNull { source ->
            val date = dateBucket(source.name) ?: return@mapNotNull null
            if (indexPublishedFile == null && SegmentSidecar.pathFor(source).exists()) return@mapNotNull null
            try {
                when {
                    source.name.endsWith(".opus.enc") -> migrateEncrypted(source, File(audioRoot, date), indexPublishedFile)
                    isFinalizedOpus(source) -> migrate(source, File(audioRoot, date), indexPublishedFile)
                    else -> null
                }
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: IOException) {
                null // Leave the source in DE so a subsequent migration can retry.
            }
        }
    }

    private fun migrateEncrypted(source: File, dir: File, index: ((File, File) -> Unit)?): File? {
        val keySet = keys()
        val target = File(dir, source.name.substringAfter('_'))
        if (target.exists()) {
            // A previous attempt may have committed CE before the index transaction.
            RandomAccessFile(source, "r").use { de ->
                RandomAccessFile(target, "r").use { ce ->
                    envelope.open(de, keySet.privateKey).use { left ->
                        keySet.audio.open(ce).use { right ->
                            if (left.length != right.length) return null
                            val a = ByteArray(8192)
                            val b = ByteArray(8192)
                            while (true) {
                                val n = left.read(a)
                                if (n < 0) break
                                var read = 0
                                while (read < n) {
                                    val count = right.read(b, read, n - read)
                                    if (count < 0) return null
                                    read += count
                                }
                                if ((0 until n).any { a[it] != b[it] }) return null
                            }
                            if (right.read() != -1) return null
                        }
                    }
                }
            }
        } else {
            envelope.unsealToCeEncrypted(source, target, keySet.privateKey, keySet.audio)
        }
        return finishMigration(source, target, index)
    }

    private fun migrate(
        source: File,
        targetDir: File,
        indexPublishedFile: ((File, File) -> Unit)?
    ): File? {
        Files.createDirectories(targetDir.toPath())
        var target = File(targetDir, source.name.substringAfter('_'))
        while (target.exists()) {
            // A prior copy may have been published before the DE removal completed.
            if (sameContents(source, target)) return finishMigration(source, target, indexPublishedFile)
            val sequence = target.nameWithoutExtension.substringAfterLast('_').toLongOrNull() ?: return null
            val next = (sequence + 1).toString().padStart(4, '0')
            target = File(targetDir, "${target.nameWithoutExtension.substringBeforeLast('_')}_$next.opus")
        }

        val temp = Files.createTempFile(targetDir.toPath(), ".echovault-migration-", ".part")
        try {
            FileOutputStream(temp.toFile()).use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
                output.fd.sync()
            }
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return finishMigration(source, target, indexPublishedFile)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun finishMigration(source: File, target: File, indexPublishedFile: ((File, File) -> Unit)?): File? {
        indexPublishedFile?.invoke(source, target)
        if (!source.delete()) return null
        SegmentSidecar.pathFor(source).delete()
        return target
    }

    private fun sameContents(first: File, second: File): Boolean {
        if (!Files.isRegularFile(second.toPath(), LinkOption.NOFOLLOW_LINKS) || first.length() != second.length()) {
            return false
        }
        return first.inputStream().buffered().use { left ->
            second.inputStream().buffered().use { right ->
                val firstBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
                val secondBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var count = left.read(firstBuffer)
                var identical = true
                while (count > 0 && identical) {
                    val read = right.read(secondBuffer, 0, count)
                    identical = read == count && (0 until count).all { firstBuffer[it] == secondBuffer[it] }
                    count = left.read(firstBuffer)
                }
                identical && right.read() == -1
            }
        }
    }

    companion object {
        private val publication = VaultLock(".vault.lock")
        private val keyLock = VaultLock(".keys.lock")
        private val segmentName = Regex("""(\d{8})_\d{6}_\d{3}_[a-z0-9_]+_\d{4,10}\.opus(?:\.enc)?""")

        fun dateBucket(fileName: String): String? {
            val rawDate = segmentName.matchEntire(fileName)?.groupValues?.get(1) ?: return null
            return try {
                LocalDate.parse(rawDate, DateTimeFormatter.BASIC_ISO_DATE).toString()
            } catch (_: DateTimeParseException) {
                null
            }
        }

        fun create(context: Context): StorageTierManager {
            val deContext = context.createDeviceProtectedStorageContext()
            val userManager = context.getSystemService(UserManager::class.java)
            return StorageTierManager(
                deRootDir = deContext.filesDir,
                ceRootDirProvider = {
                    val appContext = context.applicationContext
                    check(!appContext.isDeviceProtectedStorage) { "Expected the default application context" }
                    appContext.filesDir
                },
                isUserUnlockedProvider = { userManager?.isUserUnlocked == true }
            )
        }

        // A live native recording has no EOS page. Only sealed streams are eligible to move.
        private fun isFinalizedOpus(file: File): Boolean = RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            if (length < 75) return@use false
            val header = ByteArray(36)
            input.readFully(header)
            if (!header.startsWithAscii(0, "OggS") || header[5].toInt() and 2 == 0 ||
                header[26].toInt() != 1 || !header.startsWithAscii(28, "OpusHead")
            ) return@use false

            val tail = ByteArray(minOf(length, 27 + 255 + 255L * 255).toInt())
            input.seek(length - tail.size)
            input.readFully(tail)
            for (start in tail.size - 27 downTo 0) {
                if (!tail.startsWithAscii(start, "OggS") || tail[start + 4] != 0.toByte() ||
                    tail[start + 5].toInt() and 4 == 0
                ) continue
                if (!(14..17).all { tail[start + it] == header[it] }) continue
                val laces = tail[start + 26].toInt() and 0xff
                val data = start + 27 + laces
                if (data > tail.size) continue
                val size = (start + 27 until data).sumOf { tail[it].toInt() and 0xff }
                if (data + size == tail.size && hasValidPageChecksum(tail, start)) return@use true
            }
            false
        }

        private fun ByteArray.startsWithAscii(start: Int, text: String): Boolean =
            text.indices.all { this[start + it] == text[it].code.toByte() }

        private fun hasValidPageChecksum(bytes: ByteArray, start: Int): Boolean {
            var crc = 0
            for (i in start until bytes.size) {
                if (i !in start + 22..start + 25) crc = crc xor ((bytes[i].toInt() and 0xff) shl 24)
                repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x04c11db7 else 0 }
            }
            return (0..3).all { bytes[start + 22 + it] == (crc ushr (it * 8)).toByte() }
        }
    }
}
