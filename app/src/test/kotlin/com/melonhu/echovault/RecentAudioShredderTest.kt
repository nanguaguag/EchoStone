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
}
