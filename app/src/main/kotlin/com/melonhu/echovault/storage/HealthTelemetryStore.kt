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

    fun analytics(today: java.time.LocalDate): AcousticHistory {
        val history = AcousticHistory(today)
        val start = today.minusDays(14).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val db = connection()
        db.rawQuery(
            "SELECT start_epoch_ms,snore+bruxism+cough+sneeze+gaps FROM health_events " +
                "JOIN audio_segments USING(segment_uuid) WHERE start_epoch_ms>=? AND (flags & 4)=0",
            arrayOf(start.toString())
        ).use { c -> while (c.moveToNext()) history.sleep(c.getLong(0), c.getInt(1)) }
        db.rawQuery(
            "SELECT start_epoch_ms+start_offset_ms,emotion_tag FROM transcript_segments " +
                "JOIN audio_segments USING(segment_uuid) WHERE start_epoch_ms>=? AND (flags & 4)=0 " +
                "AND emotion_tag IS NOT NULL", arrayOf(start.toString())
        ).use { c -> while (c.moveToNext()) history.emotion(c.getLong(0), c.getString(1)) }
        return history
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

internal class AcousticHistory(val today: java.time.LocalDate) {
    private val zone = java.time.ZoneId.systemDefault()
    val nights = List(14) { IntArray(9) }
    val emotions = List(14) { IntArray(4) }
    private fun index(day: java.time.LocalDate) = (13 + day.toEpochDay() - today.toEpochDay()).toInt()
    fun sleep(ms: Long, count: Int) {
        val time = java.time.Instant.ofEpochMilli(ms).atZone(zone)
        val hour = (time.hour + 2) % 24
        val night = index(time.toLocalDate().plusDays(if (time.hour >= 22) 1 else 0))
        if (hour < 9 && night in nights.indices) nights[night][hour] += count
    }

    fun emotion(ms: Long, emotion: String) {
        val day = index(java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate())
        val tag = when (emotion) {
            "ANGRY" -> 0
            "HAPPY" -> 1
            "SAD" -> 2
            "NEUTRAL" -> 3
            else -> return
        }
        if (day in emotions.indices) emotions[day][tag]++
    }
}
