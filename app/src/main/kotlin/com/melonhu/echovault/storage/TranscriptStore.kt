package com.melonhu.echovault.storage

import android.content.ContentValues
import net.zetetic.database.sqlcipher.SQLiteDatabase

internal data class Utterance(
    val segmentUuid: String,
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
    val emotion: String? = null,
    val events: String? = null
)

internal class TranscriptStore(private val connection: () -> SQLiteDatabase) {
    fun insertUtterances(uuid: String, rows: List<Utterance>) {
        require(rows.all { it.segmentUuid == uuid })
        val db = connection()
        db.beginTransaction()
        try {
            db.delete(TABLE, "segment_uuid=?", arrayOf(uuid))
            db.execSQL(PRUNE)
            rows.forEach { row ->
                db.insertOrThrow(TABLE, null, ContentValues().apply {
                    put("segment_uuid", uuid)
                    put("utterance_index", row.index)
                    put("start_offset_ms", row.startMs)
                    put("end_offset_ms", row.endMs)
                    put("text", row.text)
                    put("speaker_label", row.speaker)
                    put("emotion_tag", row.emotion)
                    put("event_tags", row.events)
                })
            }
            db.execSQL(INDEX, arrayOf(uuid))
            db.execSQL("UPDATE audio_segments SET asr_status=1 WHERE segment_uuid=?", arrayOf(uuid))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateSpeakers(uuid: String, updates: Map<Int, String>) {
        if (updates.isEmpty()) return
        val db = connection()
        db.beginTransaction()
        try {
            db.compileStatement(
                "UPDATE $TABLE SET speaker_label=? WHERE segment_uuid=? AND utterance_index=?"
            ).use { stmt ->
                for ((index, label) in updates) {
                    stmt.clearBindings()
                    stmt.bindString(1, label)
                    stmt.bindString(2, uuid)
                    stmt.bindLong(3, index.toLong())
                    stmt.executeUpdateDelete()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteBySegmentUuids(uuids: Collection<String>) {
        val db = connection()
        db.beginTransaction()
        try {
            uuids.forEach { db.delete(TABLE, "segment_uuid=?", arrayOf(it)) }
            db.execSQL(PRUNE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun utterancesForSegment(uuid: String) =
        query("$SELECT WHERE t.segment_uuid=? ORDER BY t.utterance_index", arrayOf(uuid))

    fun searchTranscripts(term: String, foregroundApp: String? = null): List<Utterance> {
        val value = term.trim()
        if (value.isEmpty()) return emptyList()
        val fts = value.codePointCount(0, value.length) >= 3
        val args = mutableListOf(if (fts) quotePhrase(value) else value)
        if (foregroundApp != null) args.add(foregroundApp)
        return query(searchSql(fts, foregroundApp != null), args.toTypedArray())
    }

    private fun query(sql: String, args: Array<String>): List<Utterance> =
        connection().rawQuery(sql, args).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Utterance(
                        c.getString(0), c.getInt(1), c.getLong(2), c.getLong(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getString(7)
                    )
                )
            }
        }

    companion object {
        const val PRUNE = "DELETE FROM transcript_fts WHERE rowid NOT IN (SELECT id FROM transcript_segments)"
        const val INDEX = "INSERT INTO transcript_fts(rowid,text) SELECT id,text FROM transcript_segments " +
            "WHERE segment_uuid=?"
        private const val TABLE = "transcript_segments"
        private const val SELECT = "SELECT t.segment_uuid,t.utterance_index,t.start_offset_ms,t.end_offset_ms," +
            "t.text,t.speaker_label,t.emotion_tag,t.event_tags FROM transcript_segments t"

        fun quotePhrase(value: String) = "\"" + value.replace("\"", "\"\"") + "\""

        fun searchSql(fts: Boolean, filter: Boolean): String = buildString {
            append(SELECT)
            append(" JOIN audio_segments a ON a.segment_uuid=t.segment_uuid")
            if (fts) append(" JOIN transcript_fts ON transcript_fts.rowid=t.id WHERE transcript_fts MATCH ?")
            else append(" WHERE instr(lower(t.text),lower(?))>0")
            append(" AND (a.flags & 4)=0")
            if (filter) append(" AND a.foreground_app_pkg=?")
            append(" ORDER BY ")
            if (fts) append("bm25(transcript_fts),")
            append("a.start_epoch_ms DESC,t.utterance_index LIMIT 100")
        }
    }
}
