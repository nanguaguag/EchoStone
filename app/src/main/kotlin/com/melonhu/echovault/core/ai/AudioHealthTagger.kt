package com.melonhu.echovault.core.ai

import com.k2fsa.sherpa.onnx.*
import com.melonhu.echovault.audio.KwsTriggerDetector
import com.melonhu.echovault.audio.OpusStream
import org.json.JSONArray
import java.io.InputStream

internal class AcousticCounts {
    var snore = 0
    var cough = 0
    var sneeze = 0
    var gaps = 0
    var exposureMs: Long? = null
    private var previous = emptySet<String>()
    private var lastBreathEnd: Long? = null

    fun observe(labels: Set<Int>, startMs: Long, duration: Long, sleep: Boolean, calibratedDb: Double? = null) {
        val current = labels.mapNotNull(::label).toSet()
        val new = current - previous
        if ("snore" in new) snore++
        if ("cough" in new) cough++
        if ("sneeze" in new) sneeze++
        if (sleep && ("breath" in current || "snore" in current)) {
            val gap = lastBreathEnd?.let { startMs - it }
            if (gap != null && gap in 10000L..60000L) gaps++
            lastBreathEnd = startMs + duration
        }
        if (calibratedDb != null && calibratedDb.isFinite()) {
            exposureMs = (exposureMs ?: 0L) + if (calibratedDb > 85) duration else 0L
        }
        previous = current
    }

    companion object {
        fun label(index: Int): String? = when (index) {
            0 -> "speech"
            41 -> "breath"
            43 -> "snore"
            47 -> "cough"
            49 -> "sneeze"
            310, 388, 395, 399, 400 -> "alarm"
            else -> null
        }
    }
}

internal class AudioHealthTagger(private val models: ModelManager, private val checkpoint: () -> Unit) {
    fun analyze(input: InputStream, sleep: Boolean, phrase: String): String {
        val tagger = AudioTagging(null, AudioTaggingConfig().apply {
            model.ced = models.verified(ModelManager.ced).path
            model.numThreads = 2
            model.debug = false
            labels = models.verified(ModelManager.labels).path
            topK = 10
        })
        val detector = KwsTriggerDetector(phrase)
        try {
            checkpoint()
            val kws = if (phrase.isBlank()) null else KeywordSpotter(null, KeywordSpotterConfig().apply {
                modelConfig.transducer.encoder = models.verified(ModelManager.encoder).path
                modelConfig.transducer.decoder = models.verified(ModelManager.decoder).path
                modelConfig.transducer.joiner = models.verified(ModelManager.joiner).path
                modelConfig.tokens = models.verified(ModelManager.kwsTokens).path
                modelConfig.debug = false
                modelConfig.numThreads = 1
                keywordsFile = models.verified(ModelManager.keywords).path
            })
            try {
                val stream = kws?.createStream("")
                val samples = FloatArray(80000)
                val counts = AcousticCounts()
                var position = 0L
                var used = 0
                fun submit() {
                    if (used == 0) return
                    checkpoint()
                    val duration = used / 16L
                    samples.fill(0f, used)
                    val window = tagger.createStream()
                    try {
                        window.acceptWaveform(samples, 16000)
                        val labels = tagger.compute(window, 10).filter { it.prob >= 0.35f }.map { it.index }.toSet()
                        counts.observe(labels, position, duration, sleep)
                    } finally {
                        window.release()
                    }
                    if (stream != null && kws != null) {
                        checkpoint()
                        stream.acceptWaveform(samples, 16000)
                        while (kws.isReady(stream)) {
                            kws.decode(stream)
                            val word = kws.getResult(stream).keyword
                            if (word.isNotEmpty()) {
                                detector.observe(word)
                                kws.reset(stream)
                            }
                        }
                    }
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
                    checkpoint()
                    return JSONArray().put(counts.snore).put(counts.cough).put(counts.sneeze)
                        .put(counts.gaps).put(detector.flags).toString()
                } finally {
                    stream?.release()
                    samples.fill(0f)
                }
            } finally {
                kws?.release()
            }
        } finally {
            detector.reset()
            tagger.release()
        }
    }
}
