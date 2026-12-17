package com.melonhu.echovault.core.ai

import com.k2fsa.sherpa.onnx.AudioTagging
import com.k2fsa.sherpa.onnx.AudioTaggingConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.melonhu.echovault.audio.KwsTriggerDetector
import com.melonhu.echovault.audio.OpusStream
import org.json.JSONArray
import java.io.InputStream
import kotlin.math.log10
import kotlin.math.sqrt

internal class AcousticCounts {
    var snore = 0
    var cough = 0
    var sneeze = 0
    var gaps = 0
    var bruxism = 0
    var exposureMs: Long? = null
    private var previous = emptySet<String>()
    private var lastBreathEnd: Long? = null

    fun observe(labels: Set<Int>, startMs: Long, duration: Long, sleep: Boolean, calibratedDb: Double? = null) {
        val current = labels.mapNotNull(::label).toSet()
        val new = current - previous
        if ("snore" in new) snore++
        if ("cough" in new) cough++
        if ("sneeze" in new) sneeze++
        if ("bruxism" in new) bruxism++
        if (sleep && ("breath" in current || "snore" in current)) {
            val gap = lastBreathEnd?.let { startMs - it }
            if (gap != null && gap in 10000L..60000L) gaps++
            lastBreathEnd = startMs + duration
        }
        if (calibratedDb != null && calibratedDb.isFinite()) {
            exposureMs = (exposureMs ?: 0L) + if (calibratedDb > 85.0) duration else 0L
        }
        previous = current
    }

    companion object {
        // Default 0 dBFS -> 94 dB SPL nominal MEMS microphone reference (can be adjusted per device).
        const val DEFAULT_REFERENCE_SPL_DB = 94.0
        // CED /patch_embed/proj/Conv requires >= 16 Mel frames; skipping windows < 1.0 s prevents native Ort::Exception SIGABRT.
        const val MIN_CED_SAMPLES = 16000

        fun shouldRunCedTagging(sampleCount: Int): Boolean = sampleCount >= MIN_CED_SAMPLES

        fun estimateSplDb(samples: FloatArray, count: Int, referenceSplDb: Double = DEFAULT_REFERENCE_SPL_DB): Double {
            if (count <= 0) return 0.0
            var sumSq = 0.0
            val n = minOf(count, samples.size)
            for (i in 0 until n) {
                val s = samples[i].toDouble()
                sumSq += s * s
            }
            val rms = sqrt(sumSq / n)
            if (rms <= 1e-9) return 0.0
            val dbfs = 20.0 * log10(rms)
            return (dbfs + referenceSplDb).coerceAtLeast(0.0)
        }

        fun label(index: Int): String? = when (index) {
            0 -> "speech"
            41 -> "breath"
            43 -> "snore"
            47 -> "cough"
            49 -> "sneeze"
            53, 472 -> "bruxism"
            310, 388, 395, 399, 400 -> "alarm"
            else -> null
        }
    }
}

internal class AudioHealthTagger(
    private val models: ModelManager,
    private val sharedTagger: AudioTagging? = null,
    private val sharedKws: KeywordSpotter? = null,
    private val checkpoint: () -> Unit
) {
    fun analyze(input: InputStream, sleep: Boolean, phrase: String): String {
        val ownsTagger = sharedTagger == null
        val tagger = sharedTagger ?: AudioTagging(null, AudioTaggingConfig().apply {
            model.ced = models.verified(ModelManager.ced).path
            model.numThreads = optimalOnnxThreads()
            model.debug = false
            labels = models.verified(ModelManager.labels).path
            topK = 10
        })
        val detector = KwsTriggerDetector(phrase)
        try {
            checkpoint()
            val ownsKws = sharedKws == null && phrase.isNotBlank()
            val kws = sharedKws ?: if (phrase.isBlank()) null else runCatching {
                KeywordSpotter(null, KeywordSpotterConfig().apply {
                    modelConfig.transducer.encoder = models.verified(ModelManager.encoder).path
                    modelConfig.transducer.decoder = models.verified(ModelManager.decoder).path
                    modelConfig.transducer.joiner = models.verified(ModelManager.joiner).path
                    modelConfig.tokens = models.verified(ModelManager.kwsTokens).path
                    modelConfig.debug = false
                    modelConfig.numThreads = minOf(2, optimalOnnxThreads())
                    keywordsFile = models.verified(ModelManager.keywords).path
                })
            }.getOrNull()
            var stream = try {
                val kwSpec = if (kws == null) null else runCatching {
                    com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords(
                        phrase,
                        models.verified(ModelManager.kwsTokens).readText(),
                        models.verified(ModelManager.keywords).readText()
                    )
                }.getOrNull()
                if (kws != null && kwSpec != null) {
                    runCatching { kws.createStream(kwSpec) }.getOrNull()
                } else null
            } catch (_: Exception) {
                null
            }
            try {
                val samples = FloatArray(80000)
                val counts = AcousticCounts()
                var position = 0L
                var used = 0
                fun drainKws() {
                    val s = stream ?: return
                    val spotter = kws ?: return
                    runCatching {
                        while (spotter.isReady(s)) {
                            spotter.decode(s)
                            val word = spotter.getResult(s).keyword
                            if (word.isNotEmpty()) {
                                detector.observe(word)
                                spotter.reset(s)
                            }
                        }
                    }.onFailure {
                        runCatching { s.release() }
                        stream = null
                    }
                }
                fun submit() {
                    if (used == 0) return
                    checkpoint()
                    val duration = used / 16L
                    val slice = if (used == samples.size) samples else samples.copyOf(used)
                    val db = AcousticCounts.estimateSplDb(slice, used)
                    if (AcousticCounts.shouldRunCedTagging(used)) {
                        val window = tagger.createStream()
                        try {
                            window.acceptWaveform(slice, 16000)
                            val labels = tagger.compute(window, 10).filter { it.prob >= 0.35f }.map { it.index }.toSet()
                            counts.observe(labels, position, duration, sleep, calibratedDb = db)
                        } finally {
                            window.release()
                        }
                    } else {
                        counts.observe(emptySet(), position, duration, sleep, calibratedDb = db)
                    }
                    val activeKwsStream = stream
                    if (activeKwsStream != null) {
                        checkpoint()
                        runCatching { activeKwsStream.acceptWaveform(slice, 16000) }
                        drainKws()
                    }
                    if (slice !== samples) slice.fill(0f)
                    position += duration
                    used = 0
                }
                try {
                    OpusStream.decode(input) { pcm, count ->
                        var offset = 0
                        while (offset < count) {
                            val n = minOf(count - offset, samples.size - used)
                            pcm.copyInto(samples, used, offset, offset + n)
                            used += n
                            offset += n
                            if (used == samples.size) submit()
                        }
                    }
                    submit()
                    val tailStream = stream
                    if (tailStream != null) {
                        runCatching { tailStream.inputFinished() }
                        drainKws()
                    }
                    checkpoint()
                    return JSONArray()
                        .put(counts.snore)
                        .put(counts.cough)
                        .put(counts.sneeze)
                        .put(counts.gaps)
                        .put(counts.bruxism)
                        .put(counts.exposureMs ?: 0L)
                        .put(detector.flags)
                        .toString()
                } finally {
                    stream?.release()
                    samples.fill(0f)
                }
            } finally {
                if (ownsKws) kws?.release()
            }
        } finally {
            detector.reset()
            if (ownsTagger) tagger.release()
        }
    }
}
