package com.melonhu.echovault.core.ai

import android.os.Bundle
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.melonhu.echovault.storage.Voice
import com.melonhu.echovault.storage.normalize
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

internal fun trimSilenceForEmbedding(
    samples: FloatArray,
    frameSamples: Int = 320,
    rmsThreshold: Float = 0.015f,
    minSamples: Int = 8000
): FloatArray {
    if (samples.size < minSamples || frameSamples <= 0) return samples
    val frameCount = samples.size / frameSamples
    if (frameCount <= 0) return samples
    val rms = FloatArray(frameCount)
    var peak = 0f
    for (f in 0 until frameCount) {
        val off = f * frameSamples
        var sum = 0.0
        for (i in off until off + frameSamples) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        val value = sqrt(sum / frameSamples).toFloat()
        rms[f] = value
        if (value > peak) peak = value
    }
    fun compact(threshold: Float): FloatArray? {
        val keep = BooleanArray(frameCount)
        for (f in 0 until frameCount) {
            if (rms[f] >= threshold) {
                keep[f] = true
                if (f > 0) keep[f - 1] = true
                if (f + 1 < frameCount) keep[f + 1] = true
            }
        }
        val keptFrames = keep.count { it }
        val keptSamples = keptFrames * frameSamples
        if (keptSamples < minSamples) return null
        if (keptFrames == frameCount) return samples
        val out = FloatArray(keptSamples)
        var dst = 0
        for (f in 0 until frameCount) {
            if (!keep[f]) continue
            samples.copyInto(out, dst, f * frameSamples, (f + 1) * frameSamples)
            dst += frameSamples
        }
        return out
    }
    return compact(rmsThreshold)
        ?: compact(maxOf(0.003f, peak * 0.15f))
        ?: samples
}

internal class SpeakerClusters(private val profiles: List<Voice>, private val knownOnly: Boolean) {
    private class Cluster(var centroid: FloatArray, var count: Int)

    private val unknown = mutableListOf<Cluster>()

    fun matchProfile(unit: FloatArray): Voice? {
        if (profiles.isEmpty()) return null
        fun cosine(other: FloatArray): Double {
            if (unit.size != other.size) return -1.0
            return unit.indices.sumOf { unit[it].toDouble() * other[it] }
        }
        var best: Voice? = null
        var bestScore = -2.0
        var secondScore = -2.0
        for (p in profiles) {
            val s = cosine(p.embedding)
            if (s > bestScore) {
                secondScore = bestScore
                bestScore = s
                best = p
            } else if (s > secondScore) {
                secondScore = s
            }
        }
        if (best == null || bestScore < PROFILE_MATCH_THRESHOLD) return null
        if (profiles.size > 1 && bestScore < PROFILE_CONFIDENT_THRESHOLD && (bestScore - secondScore) < PROFILE_MARGIN) {
            return null
        }
        return best
    }

    fun formatProfile(match: Voice): String =
        if (match.self) "本人 · ${match.label}" else "已授权 · ${match.label}"

    fun assign(sample: FloatArray?): String? {
        if (sample == null) return if (knownOnly) null else "未识别"
        val unit = runCatching { normalize(sample) }.getOrNull() ?: return if (knownOnly) null else "未识别"
        fun cosine(other: FloatArray): Double {
            if (unit.size != other.size) return -1.0
            return unit.indices.sumOf { unit[it].toDouble() * other[it] }
        }
        val match = matchProfile(unit)
        if (match != null) return formatProfile(match)
        if (knownOnly) return null
        val nearest = unknown.indices.maxByOrNull { cosine(unknown[it].centroid) }
        val index = if (nearest != null && cosine(unknown[nearest].centroid) >= CLUSTER_MATCH_THRESHOLD) {
            val cluster = unknown[nearest]
            val merged = FloatArray(unit.size) { cluster.centroid[it] * cluster.count + unit[it] }
            runCatching { normalize(merged) }.getOrNull()?.let {
                cluster.centroid = it
                cluster.count += 1
            }
            nearest
        } else {
            if (unknown.size == 32) return "未识别"
            unknown.add(Cluster(unit, 1))
            unknown.lastIndex
        }
        return "说话人 " + if (index < 26) ('A' + index).toString() else (index + 1).toString()
    }

    /**
     * Two-pass assignment for full-segment relabeling: clusters all embeddings first,
     * then reconciles each cluster's averaged centroid against enrolled profiles so noisy
     * individual turns still inherit the speaker's enrolled identity consistently.
     */
    fun assignAll(samples: List<FloatArray?>): List<String> {
        val units = samples.map { s -> s?.let { runCatching { normalize(it) }.getOrNull() } }
        val directLabels = MutableList<String?>(units.size) { null }
        val clusterAssignments = IntArray(units.size) { -1 }
        val localClusters = mutableListOf<Cluster>()

        fun cosine(a: FloatArray, b: FloatArray): Double {
            if (a.size != b.size) return -1.0
            return a.indices.sumOf { a[it].toDouble() * b[it] }
        }

        for (i in units.indices) {
            val unit = units[i] ?: continue
            val direct = matchProfile(unit)
            if (direct != null) {
                directLabels[i] = formatProfile(direct)
                continue
            }
            val nearest = localClusters.indices.maxByOrNull { cosine(unit, localClusters[it].centroid) }
            val idx = if (nearest != null && cosine(unit, localClusters[nearest].centroid) >= CLUSTER_MATCH_THRESHOLD) {
                val c = localClusters[nearest]
                val merged = FloatArray(unit.size) { c.centroid[it] * c.count + unit[it] }
                runCatching { normalize(merged) }.getOrNull()?.let {
                    c.centroid = it
                    c.count += 1
                }
                nearest
            } else if (localClusters.size < 32) {
                localClusters.add(Cluster(unit, 1))
                localClusters.lastIndex
            } else {
                -1
            }
            clusterAssignments[i] = idx
        }

        // Reconcile each cluster centroid against enrolled profiles.
        val clusterResolved = Array<String?>(localClusters.size) { null }
        var nextUnknownIdx = 0
        for (cIdx in localClusters.indices) {
            val matched = matchProfile(localClusters[cIdx].centroid)
            clusterResolved[cIdx] = if (matched != null) {
                formatProfile(matched)
            } else {
                val labelIdx = nextUnknownIdx++
                "说话人 " + if (labelIdx < 26) ('A' + labelIdx).toString() else (labelIdx + 1).toString()
            }
        }

        return List(units.size) { i ->
            directLabels[i]
                ?: clusterAssignments[i].takeIf { it >= 0 }?.let { clusterResolved[it] }
                ?: "未识别"
        }
    }

    companion object {
        const val PROFILE_MATCH_THRESHOLD = 0.48
        const val PROFILE_CONFIDENT_THRESHOLD = 0.56
        const val PROFILE_MARGIN = 0.05
        const val CLUSTER_MATCH_THRESHOLD = 0.46
    }
}

internal class SpeakerDiarization(
    manager: ModelManager,
    options: Bundle,
    sharedExtractor: SpeakerEmbeddingExtractor? = null
) : AutoCloseable {
    @Suppress("DEPRECATION")
    private val profiles = options.getParcelableArrayList<Bundle>("profiles").orEmpty().map {
        Voice(it.getString("name")!!, it.getBoolean("self"), normalize(it.getFloatArray("vector")!!))
    }
    private val knownOnly = options.getBoolean("knownOnly")
    private val clusters = SpeakerClusters(profiles, knownOnly)
    private val ownsExtractor = sharedExtractor == null && manager.installed(ModelManager.camp)
    private val extractor = sharedExtractor ?: if (manager.installed(ModelManager.camp)) {
        val model = manager.verified(ModelManager.camp)
        SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model.path, optimalOnnxThreads(), false, "cpu"))
    } else null
    val windowSeconds get() = if (extractor == null) 20 else 4

    init {
        check(extractor != null || !knownOnly)
        check(!knownOnly || profiles.isNotEmpty())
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

    fun relabelRanges(input: java.io.InputStream, rangesJson: String, guard: () -> Unit): String {
        check(extractor != null)
        data class Range(val index: Int, val startSample: Long, val endSample: Long)
        val parsed = JSONArray(rangesJson)
        val ranges = List(parsed.length()) { i ->
            val obj = parsed.getJSONObject(i)
            val start = obj.getLong("start").coerceAtLeast(0L) * 16L
            val rawEnd = obj.getLong("end").coerceAtLeast(start / 16L + 1L) * 16L
            Range(obj.getInt("index"), start, minOf(rawEnd, start + 160_000L))
        }.sortedBy { it.startSample }
        if (ranges.isEmpty()) return "[]"
        val extracted = ArrayList<Pair<Int, FloatArray?>>(ranges.size)
        var rangeIdx = 0
        var active = ranges[0]
        var buf = FloatArray((active.endSample - active.startSample).toInt().coerceAtLeast(16))
        var used = 0
        var samplePos = 0L
        fun flushActive() {
            guard()
            val slice = if (used == buf.size) buf else buf.copyOf(used)
            try {
                extracted.add(active.index to extract(slice))
            } finally {
                if (slice !== buf) slice.fill(0f)
                buf.fill(0f)
                used = 0
            }
            rangeIdx++
            if (rangeIdx < ranges.size) {
                active = ranges[rangeIdx]
                val needed = (active.endSample - active.startSample).toInt().coerceAtLeast(16)
                if (buf.size != needed) buf = FloatArray(needed)
            }
        }
        try {
            com.melonhu.echovault.audio.OpusStream.decode(input) { pcm, count ->
                var offset = 0
                while (offset < count && rangeIdx < ranges.size) {
                    val chunkStart = samplePos + offset
                    val chunkEnd = samplePos + count
                    if (chunkEnd <= active.startSample) break
                    if (chunkStart < active.startSample) {
                        offset += (active.startSample - chunkStart).toInt()
                        continue
                    }
                    if (chunkStart >= active.endSample) {
                        flushActive()
                        continue
                    }
                    val copy = minOf(count - offset, (active.endSample - chunkStart).toInt(), buf.size - used)
                    if (copy > 0) {
                        pcm.copyInto(buf, used, offset, offset + copy)
                        used += copy
                        offset += copy
                    }
                    if (samplePos + offset >= active.endSample) flushActive()
                }
                samplePos += count
            }
            while (rangeIdx < ranges.size) flushActive()
            val labels = clusters.assignAll(extracted.map { it.second })
            val out = JSONArray()
            for (i in extracted.indices) {
                out.put(JSONObject().put("index", extracted[i].first).put("speaker", labels[i]))
            }
            return out.toString()
        } finally {
            extracted.forEach { it.second?.fill(0f) }
            buf.fill(0f)
        }
    }

    fun identify(samples: FloatArray) = clusters.assign(extract(samples))

    fun extract(samples: FloatArray, minSamples: Int = 8000): FloatArray? {
        val engine = extractor ?: return null
        if (samples.size < minSamples) return null
        val voiced = trimSilenceForEmbedding(samples, minSamples = minSamples)
        val stream = engine.createStream()
        return try {
            stream.acceptWaveform(voiced, 16000)
            stream.inputFinished()
            if (engine.isReady(stream)) runCatching { normalize(engine.compute(stream)) }.getOrNull() else null
        } finally {
            if (voiced !== samples) voiced.fill(0f)
            stream.release()
        }
    }

    override fun close() {
        if (ownsExtractor) extractor?.release()
        profiles.forEach { it.embedding.fill(0f) }
    }
}
