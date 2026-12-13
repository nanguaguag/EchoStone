package com.melonhu.echovault.storage

import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.time.LocalDate
import java.time.ZoneId

internal class DigestStore(private val connection: () -> SQLiteDatabase) {
    class Source(val id: Long, val uuid: String, val offset: Long, val text: String)

    fun latest(): String = connection().rawQuery(
        "SELECT markdown FROM daily_digest ORDER BY day DESC LIMIT 1", emptyArray<String>()
    ).use { if (it.moveToFirst()) it.getString(0) else "" }

    fun sources(day: LocalDate): List<Source> {
        fun millis(date: LocalDate) = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli().toString()
        return connection().rawQuery(
            "SELECT t.id,t.segment_uuid,start_offset_ms,text FROM transcript_segments t " +
                "JOIN audio_segments a USING(segment_uuid) WHERE a.start_epoch_ms + start_offset_ms >= ? " +
                "AND a.start_epoch_ms + start_offset_ms < ? AND length(text)>0 " +
                "ORDER BY start_epoch_ms,start_offset_ms LIMIT 256",
            arrayOf(millis(day), millis(day.plusDays(1)))
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(Source(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3)))
            }
        }
    }

    fun save(day: String, body: String, rows: List<Source>) {
        val db = connection()
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR REPLACE INTO daily_digest VALUES(?,?)", arrayOf(day, body))
            for (row in rows) {
                check(db.rawQuery(
                    "SELECT 1 FROM transcript_segments WHERE id=? AND segment_uuid=? AND text=?",
                    arrayOf(row.id.toString(), row.uuid, row.text)
                ).use { it.moveToFirst() })
                db.execSQL("INSERT INTO digest_source VALUES(?,?)", arrayOf<Any>(day, row.id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
