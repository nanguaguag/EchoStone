package com.melonhu.echovault

import com.melonhu.echovault.storage.RecentAudioShredder
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SegmentSidecar
import com.melonhu.echovault.storage.StorageTier
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class RecentAudioShredderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun overlapAndOverwriteIncludingPinnedAndRam() {
        val store = InMemorySegmentStore()
        val root = temp.newFolder()
        fun add(start: Long): File {
            val row = SegmentRecord(
                relativePath = "2026-12-12/${start}_amb.opus.enc", storageTier = StorageTier.CE_HOT_VAULT,
                sourceType = "amb", startEpochMs = start, durationMs = 100, sampleRateHz = 16000,
                channels = 1, sizeBytes = 70001, flags = SegmentRecord.RETENTION_PROTECTED
            )
            store.insert(row)
            return File(root, row.relativePath).apply {
                requireNotNull(parentFile).mkdirs()
                writeBytes(ByteArray(70001) { 3 })
            }
        }
        val old = add(99899)
        val edge = add(99900)
        val current = add(1000000)
        val future = add(1000001)
        RandomAccessFile(edge, "r").use { held ->
            RecentAudioShredder.purgeVault(root, store, 1000000)
            assertArrayEquals(ByteArray(70001), ByteArray(70001).also(held::readFully))
        }
        assertFalse(edge.exists())
        assertFalse(current.exists())
        assertTrue(old.exists() && future.exists())
        assertEquals(2L, store.countByTier(StorageTier.CE_HOT_VAULT))
    }

    @Test
    fun stagingSidecarTakesPrecedenceOverModifiedTime() {
        val file = temp.newFile("20261212_123456_123_amb_0001.opus.enc")
        file.writeBytes(ByteArray(99))
        SegmentSidecar.write(file, SegmentRecord(
            relativePath = file.name, storageTier = StorageTier.DE_STAGING, sourceType = "amb",
            startEpochMs = 999999, durationMs = 40, sampleRateHz = 16000, channels = 1, sizeBytes = 99
        ))
        RecentAudioShredder.purgeFiles(temp.root, 1000000)
        assertFalse(file.exists())
        assertFalse(SegmentSidecar.pathFor(file).exists())
    }

    @Test
    fun captureDirectoryOrphanOpusAndPartFilesAreWipedInsideWindow() {
        val captureAmb = temp.newFolder(".capture-amb")
        val orphanOpus = File(captureAmb, "20261212_123456_000_amb_0001.opus").apply {
            writeBytes(ByteArray(128) { 7 })
            setLastModified(950_000L)
        }
        val orphanPart = File(captureAmb, ".seal-123.part").apply {
            writeBytes(ByteArray(64) { 9 })
            setLastModified(960_000L)
        }
        val oldOrphan = File(captureAmb, "20261212_100000_000_amb_0000.opus").apply {
            writeBytes(ByteArray(128) { 5 })
            setLastModified(50_000L)
        }
        val pendingSealed = File(captureAmb, "20261212_123000_000_amb_0002.opus.enc").apply {
            writeBytes(ByteArray(128) { 4 })
            setLastModified(50_000L)
        }
        SegmentSidecar.write(
            pendingSealed,
            SegmentRecord(
                relativePath = pendingSealed.name,
                storageTier = StorageTier.DE_STAGING,
                sourceType = "amb",
                startEpochMs = 40_000L,
                durationMs = 1_000L,
                sampleRateHz = 16000,
                channels = 1,
                sizeBytes = 128L
            )
        )

        RecentAudioShredder.purgeFiles(temp.root, now = 1_002_000L, windowStart = 100_000L)
        assertFalse(orphanOpus.exists())
        assertFalse(orphanPart.exists())
        assertTrue(oldOrphan.exists())
        assertTrue(pendingSealed.exists())
    }

    @Test
    fun purgeVaultRespectsExplicitWindowBoundsForIpcSlack() {
        val store = InMemorySegmentStore()
        val root = temp.newFolder()
        val row = SegmentRecord(
            relativePath = "2026-12-12/1000500_amb.opus.enc",
            storageTier = StorageTier.CE_HOT_VAULT,
            sourceType = "amb",
            startEpochMs = 1_000_500L,
            durationMs = 200L,
            sampleRateHz = 16000,
            channels = 1,
            sizeBytes = 64L
        )
        store.insert(row)
        val file = File(root, row.relativePath).apply {
            requireNotNull(parentFile).mkdirs()
            writeBytes(ByteArray(64) { 2 })
        }
        RecentAudioShredder.purgeVault(root, store, now = 1_002_000L, windowStart = 100_000L)
        assertFalse(file.exists())
        assertEquals(0L, store.countByTier(StorageTier.CE_HOT_VAULT))
    }

    @Test
    fun purgeFilesSkipsOutOfWindowDateDirectories() {
        val oldDateDir = temp.newFolder("2020-01-01")
        val oldFile = File(oldDateDir, "000001_000_amb_0001.opus.enc").apply {
            writeBytes(ByteArray(64) { 1 })
            setLastModified(1_000_000L)
        }
        val currentDateDir = temp.newFolder("1970-01-01")
        val recentOrphan = File(currentDateDir, "001500_000_amb_0002.opus.enc").apply {
            writeBytes(ByteArray(64) { 2 })
            setLastModified(950_000L)
        }
        RecentAudioShredder.purgeFiles(temp.root, now = 1_000_000L, windowStart = 100_000L)
        assertTrue(oldFile.exists())
        assertFalse(recentOrphan.exists())
    }
}
