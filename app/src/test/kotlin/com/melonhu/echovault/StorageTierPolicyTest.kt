package com.melonhu.echovault

import com.melonhu.echovault.storage.RetentionCleanerWorker
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StorageTierPolicyTest {

    @Test
    fun `locked state isolates writes to DE staging and blocks migration`() {
        val tempRoot = Files.createTempDirectory("ev-tier-test").toFile()
        try {
            val deRoot = File(tempRoot, "de")
            val ceRoot = File(tempRoot, "ce")
            var unlocked = false

            val manager = StorageTierManager(
                deRootDir = deRoot,
                ceRootDirProvider = { ceRoot },
                isUserUnlockedProvider = { unlocked }
            )

            val lockedPaths = manager.ensureActiveTierDirectories()
            assertEquals(StorageTier.DE_STAGING, lockedPaths.tier)
            assertTrue(lockedPaths.audioOutputDir.absolutePath.startsWith(deRoot.absolutePath))

            val staged = File(lockedPaths.audioOutputDir, "20261212_003411_000_amb_0001.opus")
            staged.writeText("opus-stub")
            assertEquals(0, manager.migrateDeStagingToCeIfUnlocked())

            unlocked = true
            val migrated = manager.migrateDeStagingToCeIfUnlocked()
            assertEquals(1, migrated)
            assertFalse(staged.exists())

            val expectedCeFile = File(ceRoot, "ce_files/vault/audio/2026-12-12/${staged.name}")
            assertTrue(expectedCeFile.exists())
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
}
