package com.melonhu.echovault.storage

import com.melonhu.echovault.core.ai.SearchNative
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue

internal object HybridSearchEngine {
    fun <T> fuse(lexical: List<T>, nearest: List<T>, digests: List<T> = emptyList()): List<T> {
        val scores = linkedMapOf<T, Double>()
        for (ranking in listOf(lexical, nearest, digests)) {
            ranking.distinct().forEachIndexed { index, key ->
                scores[key] = (scores[key] ?: 0.0) + 1.0 / (61 + index)
            }
        }
        return scores.keys.sortedByDescending { scores[it] }.take(100)
    }
}

internal class VectorSearchStore(private val connection: () -> SQLiteDatabase) {
    class Pending(val id: Long, val uuid: String, val text: String)

    fun pending(): List<Pending> = connection().rawQuery(
        "SELECT id,segment_uuid,text FROM transcript_segments WHERE id NOT IN " +
            "(SELECT utterance_id FROM utterance_vec) ORDER BY id LIMIT 32", emptyArray<String>()
    ).use { c -> buildList { while (c.moveToNext()) add(Pending(c.getLong(0), c.getString(1), c.getString(2))) } }

    fun insert(rows: List<Pending>, vectors: FloatArray) {
        require(vectors.size == rows.size * 512 && vectors.all { it.isFinite() })
        val db = connection()
        db.beginTransaction()
        try {
            for ((index, row) in rows.withIndex()) {
                val bytes = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asFloatBuffer().put(vectors, index * 512, 512)
                db.execSQL(
                    "INSERT OR IGNORE INTO utterance_vec SELECT id,? FROM transcript_segments " +
                        "WHERE id=? AND segment_uuid=? AND text=?",
                    arrayOf<Any>(bytes.array(), row.id, row.uuid, row.text)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun nearest(query: FloatArray): List<Long> {
        require(query.size == 512)
        val heap = PriorityQueue<Pair<Long, Float>>(compareByDescending { it.second })
        val vector = FloatArray(512)
        connection().rawQuery("SELECT utterance_id,embedding FROM utterance_vec", emptyArray<String>()).use { cursor ->
            while (cursor.moveToNext()) {
                ByteBuffer.wrap(cursor.getBlob(1)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector)
                val distance = SearchNative.distance(query, vector)
                if (distance.isFinite() && distance <= 0.5f) {
                    heap.add(cursor.getLong(0) to distance)
                    if (heap.size > 100) heap.poll()
                }
            }
        }
        return heap.sortedBy { it.second }.map { it.first }
    }
}
