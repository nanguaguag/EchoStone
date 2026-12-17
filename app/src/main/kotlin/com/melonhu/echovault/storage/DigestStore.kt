package com.melonhu.echovault.storage

import android.content.ContentValues
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.time.LocalDate
import java.time.ZoneId

internal data class ActionItem(
    val id: Long = 0,
    val day: String,
    val segmentUuid: String,
    val startOffsetMs: Long,
    val description: String,
    val completed: Boolean = false
)

internal data class CoachMetric(
    val segmentUuid: String,
    val day: String,
    val fillerCount: Int,
    val speechRateCpm: Int,
    val interruptions: Int,
    val coachingNote: String
)

internal data class ClassroomNote(
    val id: Long = 0,
    val createdEpochMs: Long,
    val title: String,
    val transcript: String,
    val outlineMarkdown: String = "",
    val quizMarkdown: String = ""
)

internal class DigestStore(private val connection: () -> SQLiteDatabase) {
    class Source(val id: Long, val uuid: String, val offset: Long, val text: String)

    fun hasDigest(day: String): Boolean = connection().rawQuery(
        "SELECT 1 FROM daily_digest WHERE day=? LIMIT 1", arrayOf(day)
    ).use { it.moveToFirst() }

    fun digestUpdatedAt(day: String): Long? = connection().rawQuery(
        "SELECT updated_epoch_ms FROM daily_digest WHERE day=? LIMIT 1", arrayOf(day)
    ).use { if (it.moveToFirst()) it.getLong(0) else null }

    /**
     * Returns recent dates (within [lookbackDays], including today and yesterday) that have at least one
     * non-empty transcript segment, paired with whether an up-to-date digest exists for that date.
     */
    fun recentDigestStatus(lookbackDays: Int = 7): List<Pair<String, Boolean>> {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val result = mutableListOf<Pair<String, Boolean>>()
        for (offset in 0 until lookbackDays) {
            val day = today.minusDays(offset.toLong())
            val startMs = day.atStartOfDay(zone).toInstant().toEpochMilli().toString()
            val endMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli().toString()
            val latestTranscriptMs = connection().rawQuery(
                "SELECT max(a.start_epoch_ms + t.start_offset_ms) FROM transcript_segments t " +
                    "JOIN audio_segments a USING(segment_uuid) " +
                    "WHERE (a.flags & 4)=0 AND a.start_epoch_ms + t.start_offset_ms >= ? " +
                    "AND a.start_epoch_ms + t.start_offset_ms < ? AND length(trim(t.text)) > 0",
                arrayOf(startMs, endMs)
            ).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
            if (latestTranscriptMs != null) {
                val iso = day.toString()
                val updatedAt = digestUpdatedAt(iso)
                val current = updatedAt != null && updatedAt >= latestTranscriptMs
                result.add(iso to current)
            }
        }
        return result
    }

    fun pendingDigestDays(lookbackDays: Int = 7): List<String> =
        recentDigestStatus(lookbackDays).filterNot { it.second }.map { it.first }

    fun matchingSources(question: String): List<Long> = connection().rawQuery(
        "SELECT s.utterance FROM daily_digest d JOIN digest_source s USING(day) " +
            "WHERE instr(lower(d.markdown),lower(?))>0 ORDER BY d.day DESC,s.utterance LIMIT 100",
        arrayOf(question)
    ).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    fun latest(): String = connection().rawQuery(
        "SELECT markdown FROM daily_digest ORDER BY day DESC LIMIT 1", emptyArray<String>()
    ).use { if (it.moveToFirst()) it.getString(0) else "" }

    fun latestDay(): String? = connection().rawQuery(
        "SELECT day FROM daily_digest ORDER BY day DESC LIMIT 1", emptyArray<String>()
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    fun recentDigests(lookbackDays: Int = 7): List<Pair<String, String>> {
        val cutoff = LocalDate.now().minusDays((lookbackDays.coerceAtLeast(1) - 1).toLong()).toString()
        return connection().rawQuery(
            "SELECT day, markdown FROM daily_digest WHERE day >= ? ORDER BY day DESC",
            arrayOf(cutoff)
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(c.getString(0) to c.getString(1))
            }
        }
    }

    fun sources(day: LocalDate): List<Source> {
        fun millis(date: LocalDate) = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli().toString()
        return connection().rawQuery(
            "SELECT t.id,t.segment_uuid,start_offset_ms,text FROM transcript_segments t " +
                "JOIN audio_segments a USING(segment_uuid) WHERE (a.flags & 4)=0 " +
                "AND a.start_epoch_ms + start_offset_ms >= ? " +
                "AND a.start_epoch_ms + start_offset_ms < ? AND length(text)>0 " +
                "ORDER BY start_epoch_ms,start_offset_ms LIMIT 256",
            arrayOf(millis(day), millis(day.plusDays(1)))
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(Source(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3)))
            }
        }
    }

    fun utterancesForCoaching(day: LocalDate): Map<String, List<Utterance>> {
        fun millis(date: LocalDate) = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli().toString()
        return connection().rawQuery(
            "SELECT t.segment_uuid,t.utterance_index,t.start_offset_ms,t.end_offset_ms,t.text," +
                "t.speaker_label,t.emotion_tag,t.event_tags " +
                "FROM transcript_segments t JOIN audio_segments a USING(segment_uuid) " +
                "WHERE a.start_epoch_ms >= ? AND a.start_epoch_ms < ? AND (a.flags & 4)=0 " +
                "AND (a.flags & ${SegmentRecord.FLAG_SLEEP})=0 AND length(t.text)>0 " +
                "AND (a.source_type IN ('call','voip') OR a.foreground_app_pkg IS NOT NULL) " +
                "ORDER BY a.start_epoch_ms,t.utterance_index LIMIT 512",
            arrayOf(millis(day), millis(day.plusDays(1)))
        ).use { c ->
            val map = linkedMapOf<String, MutableList<Utterance>>()
            while (c.moveToNext()) {
                val uuid = c.getString(0)
                map.getOrPut(uuid) { mutableListOf() }.add(
                    Utterance(
                        segmentUuid = uuid,
                        index = c.getInt(1),
                        startMs = c.getLong(2),
                        endMs = c.getLong(3),
                        text = c.getString(4),
                        speaker = c.getString(5),
                        emotion = c.getString(6),
                        events = c.getString(7)
                    )
                )
            }
            map
        }
    }

    fun save(
        day: String,
        body: String,
        rows: List<Source>,
        actions: List<ActionItem> = emptyList(),
        updatedEpochMs: Long = System.currentTimeMillis()
    ) {
        val db = connection()
        db.beginTransaction()
        try {
            val previouslyCompleted = db.rawQuery(
                "SELECT segment_uuid,start_offset_ms,description FROM digest_action_items WHERE day=? AND completed=1",
                arrayOf(day)
            ).use { c ->
                buildSet {
                    while (c.moveToNext()) add(Triple(c.getString(0), c.getLong(1), c.getString(2)))
                }
            }
            db.execSQL(
                "INSERT OR REPLACE INTO daily_digest(day,markdown,updated_epoch_ms) VALUES(?,?,?)",
                arrayOf<Any>(day, body, updatedEpochMs)
            )
            db.delete("digest_source", "day=?", arrayOf(day))
            db.delete("digest_action_items", "day=?", arrayOf(day))
            for (row in rows) {
                check(db.rawQuery(
                    "SELECT 1 FROM transcript_segments WHERE id=? AND segment_uuid=? AND text=?",
                    arrayOf(row.id.toString(), row.uuid, row.text)
                ).use { it.moveToFirst() })
                db.execSQL("INSERT OR IGNORE INTO digest_source VALUES(?,?)", arrayOf<Any>(day, row.id))
            }
            for (item in actions) {
                val keepDone = item.completed ||
                    Triple(item.segmentUuid, item.startOffsetMs, item.description) in previouslyCompleted
                db.execSQL(
                    "INSERT INTO digest_action_items(day,segment_uuid,start_offset_ms,description,completed) " +
                        "VALUES(?,?,?,?,?)",
                    arrayOf<Any>(day, item.segmentUuid, item.startOffsetMs, item.description, if (keepDone) 1 else 0)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun actionItems(day: String? = null): List<ActionItem> {
        val targetDay = day ?: latestDay() ?: return emptyList()
        return connection().rawQuery(
            "SELECT id,day,segment_uuid,start_offset_ms,description,completed " +
                "FROM digest_action_items WHERE day=? ORDER BY id ASC LIMIT 64",
            arrayOf(targetDay)
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        ActionItem(
                            id = c.getLong(0),
                            day = c.getString(1),
                            segmentUuid = c.getString(2),
                            startOffsetMs = c.getLong(3),
                            description = c.getString(4),
                            completed = c.getInt(5) == 1
                        )
                    )
                }
            }
        }
    }

    fun setActionCompleted(id: Long, completed: Boolean): Boolean =
        connection().update(
            "digest_action_items",
            ContentValues().apply { put("completed", if (completed) 1 else 0) },
            "id=?",
            arrayOf(id.toString())
        ) == 1

    fun saveCoachMetric(metric: CoachMetric) {
        connection().execSQL(
            "INSERT OR REPLACE INTO communication_coach_metrics" +
                "(segment_uuid,day,filler_count,speech_rate_cpm,interruptions,coaching_note) VALUES(?,?,?,?,?,?)",
            arrayOf<Any>(
                metric.segmentUuid, metric.day, metric.fillerCount,
                metric.speechRateCpm, metric.interruptions, metric.coachingNote
            )
        )
    }

    fun recentCoachMetrics(limit: Int = 10): List<CoachMetric> = connection().rawQuery(
        "SELECT segment_uuid,day,filler_count,speech_rate_cpm,interruptions,coaching_note " +
            "FROM communication_coach_metrics ORDER BY day DESC, rowid DESC LIMIT ?",
        arrayOf(limit.toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    CoachMetric(
                        segmentUuid = c.getString(0),
                        day = c.getString(1),
                        fillerCount = c.getInt(2),
                        speechRateCpm = c.getInt(3),
                        interruptions = c.getInt(4),
                        coachingNote = c.getString(5)
                    )
                )
            }
        }
    }

    fun saveClassroomNote(note: ClassroomNote): Long {
        val values = ContentValues().apply {
            put("created_epoch_ms", note.createdEpochMs)
            put("title", note.title.take(120))
            put("transcript", note.transcript.take(32000))
            put("outline_markdown", note.outlineMarkdown.take(16000))
            put("quiz_markdown", note.quizMarkdown.take(16000))
        }
        return if (note.id > 0) {
            connection().update("classroom_notes", values, "id=?", arrayOf(note.id.toString()))
            note.id
        } else {
            connection().insertOrThrow("classroom_notes", null, values)
        }
    }

    fun deleteClassroomNote(id: Long): Boolean {
        val db = connection()
        db.beginTransaction()
        try {
            val deleted = db.delete("classroom_notes", "id=?", arrayOf(id.toString())) == 1
            if (deleted) db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    fun recentClassroomNotes(limit: Int = 10): List<ClassroomNote> = connection().rawQuery(
        "SELECT id,created_epoch_ms,title,transcript,outline_markdown,quiz_markdown " +
            "FROM classroom_notes ORDER BY created_epoch_ms DESC LIMIT ?",
        arrayOf(limit.toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    ClassroomNote(
                        id = c.getLong(0),
                        createdEpochMs = c.getLong(1),
                        title = c.getString(2),
                        transcript = c.getString(3),
                        outlineMarkdown = c.getString(4),
                        quizMarkdown = c.getString(5)
                    )
                )
            }
        }
    }
}
