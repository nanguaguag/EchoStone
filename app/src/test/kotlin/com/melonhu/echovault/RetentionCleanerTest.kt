package com.melonhu.echovault

import com.melonhu.echovault.storage.RetentionCleaner
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SegmentSidecar
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Duration

class RetentionCleanerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = Duration.ofDays(60).toMillis()
    private val cutoff = now - Duration.ofDays(30).toMillis()

    @Test
    fun keepsIndexAndUnverifiedAudioEvenAfterExpiry() {
        val root = temp.newFolder("vault")
        val store = InMemorySegmentStore()
        val expired = record("2026-10-01/expired.opus", cutoff - 1)
        val pin = record("2026-10-02/pinned.opus", cutoff - 2, SegmentRecord.FLAG_PINNED)
        val frozen = record("2026-10-02/frozen.opus", cutoff - 3, SegmentRecord.FLAG_RAM_FLASHBACK)
        val recent = record("2026-10-03/recent.opus", cutoff)
        val records = listOf(expired, pin, frozen, recent)
        val ids = records.associateWith { store.insert(it) }
        records.forEach { file(root, it.relativePath, it.startEpochMs) }
        val orphan = file(root, "2026-10-04/orphan.opus", cutoff - 5)
        val pending = record("2026-10-05/pending.opus", cutoff - 7)
        val pendingFile = file(root, pending.relativePath, pending.startEpochMs)
        val unpublished = File(root, ".capture-amb/20261005_000000_000_amb_0001.opus")
        unpublished.parentFile?.mkdirs()
        SegmentSidecar.write(unpublished, pending)

        RetentionCleaner(root, store, StorageTierManager(temp.root, { root }, { true })) { now }.prune()

        assertTrue(File(root, expired.relativePath).exists())
        store.verified.addAll(records.map { it.segmentUuid })
        RetentionCleaner(root, store, StorageTierManager(temp.root, { root }, { true })) { now }.prune()
        assertNotNull(store.findById(ids.getValue(expired)))
        assertFalse(File(root, "2026-10-01").exists())
        assertTrue(orphan.exists())
        assertTrue(orphan.parentFile?.exists() ?: true)
        assertTrue(pendingFile.exists())
        for (record in listOf(pin, frozen, recent)) {
            assertNotNull(store.findById(ids.getValue(record)))
            assertTrue(File(root, record.relativePath).exists())
        }
        assertEquals(4L, store.countByTier(StorageTier.CE_HOT_VAULT))
    }

    @Test
    fun restoresTombstoneAfterRollbackIfSegmentBecomesPinned() {
        val root = temp.newFolder("vault")
        val store = InMemorySegmentStore()
        val expired = record("2026-10-01/expired.opus", cutoff - 1)
        val id = store.insert(expired)
        val payload = file(root, expired.relativePath, expired.startEpochMs)
        val cleaner = RetentionCleaner(root, store, StorageTierManager(temp.root, { root }, { true })) { now }

        store.verified.add(expired.segmentUuid)
        store.rejectAfterPayloadPrepare = true
        assertThrows(IOException::class.java, cleaner::prune)
        assertFalse(payload.exists())
        assertNotNull(store.findById(id))

        assertTrue(store.setFlags(id, SegmentRecord.FLAG_PINNED))
        store.rejectAfterPayloadPrepare = false
        cleaner.prune()

        assertTrue(payload.exists())
        assertEquals(SegmentRecord.FLAG_PINNED, store.findById(id)?.flags)
        assertEquals(1, payload.parentFile?.listFiles()?.size)
    }

    private fun file(root: File, relative: String, lastModified: Long) = File(root, relative).apply {
        parentFile?.mkdirs()
        writeText("opus")
        check(setLastModified(lastModified))
    }

    private fun record(path: String, start: Long, flags: Int = 0) = SegmentRecord(
        relativePath = path,
        storageTier = StorageTier.CE_HOT_VAULT,
        sourceType = "amb",
        startEpochMs = start,
        durationMs = 20,
        sampleRateHz = 16000,
        channels = 1,
        sizeBytes = 4,
        flags = flags
    )
}
