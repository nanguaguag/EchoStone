package com.melonhu.echovault

import com.melonhu.echovault.boot.MagiskModuleExporter
import com.melonhu.echovault.storage.CallDirection
import com.melonhu.echovault.storage.PeerMetadata
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SegmentSidecar
import com.melonhu.echovault.storage.SegmentStore
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SegmentStoreContractTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun insertQueryUpdateMigrateAndDelete() {
        val store = InMemorySegmentStore()
        val pinned = ceRecord("first", 100).copy(flags = SegmentRecord.FLAG_PINNED)
        val expired = ceRecord("second", 200)
        val current = ceRecord("third", 300)
        val id = store.insert(pinned)
        assertEquals(id, store.insert(pinned))
        store.insert(expired)
        store.insert(current)
        val staged = deRecord("staged", 400)
        store.insert(staged)

        assertEquals(listOf("second", "third"), store.queryRange(200, 400).map { it.segmentUuid })
        assertEquals(listOf("second"), store.queryExpired(300).map { it.segmentUuid })
        assertEquals(listOf("staged", "third"), store.recentSegments(2).map { it.segmentUuid })
        assertEquals(1L, store.countByTier(StorageTier.DE_STAGING))
        assertTrue(store.markTierMigrated("staged", "2026-12-12/003411_000_call_0010.opus"))
        assertEquals(4L, store.countByTier(StorageTier.CE_HOT_VAULT))
        assertTrue(store.setFlags(id, 0))
        assertEquals(2, store.deleteByIds(store.queryExpired(300).map { it.id }))
        assertEquals(2, store.recentSegments(10).size)
    }

    @Test
    fun unlockPublishesAndIndexesSidecarExactlyOnceAfterRetry() {
        val de = temp.newFolder("de")
        val ce = temp.newFolder("ce")
        var unlocked = false
        val storage = StorageTierManager(de, { ce }, { unlocked })
        val store = InMemorySegmentStore()
        val index = SegmentIndex(storage, store)
        val staging = storage.ensureActiveTierDirectories().audioOutputDir
        val opus = opusFixture()
        val record = deRecord("handoff", 1_797_000_000_000L).copy(sizeBytes = opus.size.toLong())
        val audio = File(staging, record.relativePath).apply { writeBytes(opus) }
        index.persist(audio, record)
        assertEquals(record, SegmentSidecar.read(audio))
        assertTrue(index.migrateStaging().isEmpty())
        assertEquals(0L, store.countByTier(StorageTier.CE_HOT_VAULT))

        unlocked = true
        store.rejectInsert = true
        assertTrue(index.migrateStaging().isEmpty())
        assertTrue(audio.exists())
        assertTrue(SegmentSidecar.pathFor(audio).exists())
        store.rejectInsert = false

        val migrated = index.migrateStaging().single()
        val metadata = store.recentSegments(1).single()
        assertEquals(record.copy(id = metadata.id, relativePath = "2026-12-12/${migrated.name}",
            storageTier = StorageTier.CE_HOT_VAULT), metadata)
        assertFalse(audio.exists())
        assertFalse(SegmentSidecar.pathFor(audio).exists())
        assertTrue(index.migrateStaging().isEmpty())
        assertEquals(1L, store.countByTier(StorageTier.CE_HOT_VAULT))
    }

    @Test
    fun peerNumberIsNormalizedSaltedAndRedactedBeforePersistence() {
        val salt = ByteArray(32) { 5 }
        val raw = "+1 (555) 010-0020"
        val peer = PeerMetadata.fromNumber(raw, CallDirection.IN, salt)
        assertTrue(requireNotNull(peer.numberHash).matches(Regex("[a-f0-9]{64}")))
        assertEquals(peer, PeerMetadata.fromNumber("15550100020", CallDirection.IN, salt))
        assertNotEquals(peer.numberHash, PeerMetadata.fromNumber(raw, CallDirection.IN, ByteArray(32)).numberHash)
        assertFalse(peer.displayRedacted.any(Char::isDigit))
        val record = deRecord("peer", 100).copy(
            peerNumberHash = peer.numberHash, peerDisplayRedacted = peer.displayRedacted
        )
        val audio = File(temp.root, record.relativePath)
        SegmentSidecar.write(audio, record)
        val saved = SegmentSidecar.pathFor(audio).readText()
        assertFalse(saved.contains(raw))
        assertFalse(saved.contains("15550100020"))
        assertEquals(record, SegmentSidecar.read(audio))
    }

    @Test
    fun schemaAssetSeparatesAllDdlStatements() {
        val schema = File("src/main/assets/segment_schema.sql").readText()
        val statements = com.melonhu.echovault.storage.SqlcipherSegmentStore.schemaStatements(schema)
        assertTrue(statements.any { it.contains("idx_segments_start_ms") })
        assertTrue(statements.any { it.contains("idx_segments_tier") })
        assertTrue(statements.any { it.contains("place_coords") && it.contains("manual INTEGER NOT NULL DEFAULT 0") })
        for (stmt in statements) {
            if (!stmt.uppercase().startsWith("CREATE TRIGGER")) {
                assertEquals("Each non-trigger DDL chunk must hold exactly one statement: $stmt",
                    1, stmt.count { it == ';' })
            }
        }
    }

    @Test
    fun magiskExporterAbiMappingAndPublicationLockSerialization() {
        assertEquals("arm64", MagiskModuleExporter.libArchDirForAbi("arm64-v8a"))
        assertEquals("x86_64", MagiskModuleExporter.libArchDirForAbi("x86_64"))
        assertEquals(
            "arm64-v8a",
            MagiskModuleExporter.selectPrimaryAbi(setOf("arm64-v8a", "x86_64"), arrayOf("arm64-v8a", "x86_64"))
        )

        val de = temp.newFolder("deLock")
        val ce = temp.newFolder("ceLock")
        val storage = StorageTierManager(de, { ce }, { true })
        val enteredSecond = java.util.concurrent.CountDownLatch(1)
        val firstHolding = java.util.concurrent.CountDownLatch(1)
        val releaseFirst = java.util.concurrent.CountDownLatch(1)
        val overlap = java.util.concurrent.atomic.AtomicBoolean(false)
        val t1 = Thread {
            storage.withPublicationLock {
                firstHolding.countDown()
                releaseFirst.await(2, java.util.concurrent.TimeUnit.SECONDS)
                if (enteredSecond.count == 0L) overlap.set(true)
            }
        }
        val t2 = Thread {
            firstHolding.await(2, java.util.concurrent.TimeUnit.SECONDS)
            storage.withPublicationLock {
                enteredSecond.countDown()
            }
        }
        t1.start()
        t2.start()
        Thread.sleep(60)
        assertEquals(1L, enteredSecond.count)
        releaseFirst.countDown()
        t1.join(2000)
        t2.join(2000)
        assertEquals(0L, enteredSecond.count)
        assertFalse(overlap.get())
    }

    private fun ceRecord(uuid: String, start: Long) = deRecord(uuid, start).copy(
        storageTier = StorageTier.CE_HOT_VAULT,
        relativePath = "2026-12-12/003411_000_call_${start.toString().padStart(4, '0')}.opus"
    )

    private fun deRecord(uuid: String, start: Long) = SegmentRecord(
        segmentUuid = uuid,
        relativePath = "20261212_003411_000_call_0010.opus",
        storageTier = StorageTier.DE_STAGING,
        sourceType = "call",
        startEpochMs = start,
        durationMs = 200,
        sampleRateHz = 16000,
        channels = 2,
        sizeBytes = 900,
        foregroundAppPkg = "com.example.meeting",
        btDeviceName = "Headset",
        wifiSsid = "hashed-network",
        cellId = "coarse-cell"
    )
}

internal class InMemorySegmentStore : SegmentStore {
    private val records = linkedMapOf<String, SegmentRecord>()
    private var sequence = 0L
    var rejectInsert = false
    var rejectAfterPayloadPrepare = false

    override fun insert(record: SegmentRecord): Long {
        if (rejectInsert) throw IOException("Simulated interrupted insert")
        return records.getOrPut(record.segmentUuid) { record.copy(id = ++sequence) }.id
    }

    override fun markTierMigrated(segmentUuid: String, relativePath: String, sizeBytes: Long?): Boolean {
        val record = records[segmentUuid] ?: return false
        records[segmentUuid] = record.copy(
            relativePath = relativePath,
            storageTier = StorageTier.CE_HOT_VAULT,
            sizeBytes = sizeBytes ?: record.sizeBytes
        )
        return true
    }

    override fun queryRange(startInclusiveMs: Long, endExclusiveMs: Long): List<SegmentRecord> =
        ordered().filter { it.startEpochMs in startInclusiveMs until endExclusiveMs }

    override fun queryExpired(beforeMs: Long): List<SegmentRecord> = ordered().filter {
        it.startEpochMs < beforeMs && it.storageTier == StorageTier.CE_HOT_VAULT &&
            it.flags and SegmentRecord.RETENTION_PROTECTED == 0
    }

    override fun findById(id: Long): SegmentRecord? = records.values.firstOrNull { it.id == id }

    override fun pathsInTier(tier: StorageTier): Set<String> =
        records.values.filter { it.storageTier == tier }.map { it.relativePath }.toSet()

    val verified = mutableSetOf<String>()
    private val evicted = mutableSetOf<String>()
    override fun isEvicted(uuid: String) = uuid in evicted

    override fun evictIfVerified(id: Long, cutoffMs: Long, preparePayload: () -> Unit): Boolean {
        val record = queryExpired(cutoffMs).firstOrNull { it.id == id } ?: return false
        if (record.segmentUuid !in verified || isEvicted(record.segmentUuid)) return false
        preparePayload()
        if (rejectAfterPayloadPrepare) throw IOException("Simulated rollback")
        evicted.add(record.segmentUuid)
        return true
    }

    override fun deleteByIds(ids: Collection<Long>): Int {
        val before = records.size
        records.entries.removeIf { it.value.id in ids }
        return before - records.size
    }

    override fun recentSegments(limit: Int): List<SegmentRecord> = ordered().asReversed().take(limit)

    override fun countByTier(tier: StorageTier): Long = records.values.count { it.storageTier == tier }.toLong()

    override fun setFlags(id: Long, flags: Int): Boolean {
        val record = records.values.firstOrNull { it.id == id } ?: return false
        records[record.segmentUuid] = record.copy(flags = flags)
        return true
    }

    private fun ordered(): List<SegmentRecord> = records.values.sortedWith(
        compareBy(SegmentRecord::startEpochMs, SegmentRecord::id)
    )
}
