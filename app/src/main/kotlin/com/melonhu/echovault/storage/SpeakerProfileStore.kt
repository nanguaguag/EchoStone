package com.melonhu.echovault.storage

import android.os.Bundle
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.nio.ByteBuffer
import kotlin.math.sqrt

internal class Voice(val label: String, val self: Boolean, val embedding: FloatArray, val count: Int = 1) {
    init {
        require(label.isNotBlank() && label.length <= 32 && count > 0)
    }
}

internal fun normalize(values: FloatArray): FloatArray {
    require(values.size in 1..1024)
    val norm = sqrt(values.sumOf { it.toDouble() * it })
    require(norm.isFinite() && norm > 1e-8)
    return FloatArray(values.size) { (values[it] / norm).toFloat() }
}

internal class SpeakerProfileStore(private val connection: () -> SQLiteDatabase) {
    companion object {
        const val SELF_PREFIX = "本人 · "
        const val AUTHORIZED_PREFIX = "已授权 · "

        fun validateLabel(raw: String): String {
            val clean = raw.trim()
            require(clean.isNotBlank() && clean.length <= 32) { "Speaker label must be 1..32 chars" }
            require(!clean.startsWith(SELF_PREFIX) && !clean.startsWith(AUTHORIZED_PREFIX)) {
                "Speaker label must not start with reserved prefix"
            }
            return clean
        }
    }

    fun queue(uuid: String, label: String, self: Boolean) {
        val clean = validateLabel(label)
        val profiles = list()
        val prior = profiles.singleOrNull { it.label == clean }
        require(prior != null || profiles.size < 64)
        if (prior != null) require(prior.self == self)
        val db = connection()
        db.beginTransaction()
        try {
            val changed = db.compileStatement(
                "INSERT OR REPLACE INTO enrollment_queue SELECT segment_uuid,?,? FROM audio_segments " +
                    "WHERE segment_uuid=? AND flags & 2 != 0"
            ).use { stmt ->
                stmt.bindString(1, clean)
                stmt.bindLong(2, if (self) 1L else 0L)
                stmt.bindString(3, uuid)
                stmt.executeUpdateDelete()
            }
            require(changed == 1) { "Segment must exist and be pinned before enrollment" }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun dropQueued(uuid: String) {
        connection().delete("enrollment_queue", "segment_uuid=?", arrayOf(uuid))
    }

    fun pending() = connection().rawQuery(
        "SELECT segment_uuid,relative_path FROM enrollment_queue JOIN audio_segments USING(segment_uuid) " +
            "WHERE flags & 2 != 0 LIMIT 16", emptyArray<String>()
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }

    fun complete(uuid: String, sample: FloatArray) {
        val db = connection()
        db.beginTransaction()
        try {
            db.rawQuery("SELECT label,self FROM enrollment_queue WHERE segment_uuid=?", arrayOf(uuid)).use {
                if (it.moveToFirst()) enroll(it.getString(0), it.getInt(1) == 1, sample)
            }
            db.delete("enrollment_queue", "segment_uuid=?", arrayOf(uuid))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun list() = connection().rawQuery(
        "SELECT label,role,embedding_blob,enrolled_sample_count FROM speaker_profiles ORDER BY id LIMIT 65",
        emptyArray<String>()
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val bytes = ByteBuffer.wrap(cursor.getBlob(2))
                require(bytes.remaining() in 4..4096 && bytes.remaining() % 4 == 0)
                val vector = FloatArray(bytes.remaining() / 4) { bytes.float }
                add(Voice(cursor.getString(0), cursor.getString(1) == "self", normalize(vector), cursor.getInt(3)))
            }
            check(size <= 64)
        }
    }

    private fun demoteOtherSelfProfiles(db: SQLiteDatabase, keepLabel: String, now: Long) {
        val previousSelf = db.rawQuery(
            "SELECT label FROM speaker_profiles WHERE role='self' AND label!=?",
            arrayOf(keepLabel)
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        for (oldLabel in previousSelf) {
            db.execSQL(
                "UPDATE speaker_profiles SET role='other', updated_epoch_ms=? WHERE label=?",
                arrayOf<Any>(now, oldLabel)
            )
            db.execSQL(
                "UPDATE transcript_segments SET speaker_label=? WHERE speaker_label=? OR speaker_label=?",
                arrayOf("$AUTHORIZED_PREFIX$oldLabel", "$SELF_PREFIX$oldLabel", oldLabel)
            )
            db.execSQL(
                "UPDATE enrollment_queue SET self=0 WHERE label=?",
                arrayOf(oldLabel)
            )
        }
    }

    fun enroll(label: String, self: Boolean, sample: FloatArray) {
        val clean = validateLabel(label)
        val db = connection()
        db.beginTransaction()
        try {
            val profiles = list()
            val prior = profiles.singleOrNull { it.label == clean }
            require(prior != null || profiles.size < 64)
            val unit = normalize(sample)
            val voice = Voice(clean, self, unit)
            if (prior != null) {
                require(prior.embedding.size == unit.size && prior.self == self)
                for (i in unit.indices) unit[i] += prior.embedding[i] * prior.count
            }
            val centroid = runCatching { normalize(unit) }.getOrElse { prior?.embedding ?: normalize(sample) }
            val bytes = ByteBuffer.allocate(centroid.size * 4)
            centroid.forEach { bytes.putFloat(it) }
            val now = System.currentTimeMillis()
            if (self) {
                demoteOtherSelfProfiles(db, clean, now)
            }
            db.execSQL(
                "INSERT INTO speaker_profiles(label,role,embedding_blob,updated_epoch_ms,enrolled_sample_count) " +
                    "VALUES(?,?,?,?,?) ON CONFLICT(label) DO UPDATE SET embedding_blob=excluded.embedding_blob," +
                    "updated_epoch_ms=excluded.updated_epoch_ms,enrolled_sample_count=excluded.enrolled_sample_count",
                arrayOf<Any>(voice.label, if (self) "self" else "other", bytes.array(), now,
                    (prior?.count ?: 0) + 1)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Marks [label] as "self" (demoting any previous "self" profile) or back to "other",
     * keeping historical transcript_segments attributions and pending enrollment_queue rows consistent.
     */
    fun setSelf(label: String, isSelf: Boolean): Boolean {
        val db = connection()
        db.beginTransaction()
        return try {
            val exists = db.rawQuery(
                "SELECT 1 FROM speaker_profiles WHERE label=?",
                arrayOf(label)
            ).use { it.moveToFirst() }
            if (!exists) return false
            val now = System.currentTimeMillis()
            if (isSelf) {
                demoteOtherSelfProfiles(db, label, now)
                db.execSQL(
                    "UPDATE speaker_profiles SET role='self', updated_epoch_ms=? WHERE label=?",
                    arrayOf<Any>(now, label)
                )
                db.execSQL(
                    "UPDATE transcript_segments SET speaker_label=? WHERE speaker_label=? OR speaker_label=?",
                    arrayOf("$SELF_PREFIX$label", "$AUTHORIZED_PREFIX$label", label)
                )
                db.execSQL("UPDATE enrollment_queue SET self=1 WHERE label=?", arrayOf(label))
            } else {
                db.execSQL(
                    "UPDATE speaker_profiles SET role='other', updated_epoch_ms=? WHERE label=?",
                    arrayOf<Any>(now, label)
                )
                db.execSQL(
                    "UPDATE transcript_segments SET speaker_label=? WHERE speaker_label=? OR speaker_label=?",
                    arrayOf("$AUTHORIZED_PREFIX$label", "$SELF_PREFIX$label", label)
                )
                db.execSQL("UPDATE enrollment_queue SET self=0 WHERE label=?", arrayOf(label))
            }
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    fun remove(label: String): Int {
        val db = connection()
        db.beginTransaction()
        return try {
            db.delete("enrollment_queue", "label=?", arrayOf(label))
            val removed = db.delete("speaker_profiles", "label=?", arrayOf(label))
            // Clear historical transcript attributions for the deleted voiceprint so it disappears from filters.
            db.execSQL(
                "UPDATE transcript_segments SET speaker_label=NULL " +
                    "WHERE speaker_label=? OR speaker_label=? OR speaker_label=?",
                arrayOf(label, "本人 · $label", "已授权 · $label")
            )
            db.setTransactionSuccessful()
            removed
        } finally {
            db.endTransaction()
        }
    }

    fun options(knownOnly: Boolean, profiles: List<Voice> = list()) = Bundle().apply {
        putBoolean("knownOnly", knownOnly)
        putParcelableArrayList("profiles", ArrayList(profiles.map {
            Bundle().apply {
                putString("name", it.label)
                putBoolean("self", it.self)
                putFloatArray("vector", it.embedding)
            }
        }))
    }
}
