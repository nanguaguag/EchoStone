package com.melonhu.echovault.storage

import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray

internal data class DailyHealthMetric(
    val day: String,
    val snore: Int,
    val cough: Int,
    val sneeze: Int,
    val gaps: Int,
    val bruxism: Int,
    val exposureMs: Long
)

internal class HealthTelemetryStore(private val connection: () -> SQLiteDatabase) {
    fun commit(uuid: String, data: JSONArray) {
        val snore: Int
        val cough: Int
        val sneeze: Int
        val gaps: Int
        val bruxism: Int
        val exposureMs: Long?
        val flags: Int
        when (data.length()) {
            5 -> {
                snore = data.getInt(0).also { require(it in 0..100000) }
                cough = data.getInt(1).also { require(it in 0..100000) }
                sneeze = data.getInt(2).also { require(it in 0..100000) }
                gaps = data.getInt(3).also { require(it in 0..100000) }
                bruxism = 0
                exposureMs = null
                flags = data.getInt(4)
            }
            7 -> {
                snore = data.getInt(0).also { require(it in 0..100000) }
                cough = data.getInt(1).also { require(it in 0..100000) }
                sneeze = data.getInt(2).also { require(it in 0..100000) }
                gaps = data.getInt(3).also { require(it in 0..100000) }
                bruxism = data.getInt(4).also { require(it in 0..100000) }
                exposureMs = data.getLong(5).also { require(it in 0L..86_400_000L) }
                flags = data.getInt(6)
            }
            else -> throw IllegalArgumentException("Unexpected telemetry payload length")
        }
        require(flags == 0 || flags == (SegmentRecord.FLAG_INSPIRATION or SegmentRecord.FLAG_PINNED))
        val db = connection()
        db.beginTransaction()
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO health_events(segment_uuid,snore,cough,sneeze,gaps,bruxism,exposure_ms) " +
                    "VALUES(?,?,?,?,?,?,?)",
                arrayOf<Any?>(uuid, snore, cough, sneeze, gaps, bruxism, exposureMs)
            )
            if (flags != 0) {
                db.execSQL("UPDATE audio_segments SET flags=flags|? WHERE segment_uuid=?", arrayOf<Any>(flags, uuid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun skipCorrupt(uuid: String) {
        connection().execSQL(
            "INSERT OR IGNORE INTO health_events(segment_uuid,snore,cough,sneeze,gaps,bruxism,exposure_ms) " +
                "VALUES(?,0,0,0,0,0,NULL)",
            arrayOf<Any>(uuid)
        )
    }

    fun recent(): List<DailyHealthMetric> = connection().rawQuery(
        "SELECT day,snore,cough,sneeze,gaps,bruxism,exposure_ms FROM daily_health_metrics ORDER BY day DESC LIMIT 14",
        emptyArray<String>()
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    DailyHealthMetric(
                        day = c.getString(0),
                        snore = c.getInt(1),
                        cough = c.getInt(2),
                        sneeze = c.getInt(3),
                        gaps = c.getInt(4),
                        bruxism = c.getInt(5),
                        exposureMs = if (c.isNull(6)) 0L else c.getLong(6)
                    )
                )
            }
        }
    }
}
