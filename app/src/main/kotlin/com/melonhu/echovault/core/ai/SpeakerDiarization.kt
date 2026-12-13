package com.melonhu.echovault.core.ai

import android.os.Bundle
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.melonhu.echovault.storage.Voice
import com.melonhu.echovault.storage.normalize

internal class SpeakerClusters(private val profiles: List<Voice>, private val knownOnly: Boolean) {
    private val unknown = mutableListOf<FloatArray>()

    fun assign(sample: FloatArray?): String? {
        if (sample == null) return if (knownOnly) null else "未识别"
        val unit = normalize(sample)
        fun cosine(other: FloatArray): Double {
            if (unit.size != other.size) return -1.0
            return unit.indices.sumOf { unit[it].toDouble() * other[it] }
        }
        val match = profiles.maxByOrNull { cosine(it.embedding) }
        if (match != null && cosine(match.embedding) >= 0.72) {
            return if (match.self) "本人 · ${match.label}" else "已授权 · ${match.label}"
        }
        if (knownOnly) return null
        val nearest = unknown.indices.maxByOrNull { cosine(unknown[it]) }
        val index = if (nearest != null && cosine(unknown[nearest]) >= 0.65) nearest else {
            if (unknown.size == 32) return "未识别"
            unknown.add(unit)
            unknown.lastIndex
        }
        return "说话人 " + if (index < 26) ('A' + index).toString() else (index + 1).toString()
    }
}

internal class SpeakerDiarization(manager: ModelManager, options: Bundle) : AutoCloseable {
    @Suppress("DEPRECATION")
    private val profiles = options.getParcelableArrayList<Bundle>("profiles").orEmpty().map {
        Voice(it.getString("name")!!, it.getBoolean("self"), normalize(it.getFloatArray("vector")!!))
    }
    private val knownOnly = options.getBoolean("knownOnly")
    private val clusters = SpeakerClusters(profiles, knownOnly)
    private val extractor = if (manager.installed(ModelManager.camp)) {
        val model = manager.verified(ModelManager.camp)
        SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model.path, 2, false, "cpu"))
    } else null
    val windowSeconds get() = if (extractor == null) 20 else 4

    init {
        check(extractor != null || !knownOnly)
    }

    fun maskPlan(input: java.io.InputStream, guard: () -> Unit): String {
        check(knownOnly && profiles.isNotEmpty())
        val buffer = FloatArray(64000)
        val plan = StringBuilder()
        var used = 0
        fun classify() {
            guard()
            val slice = if (used == buffer.size) buffer else buffer.copyOf(used)
            try {
                plan.append(if (identify(slice) == null) '0' else '1')
            } finally {
                slice.fill(0f)
                used = 0
            }
        }
        try {
            com.melonhu.echovault.audio.OpusStream.decode(input) { pcm, count ->
                var pos = 0
                while (pos < count) {
                    val n = minOf(count - pos, buffer.size - used)
                    pcm.copyInto(buffer, used, pos, pos + n)
                    used += n
                    pos += n
                    if (used == buffer.size) classify()
                }
            }
            if (used > 0) classify()
            return plan.toString()
        } finally {
            buffer.fill(0f)
        }
    }

    fun identify(samples: FloatArray) = clusters.assign(extract(samples))

    fun extract(samples: FloatArray): FloatArray? {
        val engine = extractor ?: return null
        if (samples.size < 16000) return null
        val stream = engine.createStream()
        return try {
            stream.acceptWaveform(samples, 16000)
            stream.inputFinished()
            if (engine.isReady(stream)) normalize(engine.compute(stream)) else null
        } finally {
            stream.release()
        }
    }

    override fun close() {
        extractor?.release()
        profiles.forEach { it.embedding.fill(0f) }
    }
}
