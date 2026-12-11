package com.melonhu.echovault

import com.melonhu.echovault.storage.RetentionCleanerWorker
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class StorageTierPolicyTest {

    @Test
    fun `locked state isolates writes to DE staging and blocks migration`() {
        val tempRoot = Files.createTempDirectory("ev-tier-test").toFile()
        try {
            val deRoot = File(tempRoot, "de")
            val ceRoot = File(tempRoot, "ce")
            var unlocked = false
            var ceRequests = 0

            val manager = StorageTierManager(
                deRootDir = deRoot,
                ceRootDirProvider = {
                    ceRequests++
                    ceRoot
                },
                isUserUnlockedProvider = { unlocked }
            )

            val lockedPaths = manager.ensureActiveTierDirectories()
            assertEquals(StorageTier.DE_STAGING, lockedPaths.tier)
            assertTrue(lockedPaths.audioOutputDir.absolutePath.startsWith(deRoot.absolutePath))

            val staged = File(lockedPaths.audioOutputDir, "20261212_003411_000_amb_0001.opus")
            staged.writeBytes(opusFixture())
            assertThrows(IllegalStateException::class.java, manager::requireCeAvailable)
            assertThrows(IllegalStateException::class.java) { manager.ceAudioRoot() }
            assertThrows(IllegalStateException::class.java) { manager.ceDatabaseDir() }
            assertTrue(manager.migrateDeStagingToCeIfUnlocked().isEmpty())
            assertEquals(0, ceRequests)

            unlocked = true
            val migrated = manager.migrateDeStagingToCeIfUnlocked()
            assertFalse(staged.exists())

            val expectedCeFile = File(ceRoot, "ce_files/vault/audio/2026-12-12/${staged.name.substringAfter('_')}")
            assertEquals(listOf(expectedCeFile), migrated)
            assertTrue(expectedCeFile.exists())
            assertTrue(manager.migrateDeStagingToCeIfUnlocked().isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `migration leaves empty unsealed corrupt and invalid date entries alone`() {
        val tempRoot = Files.createTempDirectory("ev-tier-test").toFile()
        try {
            val manager = StorageTierManager(File(tempRoot, "de"), { File(tempRoot, "ce") }, { true })
            val staging = File(tempRoot, "de/de_files/staging").apply { mkdirs() }
            val complete = File(staging, "20261212_003411_000_amb_0001.opus").apply { writeBytes(opusFixture()) }
            val skips = listOf(
                "20261212_003411_000_amb_0002.opus" to ByteArray(0),
                "20261212_003411_000_amb_0003.opus" to opusFixture().dropLast(5).toByteArray(),
                "20261212_003411_000_amb_0004.opus" to opusFixture().apply { this[lastIndex] = 42 },
                "20261212_003411_000_amb_0005.part" to opusFixture(),
                "20260230_003411_000_amb_0006.opus" to opusFixture()
            ).map { (name, bytes) -> File(staging, name).apply { writeBytes(bytes) } }
            val bucket = File(manager.ceAudioRoot(), "2026-12-12").apply { mkdirs() }
            val existing = File(bucket, complete.name.substringAfter('_')).apply { writeText("occupied") }
            val result = manager.migrateDeStagingToCeIfUnlocked().single()
            assertEquals("2026-12-12", result.parentFile?.name)
            assertEquals("occupied", existing.readText())
            assertTrue(result.readBytes().contentEquals(opusFixture()))
            assertTrue(skips.all { it.exists() })
            assertFalse(complete.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `retention cleaner deletes files older than 30 days and keeps recent files`() {
        val tempRoot = Files.createTempDirectory("ev-retention-test").toFile()
        try {
            val dayDir = File(tempRoot, "2026-11-01").apply { mkdirs() }
            val oldFile = File(dayDir, "old.opus").apply { writeText("old") }
            val newFile = File(dayDir, "new.opus").apply { writeText("new") }

            val nowMs = 1_797_000_000_000L
            val maxAgeMs = 30L * 24L * 3600L * 1000L
            oldFile.setLastModified(nowMs - maxAgeMs - 5_000L)
            newFile.setLastModified(nowMs - 1_000L)

            val deleted = RetentionCleanerWorker.pruneExpiredAudioFiles(tempRoot, nowMs, maxAgeMs)
            assertEquals(1, deleted)
            assertFalse(oldFile.exists())
            assertTrue(newFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun opusFixture(): ByteArray {
        val head = "OpusHead".toByteArray() + ByteArray(11)
        return page(2, head) + page(0, "OpusTags".toByteArray()) + page(4, byteArrayOf(1, 2, 3))
    }

    private fun page(flags: Int, payload: ByteArray): ByteArray {
        val data = ByteBuffer.allocate(28 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        data.put("OggS".toByteArray()).put(0).put(flags.toByte()).putLong(0).putInt(1)
            .putInt(0).putInt(0).put(1).put(payload.size.toByte()).put(payload)
        var crc = 0
        for (byte in data.array()) {
            crc = crc xor ((byte.toInt() and 0xff) shl 24)
            repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x04c11db7 else 0 }
        }
        data.putInt(22, crc)
        return data.array()
    }
}
