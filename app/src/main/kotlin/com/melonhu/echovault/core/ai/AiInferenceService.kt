package com.melonhu.echovault.core.ai

import android.app.Service
import android.content.Intent
import android.os.ParcelFileDescriptor
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.melonhu.echovault.audio.OpusStream
import com.melonhu.echovault.storage.StorageTierManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

internal data class ParsedSpeech(val text: String, val language: String, val emotion: String, val event: String)

internal object SenseVoiceParser {
    private val tokens = Regex("<\\|([^|]+)\\|>")
    private val emotions = setOf("ANGRY", "HAPPY", "SAD", "NEUTRAL")
    private val events = setOf("laughter", "cry", "cough", "sneezing", "applause")

    fun parse(text: String, language: String = "", emotion: String = "", event: String = ""): ParsedSpeech {
        val tags = tokens.findAll(text).map { it.groupValues[1] }.toList()
        fun clean(value: String) = value.removePrefix("<|").removeSuffix("|>")
        val lang = clean(language).ifEmpty { tags.firstOrNull { it in setOf("zh", "en", "ja", "ko", "yue") }.orEmpty() }
        val mood = (tags + clean(emotion)).map { it.uppercase() }.firstOrNull { it in emotions }.orEmpty()
        val sounds = (tags + clean(event)).map { it.lowercase() }.filter { it in events }.distinct()
        return ParsedSpeech(text.replace(tokens, "").trim(), lang, mood, sounds.joinToString(","))
    }

    fun millis(samples: Long) = samples / 16
}

/** Bound-only service. Remote AIDL calls execute on a Binder worker in :ai. */
internal class AiInferenceService : Service() {
    private val binder = object : IAiInference.Stub() {
        @Synchronized
        override fun transcribe(audio: ParcelFileDescriptor): String {
            return try {
                ParcelFileDescriptor.AutoCloseInputStream(audio).use { input ->
                    val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                    val config = OfflineRecognizerConfig().apply {
                        modelConfig.senseVoice.model = manager.verified(ModelManager.sense).path
                        modelConfig.senseVoice.language = "auto"
                        modelConfig.senseVoice.useInverseTextNormalization = true
                        modelConfig.tokens = manager.verified(ModelManager.tokens).path
                        modelConfig.numThreads = 2
                        modelConfig.modelType = "sense_voice"
                        modelConfig.debug = false
                    }
                    val recognizer = OfflineRecognizer(null, config)
                    try {
                        recognize(input, recognizer)
                    } finally {
                        recognizer.release()
                    }
                }
            } catch (_: Exception) {
                ""
            } finally {
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent) = binder

    private fun recognize(input: InputStream, recognizer: OfflineRecognizer): String {
        val result = JSONArray()
        val block = FloatArray(16000 * 20)
        var used = 0
        var start = 0L
        fun submit() {
            if (used == 0) return
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(if (used == block.size) block else block.copyOf(used), 16000)
                recognizer.decode(stream)
                val raw = recognizer.getResult(stream)
                val row = SenseVoiceParser.parse(raw.text, raw.lang, raw.emotion, raw.event)
                if (row.text.isNotEmpty() || row.event.isNotEmpty()) {
                    val first = raw.timestamps.firstOrNull()?.times(1000)?.toLong() ?: 0L
                    val end = SenseVoiceParser.millis(start + used)
                    val begin = (SenseVoiceParser.millis(start) + first).coerceIn(0L, end - 1)
                    result.put(JSONObject().put("start", begin).put("end", end).put("text", row.text)
                        .put("language", row.language).put("emotion", row.emotion).put("events", row.event))
                }
                start += used
                used = 0
            } finally {
                stream.release()
            }
        }
        try {
            OpusStream.decode(input) { pcm, count ->
                var offset = 0
                while (offset < count) {
                    val n = minOf(count - offset, block.size - used)
                    pcm.copyInto(block, used, offset, offset + n)
                    used += n
                    offset += n
                    if (used == block.size) submit()
                }
            }
            submit()
            return result.toString().also { require(it.length < 200000) }
        } finally {
            block.fill(0f)
        }
    }
}
