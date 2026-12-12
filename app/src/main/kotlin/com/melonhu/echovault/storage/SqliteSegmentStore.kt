package com.melonhu.echovault.storage

import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.nio.file.Files

internal class SqliteSegmentStore(context: Context, private val storage: StorageTierManager) : SegmentStore {
    private val helper = SegmentDatabase(context.applicationContext, storage)

    private fun readable(): SQLiteDatabase {
        storage.requireCeAvailable()
        return helper.readableDatabase
    }

    private fun writable(): SQLiteDatabase {
        storage.requireCeAvailable()
        return helper.writableDatabase
    }

    override fun insert(record: SegmentRecord): Long {
        val database = writable()
        val row = database.insertWithOnConflict(TABLE, null, record.toValues(), SQLiteDatabase.CONFLICT_IGNORE)
        if (row != -1L) return row
        return database.query(
            TABLE, arrayOf("id"), "segment_uuid = ?", arrayOf(record.segmentUuid), null, null, null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Failed to insert segment metadata" }
            cursor.getLong(0)
        }
    }

    override fun markTierMigrated(segmentUuid: String, relativePath: String): Boolean {
        require(CE_PATH.matches(relativePath))
        val values = ContentValues().apply {
            put("storage_tier", StorageTier.CE_HOT_VAULT.storageKey)
            put("relative_path", relativePath)
        }
        return writable().update(TABLE, values, "segment_uuid = ?", arrayOf(segmentUuid)) == 1
    }

    override fun queryRange(startInclusiveMs: Long, endExclusiveMs: Long): List<SegmentRecord> =
        query("start_epoch_ms >= ? AND start_epoch_ms < ?",
            arrayOf(startInclusiveMs.toString(), endExclusiveMs.toString()), "start_epoch_ms ASC, id ASC")

    override fun queryExpired(beforeMs: Long): List<SegmentRecord> = query(
        EXPIRED_FILTER, expiryArgs(beforeMs),
        "start_epoch_ms ASC, id ASC"
    )

    override fun findById(id: Long): SegmentRecord? =
        query("id = ?", arrayOf(id.toString()), "id ASC", "1").singleOrNull()

    override fun pathsInTier(tier: StorageTier): Set<String> = readable().query(
        TABLE, arrayOf("relative_path"), "storage_tier = ?", arrayOf(tier.storageKey), null, null, null
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    override fun deleteIfExpired(id: Long, cutoffMs: Long, preparePayload: () -> Unit): Boolean {
        val database = writable()
        database.beginTransaction()
        try {
            val deleted = database.delete(TABLE, "id = ? AND $EXPIRED_FILTER", arrayOf(id.toString()) + expiryArgs(cutoffMs))
            if (deleted == 1) preparePayload()
            database.setTransactionSuccessful()
            return deleted == 1
        } finally {
            database.endTransaction()
        }
    }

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
            database.setTransactionSuccessful()
            deleted
        } finally {
            database.endTransaction()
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

    fun vaultTotals(): Pair<Long, Long> = readable().rawQuery(
        "SELECT count(*), coalesce(sum(size_bytes), 0) FROM $TABLE WHERE storage_tier = ?",
        arrayOf(StorageTier.CE_HOT_VAULT.storageKey)
    ).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getLong(0) to cursor.getLong(1)
    }

    override fun setFlags(id: Long, flags: Int): Boolean =
        writable().update(TABLE, ContentValues().apply { put("flags", flags) }, "id = ?", arrayOf(id.toString())) == 1

    override fun close() = helper.close()

    private fun query(where: String?, args: Array<String>?, order: String, limit: String? = null): List<SegmentRecord> =
        readable().query(TABLE, null, where, args, null, null, order, limit).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toRecord())
            }
        }

    private class SegmentDatabase(context: Context, storage: StorageTierManager) : SQLiteOpenHelper(
        VaultDatabaseContext(context, storage), "echovault.db", null, 1
    ) {
        private val assets = context.assets

        override fun onCreate(db: SQLiteDatabase) {
            val sql = assets.open("segment_schema.sql").bufferedReader().use { it.readText() }
            val statements = sql.lineSequence()
                .map { it.substringBefore("--") }
                .joinToString("\n")
                .split(';')
            statements.map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("Unsupported EchoVault schema upgrade from $oldVersion to $newVersion")
        }
    }

    private class VaultDatabaseContext(context: Context, private val storage: StorageTierManager) :
        ContextWrapper(context) {
        override fun getDatabasePath(name: String): File {
            val directory = storage.ceDatabaseDir()
            Files.createDirectories(directory.toPath())
            return File(directory, name)
        }
    }

    companion object {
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
        coldArchiveKey = text("cold_archive_key"),
        coldByteOffset = optionalNumber("cold_byte_offset"),
        coldByteLength = optionalNumber("cold_byte_length"),
        flags = number("flags").toInt(),
        asrStatus = number("asr_status").toInt()
    )
}
