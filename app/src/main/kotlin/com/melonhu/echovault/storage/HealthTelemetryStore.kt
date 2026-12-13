package com.melonhu.echovault.storage

import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray

internal class HealthTelemetryStore(private val connection: () -> SQLiteDatabase) {
    fun commit(uuid: String, data: JSONArray) {
        require(data.length() == 5)
        val counts = IntArray(5) { data.getInt(it).also { value -> require(value in 0..100000) } }
        require(counts[4] == 0 || counts[4] == (SegmentRecord.FLAG_INSPIRATION or SegmentRecord.FLAG_PINNED))
        val db = connection()
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR REPLACE INTO health_events(segment_uuid,snore,cough,sneeze,gaps) VALUES(?,?,?,?,?)",
                arrayOf<Any>(uuid, counts[0], counts[1], counts[2], counts[3]))
            if (counts[4] != 0) {
                db.execSQL("UPDATE audio_segments SET flags=flags|? WHERE segment_uuid=?", arrayOf<Any>(counts[4], uuid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun recent() = connection().rawQuery(
        "SELECT day,snore,cough,sneeze,gaps FROM daily_health_metrics ORDER BY day DESC LIMIT 14", emptyArray<String>()
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(List(5) { c.getString(it) })
        }
    }
}
