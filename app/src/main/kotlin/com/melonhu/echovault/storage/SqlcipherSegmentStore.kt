package com.melonhu.echovault.storage

import android.content.ContentValues
import com.melonhu.echovault.crypto.ColdArchiveFormat
import android.content.Context
import android.database.DatabaseUtils
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase as LegacyDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.StandardCopyOption
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal const val PRIVACY_FILTER = "storage_tier='CE_HOT' AND relative_path LIKE '%.opus.enc' " +
    "AND (flags & 79)=0 AND sha256_hex IS NULL AND cold_archive_key IS NULL " +
    "AND segment_uuid NOT IN (SELECT segment_uuid FROM evidence_proofs) " +
    "AND segment_uuid NOT IN (SELECT segment_uuid FROM cold_entries)"

internal fun soundMapWhere(wifi: Boolean): String {
    val column = if (wifi) "wifi_ssid" else "cell_id"
    return "$column=? AND start_epoch_ms>=? AND start_epoch_ms<? AND (flags & 4)=0"
}

internal class SqlcipherSegmentStore(context: Context, private val storage: StorageTierManager) : SegmentStore {
    private val connection = lazy { open(context.applicationContext) }
    val transcripts by lazy { TranscriptStore(::readable) }
    val vectors by lazy { VectorSearchStore(::readable) }
    val digests by lazy { DigestStore(::readable) }

    data class SoundMapPoint(
        val key: String,
        val isWifi: Boolean,
        val count: Int,
        val latestEpochMs: Long,
        val lat: Double?,
        val lon: Double?
    )

    fun savePlaceCoord(placeKey: String, latE5: Int, lonE5: Int) {
        writable().execSQL(
            "INSERT OR REPLACE INTO place_coords(place_key,lat_e5,lon_e5,updated_epoch_ms,manual) VALUES(?,?,?,?,1)",
            arrayOf<Any>(placeKey, latE5, lonE5, System.currentTimeMillis())
        )
    }

    fun soundMapPoints(fromMs: Long, untilMs: Long): List<SoundMapPoint> {
        val db = readable()
        val manualCoords = mutableMapOf<String, Pair<Double, Double>>()
        val autoCoords = mutableMapOf<String, Pair<Double, Double>>()
        db.rawQuery(
            "SELECT place_key,lat_e5,lon_e5,manual FROM place_coords",
            emptyArray<String>()
        ).use { c ->
            while (c.moveToNext()) {
                val coord = (c.getInt(1) / 100_000.0) to (c.getInt(2) / 100_000.0)
                if (c.getInt(3) != 0) manualCoords[c.getString(0)] = coord
                else autoCoords[c.getString(0)] = coord
            }
        }
        val args = arrayOf(fromMs.toString(), untilMs.toString())
        fun aggregate(column: String, isWifi: Boolean): List<SoundMapPoint> = db.rawQuery(
            "SELECT $column AS k, count(*) AS cnt, max(start_epoch_ms) AS latest, " +
                "avg(lat_e5) AS avg_lat, avg(lon_e5) AS avg_lon " +
                "FROM $TABLE WHERE $column IS NOT NULL AND (flags & 4)=0 " +
                "AND start_epoch_ms >= ? AND start_epoch_ms < ? " +
                "GROUP BY $column ORDER BY latest DESC LIMIT 48",
            args
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    val anchored = manualCoords[key]
                    val fallback = autoCoords[key]
                    val segLat = if (c.isNull(3)) null else c.getDouble(3) / 100_000.0
                    val segLon = if (c.isNull(4)) null else c.getDouble(4) / 100_000.0
                    add(
                        SoundMapPoint(
                            key = key,
                            isWifi = isWifi,
                            count = c.getInt(1),
                            latestEpochMs = c.getLong(2),
                            lat = anchored?.first ?: segLat ?: fallback?.first,
                            lon = anchored?.second ?: segLon ?: fallback?.second
                        )
                    )
                }
            }
        }
        return (aggregate("cell_id", false) + aggregate("wifi_ssid", true))
            .sortedByDescending { it.latestEpochMs }
    }

    fun soundMap(cell: String, fromMs: Long, untilMs: Long) = query(
        soundMapWhere(cell.startsWith("w")),
        arrayOf(cell, fromMs.toString(), untilMs.toString()), "start_epoch_ms DESC", "100"
    )

    fun related(
        lexical: List<Triple<SegmentRecord, String, Long>>, embedding: FloatArray?,
        digestIds: List<Long> = emptyList(), minTokens: Int = 0
    ): List<Triple<SegmentRecord, String, Long>> {
        val seed = embedding ?: lexical.firstOrNull()?.let { hit ->
            readable().rawQuery(
                "SELECT embedding FROM utterance_vec JOIN transcript_segments t ON t.id=utterance_id " +
                    "WHERE segment_uuid=? AND start_offset_ms=? LIMIT 1",
                arrayOf(hit.first.segmentUuid, hit.third.toString())
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else FloatArray(512).also {
                    java.nio.ByteBuffer.wrap(cursor.getBlob(0)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .asFloatBuffer().get(it)
                }
            }
        }
        val ranked = seed?.let(vectors::nearest).orEmpty()
        val ids = (ranked + digestIds).distinct()
        if (ids.isEmpty()) return lexical
        val sql = "SELECT a.*,t.id AS utterance_id,t.text,t.start_offset_ms FROM transcript_segments t " +
            "JOIN audio_segments a USING(segment_uuid) WHERE a.storage_tier='CE_HOT' AND (a.flags & 4)=0 " +
            "AND t.id IN (" + ids.joinToString(",") { "?" } + ")"
        val hits = readable().rawQuery(sql, ids.map(Long::toString).toTypedArray()).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val record = c.toRecord()
                    val text = c.getString(c.getColumnIndexOrThrow("text"))
                    if (minTokens > 0 && record.asrStatus != 0 && TranscriptTextMetrics.count(text) < minTokens) {
                        continue
                    }
                    put(
                        c.getLong(c.getColumnIndexOrThrow("utterance_id")),
                        Triple(record, text, c.getLong(c.getColumnIndexOrThrow("start_offset_ms")))
                    )
                }
            }
        }
        return HybridSearchEngine.fuse(lexical, ranked.mapNotNull(hits::get), digestIds.mapNotNull(hits::get))
    }

    val health by lazy { HealthTelemetryStore(::readable) }
    fun pendingHealth() = query(
        "storage_tier='CE_HOT' AND (flags & 5)=0 AND segment_uuid NOT IN (SELECT segment_uuid FROM health_events) " +
            "AND segment_uuid NOT IN (SELECT segment_uuid FROM cold_entries WHERE evicted=1)",
        null, "start_epoch_ms DESC", "32"
    )

    val speakers by lazy { SpeakerProfileStore(::readable) }

    data class BoundSpeakerSegment(
        val record: SegmentRecord,
        val excerpt: String,
        val utteranceCount: Int,
        val firstOffsetMs: Long
    )

    fun boundSegmentCountsBySpeaker(): Map<String, Int> {
        val grouped = HashMap<String, HashSet<String>>()
        readable().rawQuery(
            "SELECT DISTINCT t.speaker_label, t.segment_uuid FROM transcript_segments t " +
                "JOIN audio_segments a USING(segment_uuid) " +
                "WHERE (a.flags & 4)=0 AND t.speaker_label IS NOT NULL AND length(trim(t.speaker_label)) > 0",
            emptyArray<String>()
        ).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0)
                val uuid = c.getString(1)
                val key = when {
                    raw.startsWith("本人 · ") -> raw.removePrefix("本人 · ")
                    raw.startsWith("已授权 · ") -> raw.removePrefix("已授权 · ")
                    else -> raw
                }
                grouped.getOrPut(key) { HashSet() }.add(uuid)
            }
        }
        return grouped.mapValues { it.value.size }
    }

    fun segmentsForSpeaker(label: String): List<BoundSpeakerSegment> {
        val selfLabel = "本人 · $label"
        val authLabel = "已授权 · $label"
        val sql = "SELECT a.*, min(t.start_offset_ms) AS first_offset, count(t.id) AS utt_count, " +
            "(SELECT ts.text FROM transcript_segments ts " +
            "WHERE ts.segment_uuid=a.segment_uuid AND ts.speaker_label IN (?,?,?) " +
            "ORDER BY ts.start_offset_ms ASC LIMIT 1) AS excerpt " +
            "FROM $TABLE a JOIN transcript_segments t ON t.segment_uuid=a.segment_uuid " +
            "WHERE (a.flags & 4)=0 AND t.speaker_label IN (?,?,?) " +
            "GROUP BY a.segment_uuid ORDER BY a.start_epoch_ms DESC LIMIT 100"
        val args = arrayOf(label, selfLabel, authLabel, label, selfLabel, authLabel)
        return readable().rawQuery(sql, args).use { c ->
            val offsetIdx = c.getColumnIndexOrThrow("first_offset")
            val countIdx = c.getColumnIndexOrThrow("utt_count")
            val excerptIdx = c.getColumnIndexOrThrow("excerpt")
            buildList {
                while (c.moveToNext()) {
                    add(
                        BoundSpeakerSegment(
                            record = c.toRecord(),
                            excerpt = c.getString(excerptIdx).orEmpty(),
                            utteranceCount = c.getInt(countIdx),
                            firstOffsetMs = c.getLong(offsetIdx)
                        )
                    )
                }
            }
        }
    }

    fun unbindSpeakerFromSegment(segmentUuid: String, label: String): Int {
        val db = writable()
        db.beginTransaction()
        return try {
            val changed = db.compileStatement(
                "UPDATE transcript_segments SET speaker_label=NULL " +
                    "WHERE segment_uuid=? AND (speaker_label=? OR speaker_label=? OR speaker_label=?)"
            ).use { stmt ->
                stmt.bindString(1, segmentUuid)
                stmt.bindString(2, label)
                stmt.bindString(3, "本人 · $label")
                stmt.bindString(4, "已授权 · $label")
                stmt.executeUpdateDelete()
            }
            db.delete("enrollment_queue", "segment_uuid=? AND label=?", arrayOf(segmentUuid, label))
            db.setTransactionSuccessful()
            changed
        } finally {
            db.endTransaction()
        }
    }

    private fun readable(): SQLiteDatabase {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            throw IOException("Vault wiped")
        }
        storage.requireCeAvailable()
        return connection.value
    }

    private fun writable() = readable()

    override fun insert(record: SegmentRecord): Long {
        val database = writable()
        val row = database.insertWithOnConflict(TABLE, null, record.toValues(), SQLiteDatabase.CONFLICT_IGNORE)
        if (row != -1L) {
            val lat = record.latE5
            val lon = record.lonE5
            if (lat != null && lon != null) {
                val now = System.currentTimeMillis()
                val upsertPlaceCoordSql =
                    "INSERT INTO place_coords(place_key,lat_e5,lon_e5,updated_epoch_ms,manual) VALUES(?,?,?,?,0) " +
                        "ON CONFLICT(place_key) DO UPDATE SET lat_e5=excluded.lat_e5," +
                        "lon_e5=excluded.lon_e5,updated_epoch_ms=excluded.updated_epoch_ms WHERE place_coords.manual=0"
                record.cellId?.let {
                    runCatching {
                        database.execSQL(upsertPlaceCoordSql, arrayOf<Any>(it, lat, lon, now))
                    }
                }
                record.wifiSsid?.let {
                    runCatching {
                        database.execSQL(upsertPlaceCoordSql, arrayOf<Any>(it, lat, lon, now))
                    }
                }
            }
            return row
        }
        return database.query(
            TABLE, arrayOf("id"), "segment_uuid = ?", arrayOf(record.segmentUuid), null, null, null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Failed to insert segment metadata" }
            cursor.getLong(0)
        }
    }

    override fun markTierMigrated(segmentUuid: String, relativePath: String, sizeBytes: Long?): Boolean {
        require(CE_PATH.matches(relativePath))
        require(sizeBytes == null || sizeBytes > 0)
        val values = ContentValues().apply {
            put("storage_tier", StorageTier.CE_HOT_VAULT.storageKey)
            put("relative_path", relativePath)
            if (sizeBytes != null) put("size_bytes", sizeBytes)
        }
        return writable().update(TABLE, values, "segment_uuid = ?", arrayOf(segmentUuid)) == 1
    }

    override fun queryRange(startInclusiveMs: Long, endExclusiveMs: Long): List<SegmentRecord> =
        query("start_epoch_ms >= ? AND start_epoch_ms < ?",
            arrayOf(startInclusiveMs.toString(), endExclusiveMs.toString()), "start_epoch_ms ASC, id ASC")

    fun queryOverlappingForShred(windowStartMs: Long, windowEndMs: Long): List<SegmentRecord> =
        query(
            "storage_tier = ? AND start_epoch_ms <= ? AND (start_epoch_ms + duration_ms) >= ?",
            arrayOf(StorageTier.CE_HOT_VAULT.storageKey, windowEndMs.toString(), windowStartMs.toString()),
            "start_epoch_ms ASC, id ASC"
        )

    fun pathsInTierSince(tier: StorageTier, minStartEpochMs: Long): Set<String> = readable().query(
        TABLE, arrayOf("relative_path"), "storage_tier = ? AND start_epoch_ms >= ?",
        arrayOf(tier.storageKey, minStartEpochMs.toString()), null, null, null
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    override fun queryExpired(beforeMs: Long): List<SegmentRecord> = query(
        "$EXPIRED_FILTER AND segment_uuid NOT IN (SELECT segment_uuid FROM cold_entries WHERE evicted=1)",
        expiryArgs(beforeMs),
        "start_epoch_ms ASC, id ASC"
    )

    override fun findById(id: Long): SegmentRecord? =
        query("id = ?", arrayOf(id.toString()), "id ASC", "1").singleOrNull()

    override fun pathsInTier(tier: StorageTier): Set<String> = readable().query(
        TABLE, arrayOf("relative_path"), "storage_tier = ?", arrayOf(tier.storageKey), null, null, null
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    data class Evidence(val audio: ByteArray, val imprint: ByteArray, val request: ByteArray?, val response: ByteArray?)

    fun evidence(uuid: String): Evidence = readable().rawQuery(
        "SELECT audio_digest,imprint,request,response FROM evidence_proofs WHERE segment_uuid=?", arrayOf(uuid)
    ).use {
        check(it.moveToFirst())
        Evidence(it.getBlob(0), it.getBlob(1), if (it.isNull(2)) null else it.getBlob(2),
            if (it.isNull(3)) null else it.getBlob(3))
    }

    fun saveEvidence(uuid: String, sealed: String, audio: ByteArray, request: ByteArray? = null) {
        val db = writable()
        db.beginTransaction()
        try {
            val raw = sealed.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val imprint = com.melonhu.echovault.core.sync.sha256(raw + audio)
            check(db.update(TABLE, ContentValues().apply { put("sha256_hex", sealed) },
                "segment_uuid=? AND (sha256_hex IS NULL OR sha256_hex=?)", arrayOf(uuid, sealed)) == 1)
            db.execSQL("INSERT OR IGNORE INTO evidence_proofs(segment_uuid,audio_digest,imprint,request) VALUES(?,?,?,?)",
                arrayOf<Any?>(uuid, audio, imprint, request))
            if (request != null) {
                db.update("evidence_proofs", ContentValues().apply { put("request", request) },
                    "segment_uuid=? AND response IS NULL", arrayOf(uuid))
            }
            check(evidence(uuid).imprint.contentEquals(imprint))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveToken(uuid: String, imprint: ByteArray, request: ByteArray, response: ByteArray) {
        check(evidence(uuid).imprint.contentEquals(imprint))
        check(writable().update("evidence_proofs", ContentValues().apply {
            put("request", request)
            put("response", response)
        }, "segment_uuid=? AND response IS NULL", arrayOf(uuid)) == 1)
    }

    data class ColdObject(val key: String, val size: Long, val digest: ByteArray, val header: ByteArray)

    fun coldObject(key: String, verified: Boolean): ColdObject? = readable().rawQuery(
        "SELECT object_size,digest,header FROM cold_archives WHERE object_key=? AND verified=?",
        arrayOf(key, if (verified) "1" else "0")
    ).use { if (it.moveToFirst()) ColdObject(key, it.getLong(0), it.getBlob(1), it.getBlob(2)) else null }

    fun pendingObject(day: String): String? = readable().rawQuery(
        "SELECT e.object_key FROM cold_entries e JOIN cold_archives c USING(object_key) " +
            "JOIN audio_segments a USING(segment_uuid) WHERE c.verified=0 AND a.relative_path LIKE ? LIMIT 1",
        arrayOf("$day/%")
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    fun dropUnverifiedArchive(key: String) = storage.withPublicationLock {
        val db = writable()
        db.beginTransaction()
        try {
            if (coldObject(key, false) != null) {
                db.execSQL("DELETE FROM cold_entries WHERE object_key=?", arrayOf(key))
                db.execSQL("DELETE FROM cold_archives WHERE object_key=? AND verified=0", arrayOf(key))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun pendingArchiveKeys(): Set<String> = readable().rawQuery(
        "SELECT object_key FROM cold_archives WHERE verified=0", emptyArray<String>()
    ).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    fun verifyArchive(obj: ColdObject) = storage.withPublicationLock {
        val db = writable()
        db.beginTransaction()
        try {
            val current = checkNotNull(coldObject(obj.key, false))
            check(current.size == obj.size && current.digest.contentEquals(obj.digest))
            val missingOffsets = db.rawQuery(
                "SELECT count(*) FROM cold_entries e LEFT JOIN cold_offsets o USING(segment_uuid) " +
                    "WHERE e.object_key=? AND (o.byte_offset IS NULL OR o.byte_length IS NULL)",
                arrayOf(obj.key)
            ).use { it.moveToFirst(); it.getLong(0) }
            check(missingOffsets == 0L) { "Missing cold offsets for staged archive" }
            db.execSQL(
                "UPDATE audio_segments SET cold_archive_key=?, " +
                    "cold_byte_offset=(SELECT byte_offset FROM cold_offsets e WHERE " +
                    "e.segment_uuid=audio_segments.segment_uuid), " +
                    "cold_byte_length=(SELECT byte_length FROM cold_offsets e WHERE " +
                    "e.segment_uuid=audio_segments.segment_uuid) WHERE segment_uuid IN " +
                    "(SELECT segment_uuid FROM cold_entries WHERE object_key=?)", arrayOf(obj.key, obj.key)
            )
            db.execSQL("UPDATE cold_archives SET verified=1 WHERE object_key=?", arrayOf(obj.key))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun stageArchive(key: String, manifest: ColdArchiveFormat.Manifest, digest: ByteArray, cutoff: Long) =
        storage.withPublicationLock {
            val db = writable()
            db.beginTransaction()
            try {
                val last = manifest.entries.last()
                db.execSQL(
                    "INSERT INTO cold_archives(object_key,header,object_size,digest) VALUES(?,?,?,?)",
                    arrayOf(key, manifest.header, Math.addExact(last.offset, last.length), digest)
                )
                for (entry in manifest.entries) {
                    val uuid = entry.uuid.toString()
                    val row = db.query(
                        TABLE, arrayOf("id"), "segment_uuid=? AND cold_archive_key IS NULL AND $EXPIRED_FILTER",
                        arrayOf(uuid) + expiryArgs(cutoff), null, null, null
                    )
                    row.use { check(it.moveToFirst()) }
                    db.execSQL(
                        "INSERT INTO cold_entries(segment_uuid,object_key,plain_size) VALUES(?,?,?)",
                        arrayOf<Any>(uuid, key, entry.size)
                    )
                    db.execSQL(
                        "INSERT INTO cold_offsets VALUES(?,?,?)",
                        arrayOf<Any>(uuid, entry.offset, entry.length)
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

    override fun evictIfVerified(id: Long, cutoffMs: Long, preparePayload: () -> Unit): Boolean {
        val database = writable()
        database.beginTransaction()
        try {
            val where = "evicted=0 AND object_key IN (SELECT object_key FROM cold_archives WHERE verified=1) " +
                "AND segment_uuid IN (SELECT segment_uuid FROM audio_segments WHERE id=? AND $EXPIRED_FILTER " +
                "AND cold_archive_key=cold_entries.object_key AND cold_byte_offset>=72 AND cold_byte_length>24)"
            val changed = database.update(
                "cold_entries", ContentValues().apply { put("evicted", 1) }, where,
                arrayOf(id.toString()) + expiryArgs(cutoffMs)
            )
            if (changed == 1) preparePayload()
            database.setTransactionSuccessful()
            return changed == 1
        } finally {
            database.endTransaction()
        }
    }

    override fun isEvicted(uuid: String): Boolean = readable().rawQuery(
        "SELECT 1 FROM cold_entries WHERE segment_uuid=? AND evicted=1", arrayOf(uuid)
    ).use { it.moveToFirst() }

    override fun deleteByIds(ids: Collection<Long>): Int {
        if (ids.isEmpty()) return 0
        val database = writable()
        database.beginTransaction()
        return try {
            var deleted = 0
            ids.toSet().chunked(500).forEach { batch ->
                val placeholders = batch.joinToString(",") { "?" }
                deleted += database.delete(TABLE, "id IN ($placeholders)", batch.map(Long::toString).toTypedArray())
            }
            database.execSQL(TranscriptStore.PRUNE)
            database.setTransactionSuccessful()
            deleted
        } finally {
            database.endTransaction()
        }
    }

    /** Atomically deletes shredded segments and associated classroom/location metadata inside the window. */
    fun deleteForShred(ids: Collection<Long>, windowStartMs: Long, windowEndMs: Long): Int {
        val database = writable()
        database.beginTransaction()
        return try {
            var deleted = 0
            ids.toSet().chunked(500).forEach { batch ->
                val placeholders = batch.joinToString(",") { "?" }
                deleted += database.delete(TABLE, "id IN ($placeholders)", batch.map(Long::toString).toTypedArray())
            }
            val windowArgs = arrayOf(windowStartMs.toString(), windowEndMs.toString())
            database.delete("classroom_notes", "created_epoch_ms >= ? AND created_epoch_ms <= ?", windowArgs)
            database.delete("place_coords", "updated_epoch_ms >= ? AND updated_epoch_ms <= ?", windowArgs)
            database.execSQL(TranscriptStore.PRUNE)
            database.setTransactionSuccessful()
            deleted
        } finally {
            database.endTransaction()
        }
    }

    /** Removes local CE index rows whose audio file no longer exists and has no cold-archive copy. */
    fun pruneMissingLocalSegments(audioRoot: File): Int = storage.withPublicationLock {
        val db = writable()
        db.beginTransaction()
        try {
            val missingIds = ArrayList<Long>()
            db.rawQuery(
                "SELECT id, relative_path FROM $TABLE WHERE storage_tier=? AND cold_archive_key IS NULL " +
                    "AND segment_uuid NOT IN (SELECT segment_uuid FROM cold_entries WHERE evicted=1)",
                arrayOf(StorageTier.CE_HOT_VAULT.storageKey)
            ).use { c ->
                while (c.moveToNext()) {
                    val rel = c.getString(1)
                    if (rel.isNullOrBlank() || !File(audioRoot, rel).exists()) missingIds.add(c.getLong(0))
                }
            }
            var deleted = 0
            missingIds.toSet().chunked(500).forEach { batch ->
                val placeholders = batch.joinToString(",") { "?" }
                val confirmedIds = ArrayList<Long>(batch.size)
                db.rawQuery(
                    "SELECT id, relative_path FROM $TABLE WHERE id IN ($placeholders) " +
                        "AND storage_tier=? AND cold_archive_key IS NULL",
                    (batch.map(Long::toString) + StorageTier.CE_HOT_VAULT.storageKey).toTypedArray()
                ).use { c ->
                    while (c.moveToNext()) {
                        val rel = c.getString(1)
                        if (rel.isNullOrBlank() || !File(audioRoot, rel).exists()) {
                            confirmedIds.add(c.getLong(0))
                        }
                    }
                }
                if (confirmedIds.isNotEmpty()) {
                    val confirmedPh = confirmedIds.joinToString(",") { "?" }
                    deleted += db.delete(TABLE, "id IN ($confirmedPh)", confirmedIds.map(Long::toString).toTypedArray())
                }
            }
            if (deleted > 0) db.execSQL(TranscriptStore.PRUNE)
            db.setTransactionSuccessful()
            deleted
        } finally {
            db.endTransaction()
        }
    }

    override fun recentSegments(limit: Int): List<SegmentRecord> {
        require(limit >= 0)
        return query(null, null, "start_epoch_ms DESC, id DESC", limit.toString())
    }

    override fun countByTier(tier: StorageTier): Long =
        readable().rawQuery("SELECT count(*) FROM $TABLE WHERE storage_tier = ?", arrayOf(tier.storageKey))
            .use { cursor ->
                check(cursor.moveToFirst())
                cursor.getLong(0)
            }

    fun byUuid(uuid: String) =
        query("segment_uuid=? AND (flags & 4)=0", arrayOf(uuid), "id", "1").firstOrNull()

    fun facets(speakers: Boolean): List<String> {
        if (!speakers) {
            return readable().rawQuery(
                "SELECT DISTINCT cell_id FROM audio_segments WHERE (flags & 4)=0 AND cell_id IS NOT NULL ORDER BY 1 LIMIT 24",
                emptyArray<String>()
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        }
        val activeProfiles = readable().rawQuery(
            "SELECT label FROM speaker_profiles", emptyArray<String>()
        ).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
        val raw = readable().rawQuery(
            "SELECT DISTINCT t.speaker_label FROM transcript_segments t " +
                "JOIN audio_segments a USING(segment_uuid) " +
                "WHERE (a.flags & 4)=0 AND t.speaker_label IS NOT NULL AND length(trim(t.speaker_label)) > 0 ORDER BY 1 LIMIT 48",
            emptyArray<String>()
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        return raw.filter { label ->
            when {
                label.startsWith("本人 · ") -> label.removePrefix("本人 · ") in activeProfiles
                label.startsWith("已授权 · ") -> label.removePrefix("已授权 · ") in activeProfiles
                else -> true
            }
        }.take(24)
    }

    fun wifiPlaces() = readable().rawQuery(
        "SELECT DISTINCT wifi_ssid FROM audio_segments WHERE wifi_ssid IS NOT NULL " +
            "AND (flags & 4)=0 ORDER BY 1 LIMIT 24",
        emptyArray<String>()
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    fun conflictUuids(): Set<String> = readable().rawQuery(
        "SELECT DISTINCT t.segment_uuid FROM transcript_segments t " +
            "JOIN audio_segments a USING(segment_uuid) " +
            "WHERE (a.flags & 4)=0 AND t.emotion_tag='ANGRY' LIMIT 200",
        emptyArray<String>()
    ).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    data class TimelinePage(
        val items: List<Triple<SegmentRecord, String, Long>>,
        val nextRawOffset: Int,
        val hasMore: Boolean
    )

    private fun buildTimelineSql(
        term: String,
        source: String?,
        emotion: String?,
        anchor: String?,
        speaker: String?,
        cell: String?,
        inspirationOnly: Boolean,
        fromMs: Long,
        untilMs: Long,
        pinnedOnly: Boolean,
        fetchLimit: Int,
        offset: Int
    ): Triple<String, Array<String>, Boolean> {
        val args = mutableListOf<String>()
        val queryTerm = term.trim()
        val fts = queryTerm.codePointCount(0, queryTerm.length) >= 3
        val browsingAll = queryTerm.isEmpty() && emotion == null && speaker == null
        val sql = buildString {
            if (browsingAll) {
                append(
                    "SELECT a.*,t.text,t.start_offset_ms," +
                        "(SELECT group_concat(ts.text, ' ') FROM transcript_segments ts WHERE ts.segment_uuid=a.segment_uuid) AS full_text " +
                        "FROM audio_segments a " +
                        "LEFT JOIN transcript_segments t ON t.segment_uuid=a.segment_uuid AND t.utterance_index=0 "
                )
            } else {
                append("SELECT a.*,t.text,t.start_offset_ms,t.text AS full_text FROM audio_segments a ")
                append("JOIN transcript_segments t ON t.segment_uuid=a.segment_uuid ")
            }
            if (fts) append("JOIN transcript_fts ON transcript_fts.rowid=t.id ")
            append("WHERE a.storage_tier='CE_HOT' AND (a.flags & 4)=0 ")
            if (inspirationOnly) {
                append("AND (a.flags & ${SegmentRecord.FLAG_INSPIRATION})!=0 ")
            }
            if (pinnedOnly) {
                append("AND (a.flags & ${SegmentRecord.FLAG_PINNED})!=0 ")
            }
            if (queryTerm.isNotEmpty()) {
                append(if (fts) "AND transcript_fts MATCH ? " else "AND instr(lower(t.text),lower(?))>0 ")
                args.add(if (fts) TranscriptStore.quotePhrase(queryTerm) else queryTerm)
            }
            if (source != null) {
                append("AND a.source_type=? ")
                args.add(source)
            }
            if (emotion != null) {
                append("AND t.emotion_tag=? ")
                args.add(emotion)
            }
            if (speaker != null) {
                append("AND t.speaker_label=? ")
                args.add(speaker)
            }
            if (cell != null) {
                append(if (cell.startsWith("w")) "AND a.wifi_ssid=? " else "AND a.cell_id=? ")
                args.add(cell)
            }
            if (anchor != null) {
                append("AND (a.foreground_app_pkg=? OR a.bt_device_name=?) ")
                args.add(anchor)
                args.add(anchor)
            }
            if (fromMs > 0L) {
                append("AND (a.start_epoch_ms + coalesce(t.start_offset_ms,0)) >= ? ")
                args.add(fromMs.toString())
            }
            if (untilMs < Long.MAX_VALUE) {
                append("AND (a.start_epoch_ms + coalesce(t.start_offset_ms,0)) < ? ")
                args.add(untilMs.toString())
            }
            append("ORDER BY ")
            if (fts) append("bm25(transcript_fts),")
            append("a.start_epoch_ms DESC,t.utterance_index LIMIT $fetchLimit")
            if (offset > 0) append(" OFFSET $offset")
        }
        return Triple(sql, args.toTypedArray(), browsingAll)
    }

    fun timeline(
        term: String, source: String?, emotion: String?, anchor: String?,
        speaker: String? = null, cell: String? = null, inspirationOnly: Boolean = false,
        fromMs: Long = 0L, untilMs: Long = Long.MAX_VALUE, pinnedOnly: Boolean = false,
        minTokens: Int = 0
    ): List<Triple<SegmentRecord, String, Long>> = timelinePage(
        term = term, source = source, emotion = emotion, anchor = anchor, speaker = speaker,
        cell = cell, inspirationOnly = inspirationOnly, fromMs = fromMs, untilMs = untilMs,
        pinnedOnly = pinnedOnly, minTokens = minTokens, rawOffset = 0, pageSize = 100
    ).items

    fun timelinePage(
        term: String, source: String?, emotion: String?, anchor: String?,
        speaker: String? = null, cell: String? = null, inspirationOnly: Boolean = false,
        fromMs: Long = 0L, untilMs: Long = Long.MAX_VALUE, pinnedOnly: Boolean = false,
        minTokens: Int = 0, rawOffset: Int = 0, pageSize: Int = 50
    ): TimelinePage {
        require(rawOffset >= 0 && pageSize > 0)
        val collected = ArrayList<Triple<SegmentRecord, String, Long>>(pageSize)
        var cursorOffset = rawOffset
        var offsetAfterLast = rawOffset
        var foundMore = false
        val batchSize = maxOf(pageSize * 3, 180)
        while (!foundMore) {
            val (sql, args, browsingAll) = buildTimelineSql(
                term = term, source = source, emotion = emotion, anchor = anchor, speaker = speaker,
                cell = cell, inspirationOnly = inspirationOnly, fromMs = fromMs, untilMs = untilMs,
                pinnedOnly = pinnedOnly, fetchLimit = batchSize, offset = cursorOffset
            )
            var rowsInBatch = 0
            readable().rawQuery(sql, args).use { c ->
                val textIdx = c.getColumnIndexOrThrow("text")
                val fullIdx = c.getColumnIndexOrThrow("full_text")
                val startIdx = c.getColumnIndexOrThrow("start_offset_ms")
                while (c.moveToNext()) {
                    rowsInBatch++
                    cursorOffset++
                    val record = c.toRecord()
                    val snippet = c.getString(textIdx).orEmpty()
                    val fullText = c.getString(fullIdx).orEmpty()
                    if (minTokens > 0 && record.asrStatus != 0 &&
                        (record.flags and SegmentRecord.FLAG_RAM_FLASHBACK) == 0
                    ) {
                        val candidate = if (browsingAll) fullText else snippet
                        if (TranscriptTextMetrics.count(candidate) < minTokens) continue
                    }
                    val displayText = if (browsingAll) {
                        fullText.trim().ifBlank { snippet }.take(200)
                    } else {
                        snippet.ifBlank { fullText.take(120) }
                    }
                    if (collected.size < pageSize) {
                        collected.add(Triple(record, displayText, c.getLong(startIdx)))
                        offsetAfterLast = cursorOffset
                    } else {
                        foundMore = true
                        break
                    }
                }
            }
            if (foundMore || rowsInBatch < batchSize) break
        }
        return TimelinePage(
            items = collected,
            nextRawOffset = if (foundMore) offsetAfterLast else cursorOffset,
            hasMore = foundMore
        )
    }

    fun anchors(): List<String> = readable().rawQuery(
        "SELECT foreground_app_pkg FROM audio_segments WHERE (flags & 4)=0 AND foreground_app_pkg IS NOT NULL " +
            "UNION SELECT bt_device_name FROM audio_segments WHERE (flags & 4)=0 AND bt_device_name IS NOT NULL LIMIT 30",
        emptyArray<String>()
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    fun privacyCandidates(after: Long) =
        query("$PRIVACY_FILTER AND id>?", arrayOf(after.toString()), "id", "32")

    fun markPrivacyReviewed(row: SegmentRecord, profiles: List<Voice>) {
        val db = writable()
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("flags", row.flags or SegmentRecord.FLAG_REDACTED)
            }
            val where = "$PRIVACY_FILTER AND segment_uuid=? AND flags=? AND size_bytes=? AND relative_path=?"
            val args = arrayOf(row.segmentUuid, row.flags.toString(), row.sizeBytes.toString(), row.relativePath)
            val current = speakers.list()
            val unchanged = current.isNotEmpty() && current.size == profiles.size &&
                current.zip(profiles).all { (a, b) -> a.label == b.label && a.embedding.contentEquals(b.embedding) }
            if (unchanged && db.update(TABLE, values, where, args) == 1) {
                db.setTransactionSuccessful()
            }
        } finally {
            db.endTransaction()
        }
    }

    fun commitPrivacy(row: SegmentRecord, path: String, bytes: Long, profiles: List<Voice>, publish: () -> Unit) {
        val db = writable()
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("relative_path", path)
                put("size_bytes", bytes)
                put("flags", row.flags or SegmentRecord.FLAG_REDACTED)
                put("channels", 1)
                put("sample_rate_hz", 16000)
                put("asr_status", 0)
            }
            val where = "$PRIVACY_FILTER AND segment_uuid=? AND flags=? AND size_bytes=? AND relative_path=?"
            val args = arrayOf(row.segmentUuid, row.flags.toString(), row.sizeBytes.toString(), row.relativePath)
            val current = speakers.list()
            val unchanged = current.isNotEmpty() && current.size == profiles.size &&
                current.zip(profiles).all { (a, b) -> a.label == b.label && a.embedding.contentEquals(b.embedding) }
            if (unchanged && db.update(TABLE, values, where, args) == 1) {
                // Remove old unenrolled transcripts, FTS rows, embeddings (cascade), and derived health/coach rows.
                val uuidArg = arrayOf(row.segmentUuid)
                db.delete("transcript_segments", "segment_uuid=?", uuidArg)
                db.execSQL(TranscriptStore.PRUNE)
                db.delete("health_events", "segment_uuid=?", uuidArg)
                db.delete("communication_coach_metrics", "segment_uuid=?", uuidArg)
                publish()
                db.setTransactionSuccessful()
            }
        } finally {
            db.endTransaction()
        }
    }

    fun pendingAsr(newestFirst: Boolean = false) = query(
        "storage_tier='CE_HOT' AND asr_status=0 AND (flags & 5)=0",
        null,
        if (newestFirst) "start_epoch_ms DESC, id DESC" else "start_epoch_ms ASC, id ASC",
        "32"
    )

    data class AiPipelineCounts(
        val asrDone: Int = 0,
        val asrTotal: Int = 0,
        val speakerEnrolled: Int = 0,
        val speakerPending: Int = 0,
        val healthDone: Int = 0,
        val healthTotal: Int = 0,
        val vectorDone: Int = 0,
        val vectorTotal: Int = 0,
        val digestDoneCount: Int = 0,
        val digestTotalCount: Int = 0,
        val latestSegmentId: Long = 0L
    )

    fun aiPipelineCounts(): AiPipelineCounts {
        fun singleInt(sql: String, args: Array<String> = emptyArray()): Int =
            readable().rawQuery(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        fun singleLong(sql: String, args: Array<String> = emptyArray()): Long =
            readable().rawQuery(sql, args).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        val asrTotal = singleInt("SELECT count(*) FROM audio_segments WHERE storage_tier='CE_HOT' AND (flags & 5)=0")
        val asrDone = singleInt("SELECT count(*) FROM audio_segments WHERE storage_tier='CE_HOT' AND (flags & 5)=0 AND asr_status!=0")
        val speakerEnrolled = singleInt("SELECT count(*) FROM speaker_profiles")
        val speakerPending = singleInt(
            "SELECT count(*) FROM enrollment_queue JOIN audio_segments USING(segment_uuid) WHERE flags & 2 != 0"
        )
        val healthTotal = singleInt(
            "SELECT count(*) FROM audio_segments WHERE storage_tier='CE_HOT' AND (flags & 5)=0 " +
                "AND segment_uuid NOT IN (SELECT segment_uuid FROM cold_entries WHERE evicted=1)"
        )
        val healthDone = singleInt(
            "SELECT count(*) FROM audio_segments WHERE storage_tier='CE_HOT' AND (flags & 5)=0 " +
                "AND segment_uuid IN (SELECT segment_uuid FROM health_events) " +
                "AND segment_uuid NOT IN (SELECT segment_uuid FROM cold_entries WHERE evicted=1)"
        )
        val vectorTotal = singleInt("SELECT count(*) FROM transcript_segments")
        val vectorDone = singleInt("SELECT count(*) FROM utterance_vec")
        val recentDigests = digests.recentDigestStatus(lookbackDays = 7)
        val digestTotalCount = recentDigests.size
        val digestDoneCount = recentDigests.count { it.second }
        val latestSegmentId = singleLong("SELECT coalesce(max(id), 0) FROM audio_segments WHERE storage_tier='CE_HOT' AND (flags & 4)=0")
        return AiPipelineCounts(
            asrDone = asrDone,
            asrTotal = asrTotal,
            speakerEnrolled = speakerEnrolled,
            speakerPending = speakerPending,
            healthDone = healthDone,
            healthTotal = healthTotal,
            vectorDone = vectorDone,
            vectorTotal = vectorTotal,
            digestDoneCount = digestDoneCount,
            digestTotalCount = digestTotalCount,
            latestSegmentId = latestSegmentId
        )
    }

    fun pendingAsrCount(): Int = readable().rawQuery(
        "SELECT count(*) FROM audio_segments WHERE storage_tier='CE_HOT' AND asr_status=0 AND (flags & 5)=0",
        emptyArray()
    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun skipAsr(id: Long) {
        writable().execSQL("UPDATE audio_segments SET asr_status=2 WHERE id=? AND asr_status=0", arrayOf(id))
    }

    fun uuidForPath(relative: String): String? = readable().rawQuery(
        "SELECT segment_uuid FROM audio_segments WHERE relative_path=? AND storage_tier='CE_HOT'", arrayOf(relative)
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    fun vaultTotals(): Pair<Long, Long> = readable().rawQuery(
        "SELECT count(*), coalesce(sum(size_bytes), 0) FROM $TABLE WHERE storage_tier = ?",
        arrayOf(StorageTier.CE_HOT_VAULT.storageKey)
    ).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getLong(0) to cursor.getLong(1)
    }

    fun visibleSegmentCount(): Long = readable().rawQuery(
        "SELECT count(*) FROM $TABLE WHERE (flags & 4) = 0",
        null
    ).use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0) else 0L
    }

    data class DayAudioBar(
        val date: LocalDate,
        val label: String,
        val fullLabel: String,
        val totalDurationMs: Long,
        val totalSegments: Int,
        val words: Long,
        val sourceDurationsMs: Map<String, Long>,
        val sourceCounts: Map<String, Int>
    )

    data class HourAudioBar(
        val hour: Int,
        val label: String,
        val fullLabel: String,
        val totalDurationMs: Long,
        val totalSegments: Int,
        val sourceDurationsMs: Map<String, Long>,
        val sourceCounts: Map<String, Int>
    )

    data class HeatmapDayCell(
        val date: LocalDate,
        val totalDurationMs: Long,
        val totalSegments: Int,
        val sourceDurationsMs: Map<String, Long>,
        val sourceCounts: Map<String, Int>
    )

    data class ThirtyDayAudioStats(
        val today: LocalDate,
        val todayDurationMs: Long,
        val todaySegments: Int,
        val todayWords: Long,
        val totalDurationMs: Long,
        val totalSegments: Int,
        val totalWords: Long,
        val currentStreakDays: Int,
        val maxStreakDays: Int,
        val days: List<DayAudioBar>,
        val hours: List<HourAudioBar>,
        val peakHourRange: String,
        val heatmapWeeks: Int = 52,
        val heatmapColumns: List<List<HeatmapDayCell>> = emptyList(),
        val heatmapMaxDurationMsPerDay: Long = 0L,
        val heatmapMaxCountPerDay: Int = 0,
        val heatmapTopSources: List<Pair<String, Int>> = emptyList()
    )

    internal data class RawSegmentStat(
        val startEpochMs: Long,
        val durationMs: Long,
        val sourceType: String,
        val charCount: Long
    )

    fun thirtyDayAudioStats(today: LocalDate = LocalDate.now()): ThirtyDayAudioStats {
        val zone = ZoneId.systemDefault()
        val heatmapWeeks = 52
        val heatmapEndDate = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        val heatmapStartDate = heatmapEndDate.minusDays(heatmapWeeks * 7L - 1L)
        val thirtyStartDate = today.minusDays(29)
        val queryStartDate = if (heatmapStartDate.isBefore(thirtyStartDate)) heatmapStartDate else thirtyStartDate
        val queryStartMs = queryStartDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val thirtyStartMs = thirtyStartDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val windowEndMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val db = readable()
        val wordsByUuid = HashMap<String, Long>()
        db.rawQuery(
            "SELECT t.segment_uuid, coalesce(sum(length(trim(t.text))), 0) " +
                "FROM transcript_segments t JOIN audio_segments a USING(segment_uuid) " +
                "WHERE (a.flags & 4)=0 AND a.start_epoch_ms>=? AND a.start_epoch_ms<? " +
                "GROUP BY t.segment_uuid",
            arrayOf(thirtyStartMs.toString(), windowEndMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                wordsByUuid[c.getString(0)] = c.getLong(1)
            }
        }
        val rows = db.rawQuery(
            "SELECT segment_uuid, start_epoch_ms, duration_ms, source_type " +
                "FROM $TABLE WHERE (flags & 4)=0 AND start_epoch_ms>=? AND start_epoch_ms<? " +
                "ORDER BY start_epoch_ms ASC",
            arrayOf(queryStartMs.toString(), windowEndMs.toString())
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val uuid = c.getString(0)
                    add(
                        RawSegmentStat(
                            startEpochMs = c.getLong(1),
                            durationMs = c.getLong(2).coerceAtLeast(0L),
                            sourceType = c.getString(3) ?: "amb",
                            charCount = wordsByUuid[uuid] ?: 0L
                        )
                    )
                }
            }
        }
        return computeThirtyDayAudioStats(today, zone, rows, heatmapWeeks = heatmapWeeks)
    }

    override fun setFlags(id: Long, flags: Int): Boolean =
        writable().update(TABLE, ContentValues().apply { put("flags", flags) }, "id = ?", arrayOf(id.toString())) == 1

    override fun close() {
        if (connection.isInitialized()) connection.value.close()
    }

    private fun query(where: String?, args: Array<String>?, order: String, limit: String? = null): List<SegmentRecord> =
        readable().query(TABLE, null, where, args, null, null, order, limit).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toRecord())
            }
        }

    private fun open(context: Context): SQLiteDatabase = openLock.run(storage.ceDatabaseDir()) {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            throw IOException("Vault wiped")
        }
        storage.requireCeAvailable()
        System.loadLibrary("sqlcipher")
        val dir = storage.ceDatabaseDir()
        Files.createDirectories(dir.toPath())
        val legacy = File(dir, "echovault.db")
        val target = File(dir, "vault.db")
        val key = VaultDatabaseKeyProvider(storage).load(target.exists())
        try {
            if (!target.exists()) {
                val temp = File(dir, "vault.import")
                LegacyDatabase.deleteDatabase(temp)
                connect(temp, key).use { db ->
                    db.beginTransaction()
                    try {
                        val schema = context.assets.open("segment_schema.sql").bufferedReader().use { it.readText() }
                        schemaStatements(schema).forEach { db.execSQL(it) }
                        if (legacy.exists()) importRows(legacy, db)
                        db.version = 13
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                RandomAccessFile(temp, "rw").use { it.fd.sync() }
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            val db = connect(target, key)
            try {
                if (db.version in 2..12) {
                    db.beginTransaction()
                    try {
                        val schema = context.assets.open("segment_schema.sql").bufferedReader().use { it.readText() }
                        schemaStatements(schema).forEach { db.execSQL(it) }
                        fun hasColumn(table: String, col: String): Boolean =
                            db.rawQuery("PRAGMA table_info($table)", emptyArray<String>()).use { c ->
                                var found = false
                                while (c.moveToNext()) {
                                    if (c.getString(1) == col) found = true
                                }
                                found
                            }
                        if (!hasColumn("health_events", "bruxism")) {
                            db.execSQL("ALTER TABLE health_events ADD COLUMN bruxism INTEGER NOT NULL DEFAULT 0")
                        }
                        if (!hasColumn("audio_segments", "lat_e5")) {
                            db.execSQL("ALTER TABLE audio_segments ADD COLUMN lat_e5 INTEGER")
                        }
                        if (!hasColumn("audio_segments", "lon_e5")) {
                            db.execSQL("ALTER TABLE audio_segments ADD COLUMN lon_e5 INTEGER")
                        }
                        if (!hasColumn("daily_digest", "updated_epoch_ms")) {
                            db.execSQL("ALTER TABLE daily_digest ADD COLUMN updated_epoch_ms INTEGER NOT NULL DEFAULT 0")
                        }
                        if (!hasColumn("place_coords", "manual")) {
                            db.execSQL("ALTER TABLE place_coords ADD COLUMN manual INTEGER NOT NULL DEFAULT 0")
                        }
                        db.execSQL("DROP VIEW IF EXISTS daily_health_metrics")
                        db.execSQL(
                            "CREATE VIEW daily_health_metrics AS " +
                                "SELECT substr(relative_path,1,10) AS day, sum(snore) AS snore, sum(cough) AS cough, " +
                                "sum(sneeze) AS sneeze, sum(gaps) AS gaps, sum(bruxism) AS bruxism, " +
                                "coalesce(sum(exposure_ms), 0) AS exposure_ms " +
                                "FROM health_events JOIN audio_segments USING(segment_uuid) WHERE (flags & 4)=0 GROUP BY day"
                        )
                        db.version = 13
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                if (db.version != 13) throw IOException("Unsupported encrypted schema")
                if (legacy.exists() && !LegacyDatabase.deleteDatabase(legacy)) {
                    throw IOException("Legacy database cleanup failed")
                }
                db
            } catch (failure: Exception) {
                db.close()
                throw failure
            }
        } finally {
            key.fill(0)
        }
    }

    private fun connect(file: File, key: ByteArray): SQLiteDatabase {
        // Override the default destructive corruption handler, including wrong-key opens.
        val db = SQLiteDatabase.openOrCreateDatabase(file, key.clone(), null) { _, error -> throw error }
        try {
            db.rawQuery(BUSY_TIMEOUT, emptyArray<String>()).use {
                if (!it.moveToFirst() || it.getInt(0) != 5000) throw IOException("Database timeout unavailable")
            }
            db.setForeignKeyConstraintsEnabled(true)
            db.rawQuery("PRAGMA journal_mode=DELETE", emptyArray<String>()).use {
                if (!it.moveToFirst() || !it.getString(0).equals("delete", true)) throw IOException("Unsafe journal")
            }
            return db
        } catch (failure: Exception) {
            db.close()
            throw failure
        }
    }

    private fun importRows(legacy: File, db: SQLiteDatabase) {
        LegacyDatabase.openDatabase(legacy.path, null, LegacyDatabase.OPEN_READONLY, {
            throw IOException("Legacy database corruption")
        }).use { old ->
            val count = DatabaseUtils.queryNumEntries(old, TABLE)
            old.rawQuery("SELECT * FROM audio_segments ORDER BY id", null).use { rows ->
                while (rows.moveToNext()) {
                    val values = ContentValues()
                    DatabaseUtils.cursorRowToContentValues(rows, values)
                    db.insertOrThrow(TABLE, null, values)
                }
            }
            db.rawQuery("SELECT count(*) FROM audio_segments", emptyArray<String>()).use {
                if (!it.moveToFirst() || it.getLong(0) != count) throw IOException("Incomplete database import")
            }
        }
    }

    companion object {
        private val openLock = VaultLock(".open.lock")
        internal const val BUSY_TIMEOUT = "PRAGMA busy_timeout=5000"
        private val SHORT_DAY_FMT = DateTimeFormatter.ofPattern("M/d", Locale.getDefault())
        private val FULL_DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.getDefault())

        internal fun computeThirtyDayAudioStats(
            today: LocalDate,
            zone: ZoneId = ZoneId.systemDefault(),
            rows: List<RawSegmentStat>,
            heatmapWeeks: Int = 52
        ): ThirtyDayAudioStats {
            val startDay = today.minusDays(29)
            val dayDurBySrc = Array(30) { LinkedHashMap<String, Long>() }
            val dayCntBySrc = Array(30) { LinkedHashMap<String, Int>() }
            val dayWords = LongArray(30)
            val hourDurBySrc = Array(24) { LinkedHashMap<String, Long>() }
            val hourCntBySrc = Array(24) { LinkedHashMap<String, Int>() }

            val heatmapEndDate = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val heatmapStartDate = heatmapEndDate.minusDays(heatmapWeeks.coerceAtLeast(1) * 7L - 1L)
            val heatmapDurByDate = HashMap<LocalDate, LinkedHashMap<String, Long>>()
            val heatmapCntByDate = HashMap<LocalDate, LinkedHashMap<String, Int>>()
            val heatmapSourceTotals = LinkedHashMap<String, Int>()

            for (row in rows) {
                val zdt = Instant.ofEpochMilli(row.startEpochMs).atZone(zone)
                val rowDate = zdt.toLocalDate()
                val dIdx = (rowDate.toEpochDay() - startDay.toEpochDay()).toInt()
                val src = row.sourceType.ifBlank { "amb" }
                if (dIdx in 0..29) {
                    dayDurBySrc[dIdx][src] = (dayDurBySrc[dIdx][src] ?: 0L) + row.durationMs
                    dayCntBySrc[dIdx][src] = (dayCntBySrc[dIdx][src] ?: 0) + 1
                    dayWords[dIdx] += row.charCount
                    val hIdx = zdt.hour.coerceIn(0, 23)
                    hourDurBySrc[hIdx][src] = (hourDurBySrc[hIdx][src] ?: 0L) + row.durationMs
                    hourCntBySrc[hIdx][src] = (hourCntBySrc[hIdx][src] ?: 0) + 1
                }
                if (!rowDate.isBefore(heatmapStartDate) && !rowDate.isAfter(today)) {
                    val dMap = heatmapDurByDate.getOrPut(rowDate) { LinkedHashMap() }
                    dMap[src] = (dMap[src] ?: 0L) + row.durationMs
                    val cMap = heatmapCntByDate.getOrPut(rowDate) { LinkedHashMap() }
                    cMap[src] = (cMap[src] ?: 0) + 1
                    heatmapSourceTotals[src] = (heatmapSourceTotals[src] ?: 0) + 1
                }
            }

            val days = List(30) { idx ->
                val date = startDay.plusDays(idx.toLong())
                val durs = dayDurBySrc[idx]
                val cnts = dayCntBySrc[idx]
                DayAudioBar(
                    date = date,
                    label = if (idx == 29) "今天" else SHORT_DAY_FMT.format(date),
                    fullLabel = FULL_DAY_FMT.format(date),
                    totalDurationMs = durs.values.sum(),
                    totalSegments = cnts.values.sum(),
                    words = dayWords[idx],
                    sourceDurationsMs = durs,
                    sourceCounts = cnts
                )
            }

            val hours = List(24) { h ->
                val durs = hourDurBySrc[h]
                val cnts = hourCntBySrc[h]
                val nextH = (h + 1) % 24
                HourAudioBar(
                    hour = h,
                    label = "%02d".format(h),
                    fullLabel = "%02d:00–%02d:00".format(h, nextH),
                    totalDurationMs = durs.values.sum(),
                    totalSegments = cnts.values.sum(),
                    sourceDurationsMs = durs,
                    sourceCounts = cnts
                )
            }

            var maxStreak = 0
            var run = 0
            for (d in days) {
                if (d.totalSegments > 0) {
                    run++
                    if (run > maxStreak) maxStreak = run
                } else {
                    run = 0
                }
            }
            var curStreak = 0
            var cursor = if (days.last().totalSegments > 0) 29 else 28
            while (cursor >= 0 && days[cursor].totalSegments > 0) {
                curStreak++
                cursor--
            }

            val peakHour = hours.maxByOrNull { it.totalDurationMs }
            val peakHourRange = if (peakHour == null || peakHour.totalSegments == 0) {
                "近 30 日暂无活跃高峰时段"
            } else {
                val mins = (peakHour.totalDurationMs / 60_000L).coerceAtLeast(if (peakHour.totalDurationMs > 0L) 1L else 0L)
                "活跃高峰 ${peakHour.fullLabel} · ${peakHour.totalSegments} 段 / ${mins} 分钟"
            }

            val safeWeeks = heatmapWeeks.coerceAtLeast(1)
            val heatmapColumns = ArrayList<List<HeatmapDayCell>>(safeWeeks)
            var maxDurPerDay = 0L
            var maxCntPerDay = 0
            for (w in 0 until safeWeeks) {
                val col = ArrayList<HeatmapDayCell>(7)
                for (d in 0 until 7) {
                    val date = heatmapStartDate.plusDays(w * 7L + d)
                    val durs = heatmapDurByDate[date] ?: emptyMap()
                    val cnts = heatmapCntByDate[date] ?: emptyMap()
                    val sumDur = durs.values.sum()
                    val sumCnt = cnts.values.sum()
                    if (sumDur > maxDurPerDay) maxDurPerDay = sumDur
                    if (sumCnt > maxCntPerDay) maxCntPerDay = sumCnt
                    col.add(
                        HeatmapDayCell(
                            date = date,
                            totalDurationMs = sumDur,
                            totalSegments = sumCnt,
                            sourceDurationsMs = durs,
                            sourceCounts = cnts
                        )
                    )
                }
                heatmapColumns.add(col)
            }
            val topSources = heatmapSourceTotals.entries
                .sortedByDescending { it.value }
                .map { it.key to it.value }

            val todayBar = days.last()
            return ThirtyDayAudioStats(
                today = today,
                todayDurationMs = todayBar.totalDurationMs,
                todaySegments = todayBar.totalSegments,
                todayWords = todayBar.words,
                totalDurationMs = days.sumOf { it.totalDurationMs },
                totalSegments = days.sumOf { it.totalSegments },
                totalWords = days.sumOf { it.words },
                currentStreakDays = curStreak,
                maxStreakDays = maxStreak,
                days = days,
                hours = hours,
                peakHourRange = peakHourRange,
                heatmapWeeks = safeWeeks,
                heatmapColumns = heatmapColumns,
                heatmapMaxDurationMsPerDay = maxDurPerDay,
                heatmapMaxCountPerDay = maxCntPerDay,
                heatmapTopSources = topSources
            )
        }

        fun <T> withOpenLock(databaseDir: File, block: () -> T): T = openLock.run(databaseDir, block)

        // The schema separates complete statements with blank lines.
        fun schemaStatements(schema: String): List<String> =
            schema.trim().split(Regex("""\r?\n\s*\r?\n""")).map { it.trim() }

        private const val TABLE = "audio_segments"
        private const val EXPIRED_FILTER = "start_epoch_ms < ? AND storage_tier = ? AND (flags & ?) = 0"
        private val CE_PATH = Regex("""\d{4}-\d{2}-\d{2}/[a-z0-9_]+\.opus(?:\.enc)?""")

        private fun expiryArgs(cutoff: Long): Array<String> = arrayOf(
            cutoff.toString(), StorageTier.CE_HOT_VAULT.storageKey, SegmentRecord.RETENTION_PROTECTED.toString()
        )
    }
}

private val StorageTier.storageKey: String
    get() = if (this == StorageTier.CE_HOT_VAULT) "CE_HOT" else "DE_STAGING"

private fun SegmentRecord.toValues() = ContentValues().apply {
    put("segment_uuid", segmentUuid)
    put("relative_path", relativePath)
    put("storage_tier", storageTier.storageKey)
    put("source_type", sourceType)
    put("start_epoch_ms", startEpochMs)
    put("duration_ms", durationMs)
    put("sample_rate_hz", sampleRateHz)
    put("channels", channels)
    put("size_bytes", sizeBytes)
    put("sha256_hex", sha256Hex)
    put("peer_number_hash", peerNumberHash)
    put("peer_display_redacted", peerDisplayRedacted)
    put("foreground_app_pkg", foregroundAppPkg)
    put("bt_device_name", btDeviceName)
    put("wifi_ssid", wifiSsid)
    put("cell_id", cellId)
    put("lat_e5", latE5)
    put("lon_e5", lonE5)
    put("cold_archive_key", coldArchiveKey)
    put("cold_byte_offset", coldByteOffset)
    put("cold_byte_length", coldByteLength)
    put("flags", flags)
    put("asr_status", asrStatus)
}

private fun Cursor.toRecord(): SegmentRecord {
    fun index(name: String) = getColumnIndexOrThrow(name)
    fun text(name: String): String? = getString(index(name))
    fun number(name: String): Long = getLong(index(name))
    fun optionalNumber(name: String): Long? = index(name).let { if (isNull(it)) null else getLong(it) }

    return SegmentRecord(
        id = number("id"),
        segmentUuid = requireNotNull(text("segment_uuid")),
        relativePath = requireNotNull(text("relative_path")),
        storageTier = when (text("storage_tier")) {
            "CE_HOT" -> StorageTier.CE_HOT_VAULT
            "DE_STAGING" -> StorageTier.DE_STAGING
            else -> error("Invalid segment storage tier")
        },
        sourceType = requireNotNull(text("source_type")),
        startEpochMs = number("start_epoch_ms"),
        durationMs = number("duration_ms"),
        sampleRateHz = number("sample_rate_hz").toInt(),
        channels = number("channels").toInt(),
        sizeBytes = number("size_bytes"),
        sha256Hex = text("sha256_hex"),
        peerNumberHash = text("peer_number_hash"),
        peerDisplayRedacted = text("peer_display_redacted"),
        foregroundAppPkg = text("foreground_app_pkg"),
        btDeviceName = text("bt_device_name"),
        wifiSsid = text("wifi_ssid"),
        cellId = text("cell_id"),
        latE5 = optionalNumber("lat_e5")?.toInt(),
        lonE5 = optionalNumber("lon_e5")?.toInt(),
        coldArchiveKey = text("cold_archive_key"),
        coldByteOffset = optionalNumber("cold_byte_offset"),
        coldByteLength = optionalNumber("cold_byte_length"),
        flags = number("flags").toInt(),
        asrStatus = number("asr_status").toInt()
    )
}
