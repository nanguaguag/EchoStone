package com.melonhu.echovault.playback

import com.melonhu.echovault.audio.OpusStream
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTierManager
import java.io.File
import kotlin.math.sqrt
import kotlinx.coroutines.*

internal class RmsBins(durationMs: Long) {
    private val length = (durationMs * 16).coerceAtLeast(1)
    private val sums = DoubleArray(64)
    private val counts = IntArray(64)
    private var offset = 0L

    fun append(frame: FloatArray, count: Int) {
        for (i in 0 until count) {
            val index = ((offset++ * 64) / length).coerceAtMost(63).toInt()
            val value = frame[i].toDouble()
            sums[index] += value * value
            counts[index]++
        }
    }

    fun finish(): FloatArray {
        val rms = FloatArray(64) { sqrt(sums[it] / counts[it].coerceAtLeast(1)).toFloat() }
        val peak = rms.max().coerceAtLeast(1e-6f)
        return FloatArray(64) { (rms[it] / peak).coerceIn(.08f, 1f) }
    }
}

internal class WaveformEnvelopeExtractor {
    private val cache = LinkedHashMap<String, FloatArray>(32, .75f, true)
    @Synchronized fun get(key: String) = cache[key]
    @Synchronized fun put(key: String, bins: FloatArray) {
        cache[key] = bins
        if (cache.size > 32) cache.remove(cache.keys.first())
    }
    @Synchronized fun clear() {
        cache.values.forEach { it.fill(0f) }
        cache.clear()
    }

    suspend fun load(storage: StorageTierManager, row: SegmentRecord) = withContext(Dispatchers.IO) {
        get(row.relativePath)?.let { return@withContext it }
        val root = storage.ceAudioRoot().canonicalFile
        val file = File(root, row.relativePath).canonicalFile
        require(file.parentFile?.parentFile == root && file.isFile)
        val bins = RmsBins(row.durationMs)
        EncryptedOpusPlayer.stream(file, { storage.keys().audio }) { input ->
            OpusStream.decode(input) { frame, n ->
                ensureActive()
                bins.append(frame, n)
            }
        }
        bins.finish()
    }
}
