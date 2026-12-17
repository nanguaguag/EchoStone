package com.melonhu.echovault.audio

import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal interface LiveKwsBackend : AutoCloseable {
    fun acceptSamples(samples: FloatArray, count: Int): String?
    fun resetStream()
}

/**
 * Sherpa-ONNX offline KWS backend running strictly on already-captured 16 kHz mono PCM bursts.
 * Never opens a second AudioRecord stream.
 */
internal class SherpaLiveKwsBackend(
    private val spotter: KeywordSpotter,
    private val stream: OnlineStream
) : LiveKwsBackend {
    override fun acceptSamples(samples: FloatArray, count: Int): String? {
        if (count <= 0) return null
        val chunk = if (count == samples.size) samples else samples.copyOf(count)
        stream.acceptWaveform(chunk, 16000)
        var matched: String? = null
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            val keyword = spotter.getResult(stream).keyword
            if (keyword.isNotEmpty()) {
                matched = keyword
                spotter.reset(stream)
            }
        }
        return matched
    }

    override fun resetStream() {
        spotter.reset(stream)
    }

    override fun close() {
        runCatching { stream.release() }
        runCatching { spotter.release() }
    }

    companion object {
        internal fun encodeCustomKeywords(phrase: String, tokensText: String, keywordsText: String): String? {
            val clean = phrase.trim()
            if (clean.isEmpty()) return ""
            // Built-in keywords.txt already covers exact "@<phrase>" entries.
            if (keywordsText.lineSequence().any { it.substringAfter('@', "").trim() == clean }) return ""
            val vocab = tokensText.lineSequence()
                .map { it.substringBefore(' ').trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            val encoded = clean.filter { !it.isWhitespace() }.map { ch ->
                val s = ch.toString()
                if (s in vocab) s else return null
            }
            return if (encoded.isEmpty()) null else encoded.joinToString(" ") + " @" + clean
        }

        fun tryOpen(storage: StorageTierManager, customKeywords: String = ""): SherpaLiveKwsBackend? =
            tryOpenDetailed(storage, customKeywords).backend

        internal data class LiveKwsOpenResult(
            val backend: SherpaLiveKwsBackend? = null,
            val error: String? = null
        )

        internal fun tryOpenDetailed(storage: StorageTierManager, customKeywords: String = ""): LiveKwsOpenResult {
            if (storage.currentTier() != StorageTier.CE_HOT_VAULT) {
                return LiveKwsOpenResult(error = "设备尚未解锁，无法加载唤醒模型")
            }
            val models = ModelManager(storage)
            if (!ModelManager.kws.all { models.installed(it) }) {
                return LiveKwsOpenResult(error = "灵感唤醒词 5 件套尚未完整安装")
            }
            return try {
                val kwSpec = if (customKeywords.isBlank()) "" else {
                    val tokensFile = models.verified(ModelManager.kwsTokens)
                    val keywordsFile = models.verified(ModelManager.keywords)
                    encodeCustomKeywords(customKeywords, tokensFile.readText(), keywordsFile.readText())
                        ?: return LiveKwsOpenResult(error = "唤醒词包含词表不支持的字符")
                }
                val spotter = KeywordSpotter(null, KeywordSpotterConfig().apply {
                    modelConfig.transducer.encoder = models.verified(ModelManager.encoder).path
                    modelConfig.transducer.decoder = models.verified(ModelManager.decoder).path
                    modelConfig.transducer.joiner = models.verified(ModelManager.joiner).path
                    modelConfig.tokens = models.verified(ModelManager.kwsTokens).path
                    modelConfig.debug = false
                    modelConfig.numThreads = 1
                    keywordsFile = models.verified(ModelManager.keywords).path
                })
                val stream = try {
                    spotter.createStream(kwSpec)
                } catch (e: Exception) {
                    runCatching { spotter.release() }
                    return LiveKwsOpenResult(error = "唤醒流初始化失败 (${e.javaClass.simpleName})")
                }
                LiveKwsOpenResult(backend = SherpaLiveKwsBackend(spotter, stream))
            } catch (e: Exception) {
                LiveKwsOpenResult(error = "灵感唤醒引擎初始化失败 (${e.javaClass.simpleName})")
            }
        }
    }
}

/**
 * Opt-in offline KWS trigger detector for hands-free inspiration bookmarking (FLAG_INSPIRATION).
 * Uses a pre-allocated float scratch buffer to avoid hot-path allocations when fed PCM16 bursts.
 */
internal class KwsTriggerDetector(
    private val phrase: String,
    private val backend: LiveKwsBackend? = null,
    maxBurstSamples: Int = 16000
) : AutoCloseable {
    private val scratch = FloatArray(maxBurstSamples)

    @Volatile
    var flags: Int = 0
        private set

    fun observe(word: String) {
        val cleanPhrase = phrase.trim()
        val cleanWord = word.trim()
        if (cleanPhrase.isNotEmpty() && (cleanWord == cleanPhrase || cleanWord.contains(cleanPhrase))) {
            flags = SegmentRecord.FLAG_INSPIRATION or SegmentRecord.FLAG_PINNED
        }
    }

    /** Zero-allocation PCM16 little-endian ingestion on the capture owner thread. */
    fun feedPcm16(buffer: ByteBuffer, byteLength: Int): Boolean {
        val engine = backend ?: return false
        if (phrase.isBlank() || byteLength < 2) return false
        val totalSamples = byteLength / 2
        val view = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        view.position(0)
        var remaining = totalSamples
        var triggered = false
        while (remaining > 0) {
            val chunk = minOf(remaining, scratch.size)
            for (i in 0 until chunk) {
                scratch[i] = view.short.toFloat() / 32768.0f
            }
            val detected = engine.acceptSamples(scratch, chunk)
            if (detected != null) {
                observe(detected)
                if (flags != 0) triggered = true
            }
            remaining -= chunk
        }
        return triggered
    }

    fun consumeFlags(): Int {
        val current = flags
        flags = 0
        return current
    }

    fun reset() {
        flags = 0
        scratch.fill(0f)
        runCatching { backend?.resetStream() }
    }

    override fun close() {
        reset()
        runCatching { backend?.close() }
    }
}
