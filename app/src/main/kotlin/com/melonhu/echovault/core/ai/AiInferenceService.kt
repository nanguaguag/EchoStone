package com.melonhu.echovault.core.ai

import android.app.Service
import android.os.Bundle
import com.melonhu.echovault.core.sync.ColdRemote
import com.melonhu.echovault.core.sync.Destination
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Process
import androidx.core.content.ContextCompat
import java.io.EOFException
import java.util.concurrent.atomic.AtomicBoolean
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

/** Splits continuous PCM at quiet valleys and pads chunk tails so SenseVoice keeps final words. */
internal object SpeechChunker {
    const val SAMPLE_RATE = 16000
    const val TAIL_PAD_SAMPLES = 6400  // 400 ms zero padding for SenseVoice encoder tail
    private const val FRAME_SAMPLES = 320  // 20 ms
    private const val PAUSE_FRAMES = 10  // 200 ms continuous low energy
    private const val QUIET_RMS = 0.015f

    fun findSplit(samples: FloatArray, used: Int, minSamples: Int, maxSamples: Int): Int {
        if (used < maxSamples) return used
        val lo = minSamples.coerceIn(FRAME_SAMPLES, used - FRAME_SAMPLES)
        val hi = maxSamples.coerceIn(lo, used)
        var quietRun = 0
        var end = hi
        while (end - FRAME_SAMPLES >= lo) {
            val frameStart = end - FRAME_SAMPLES
            if (frameRms(samples, frameStart, FRAME_SAMPLES) <= QUIET_RMS) {
                quietRun++
                if (quietRun >= PAUSE_FRAMES) return frameStart + (quietRun * FRAME_SAMPLES) / 2
            } else {
                quietRun = 0
            }
            end -= FRAME_SAMPLES
        }
        val searchLo = maxOf(lo, hi - 3 * SAMPLE_RATE)
        var bestPos = hi
        var bestRms = Float.MAX_VALUE
        var pos = searchLo
        while (pos + FRAME_SAMPLES * 2 <= hi) {
            val rms = frameRms(samples, pos, FRAME_SAMPLES * 2)
            if (rms < bestRms) {
                bestRms = rms
                bestPos = pos + FRAME_SAMPLES
            }
            pos += FRAME_SAMPLES
        }
        return bestPos.coerceIn(lo, hi)
    }

    fun padTail(samples: FloatArray, padSamples: Int = TAIL_PAD_SAMPLES): FloatArray {
        if (padSamples <= 0) return samples
        return samples.copyOf(samples.size + padSamples)
    }

    private fun frameRms(samples: FloatArray, offset: Int, count: Int): Float {
        var sum = 0.0
        for (i in offset until offset + count) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return kotlin.math.sqrt(sum / count).toFloat()
    }
}

/** Bound-only service. Remote AIDL calls execute on a Binder worker in :ai. */
internal class AiInferenceService : Service() {
    private val foreground = java.util.concurrent.atomic.AtomicLong()
    private val running = AtomicBoolean()
    private val batchCancelled = AtomicBoolean()
    private val powerChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = abortInference()
    }

    // The native decoder cannot interrupt an in-flight ONNX call. Only this dedicated
    // child process may terminate itself. The app retains all pending database rows.
    private fun abortInference() {
        batchCancelled.set(true)
        if (running.get() && foreground.get() == 0L && Application.getProcessName() == "$packageName:ai") {
            Process.killProcess(Process.myPid())
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_POWER_DISCONNECTED).apply { addAction(Intent.ACTION_SCREEN_ON) }
        ContextCompat.registerReceiver(this, powerChanged, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        runCatching { live?.release() }
        live = null
        runCatching { LocalLlmEngine.release() }
        unregisterReceiver(powerChanged)
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            if (!running.get() && foreground.get() == 0L) {
                Thread({
                    synchronized(binder) {
                        if (!running.get() && foreground.get() == 0L) {
                            runCatching { live?.release() }
                            live = null
                        }
                    }
                    if (!running.get() && foreground.get() == 0L) {
                        runCatching { LocalLlmEngine.release() }
                    }
                }, "EchoVault-AiTrim").apply { isDaemon = true }.start()
            } else {
                abortInference()
            }
        }
    }

    private var live: OfflineRecognizer? = null

    private val binder = object : IAiInference.Stub() {
        @Synchronized
        override fun syncCold(sealedFile: ParcelFileDescriptor, options: Bundle): Boolean {
            batchCancelled.set(false)
            running.set(true)
            return try {
                ParcelFileDescriptor.AutoCloseInputStream(sealedFile).use { input ->
                    check(android.os.Binder.getCallingUid() == Process.myUid())
                    check(Application.getProcessName() == "$packageName:ai")
                    check(!batchCancelled.get())
                    val destination = Destination(
                        options.getString("base")!!, options.getString("user")!!,
                        options.getString("password")!!, options.getString("region")!!
                    )
                    ColdRemote(destination) {
                        check(!batchCancelled.get() && AiBatchPolicy.eligibleStrict(this@AiInferenceService))
                    }.upload(
                        options.getString("key")!!, options.getLong("size"), options.getByteArray("digest")!!, input
                    )
                    true
                }
            } catch (_: Exception) {
                false
            } finally {
                running.set(false)
            }
        }

        @Synchronized
        override fun embed(texts: Array<String>): FloatArray {
            batchCancelled.set(false)
            running.set(true)
            return try {
                check(android.os.Binder.getCallingUid() == Process.myUid())
                check(Application.getProcessName() == "$packageName:ai")
                require(texts.size in 1..32 && texts.all { it.length <= 2048 })
                check(!batchCancelled.get() && AiBatchPolicy.eligible(this@AiInferenceService))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                TextEmbeddingEngine(manager).use { engine ->
                    val result = FloatArray(texts.size * 512)
                    for ((i, text) in texts.withIndex()) {
                        check(!batchCancelled.get() && AiBatchPolicy.eligible(this@AiInferenceService))
                        engine.encode(text).copyInto(result, i * 512)
                    }
                    result
                }
            } catch (_: Exception) {
                FloatArray(0)
            } catch (_: LinkageError) {
                FloatArray(0)
            } finally {
                running.set(false)
            }
        }

        @Synchronized
        override fun embedQuery(text: String): FloatArray {
            return try {
                check(android.os.Binder.getCallingUid() == Process.myUid())
                check(Application.getProcessName() == "$packageName:ai")
                val trimmed = text.trim()
                require(trimmed.length in 1..256)
                val power = getSystemService(android.os.PowerManager::class.java)
                val memory = android.app.ActivityManager.MemoryInfo()
                getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(memory)
                check(power != null && power.isInteractive &&
                    power.currentThermalStatus < android.os.PowerManager.THERMAL_STATUS_SEVERE &&
                    !memory.lowMemory)
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                TextEmbeddingEngine(manager).use { engine -> engine.encode(trimmed) }
            } catch (_: Exception) {
                FloatArray(0)
            } catch (_: LinkageError) {
                FloatArray(0)
            }
        }

        @Synchronized
        override fun generate(prompt: String): String {
            batchCancelled.set(false)
            running.set(true)
            return try {
                check(android.os.Binder.getCallingUid() == Process.myUid())
                check(Application.getProcessName() == "$packageName:ai")
                check(!batchCancelled.get() && LlmPolicy.eligible(this@AiInferenceService))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                LocalLlmEngine.run(this@AiInferenceService, manager, prompt)
            } catch (_: Exception) {
                ""
            } catch (_: LinkageError) {
                ""
            } finally {
                running.set(false)
            }
        }

        @Synchronized
        override fun generateForeground(prompt: String, requestId: Long): String {
            check(android.os.Binder.getCallingUid() == Process.myUid())
            foreground.set(requestId)
            return try {
                check(android.os.Binder.getCallingUid() == Process.myUid())
                check(Application.getProcessName() == "$packageName:ai")
                check(LlmPolicy.foregroundEligible(this@AiInferenceService))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                LocalLlmEngine.runForeground(this@AiInferenceService, manager, prompt)
            } catch (_: Exception) {
                ""
            } catch (_: LinkageError) {
                ""
            } finally {
                foreground.set(0)
            }
        }

        override fun cancelForeground(requestId: Long) {
            if (android.os.Binder.getCallingUid() == Process.myUid() && requestId != 0L &&
                Application.getProcessName() == "$packageName:ai" && foreground.compareAndSet(requestId, 0)
            ) Process.killProcess(Process.myPid())
        }

        @Synchronized
        override fun embedManual(texts: Array<String>, requestId: Long): FloatArray {
            check(android.os.Binder.getCallingUid() == Process.myUid())
            if (requestId != 0L) foreground.set(requestId)
            running.set(true)
            return try {
                check(Application.getProcessName() == "$packageName:ai")
                require(texts.size in 1..32 && texts.all { it.length <= 2048 })
                check(AiBatchPolicy.manualBackgroundEligible(this@AiInferenceService))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                TextEmbeddingEngine(manager).use { engine ->
                    val result = FloatArray(texts.size * 512)
                    for ((i, text) in texts.withIndex()) {
                        check(AiBatchPolicy.manualBackgroundEligible(this@AiInferenceService))
                        engine.encode(text).copyInto(result, i * 512)
                    }
                    result
                }
            } catch (_: Exception) {
                FloatArray(0)
            } catch (_: LinkageError) {
                FloatArray(0)
            } finally {
                if (requestId != 0L) foreground.compareAndSet(requestId, 0L)
                running.set(false)
            }
        }

        @Synchronized
        override fun generateManual(prompt: String, requestId: Long): String {
            check(android.os.Binder.getCallingUid() == Process.myUid())
            if (requestId != 0L) foreground.set(requestId)
            running.set(true)
            return try {
                check(Application.getProcessName() == "$packageName:ai")
                check(LlmPolicy.manualEligible(this@AiInferenceService))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                LocalLlmEngine.runManual(this@AiInferenceService, manager, prompt)
            } catch (e: Exception) {
                android.util.Log.w("EchoVaultAi", "generateManual failed: ${e.javaClass.simpleName}")
                ""
            } catch (e: LinkageError) {
                android.util.Log.w("EchoVaultAi", "generateManual linkage failed: ${e.javaClass.simpleName}")
                ""
            } finally {
                if (requestId != 0L) foreground.compareAndSet(requestId, 0L)
                running.set(false)
            }
        }

        @Synchronized
        override fun finishGenerate() {
            check(android.os.Binder.getCallingUid() == Process.myUid())
            LocalLlmEngine.release()
        }

        @Synchronized
        override fun finishCaptions() {
            check(android.os.Binder.getCallingUid() == Process.myUid())
            live?.release()
            live = null
        }

        @Synchronized
        override fun caption(samples: FloatArray): String {
            check(android.os.Binder.getCallingUid() == Process.myUid())
            require(samples.size == 48000)
            val context = this@AiInferenceService
            check(context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true)
            val recognizer = live ?: run {
                val manager = ModelManager(StorageTierManager.create(context))
                val config = OfflineRecognizerConfig().apply {
                    modelConfig.senseVoice.model = manager.verified(ModelManager.sense).path
                    modelConfig.tokens = manager.verified(ModelManager.tokens).path
                    modelConfig.numThreads = 2
                    modelConfig.modelType = "sense_voice"
                    modelConfig.debug = false
                }
                OfflineRecognizer(null, config).also { live = it }
            }
            val stream = recognizer.createStream()
            return try {
                stream.acceptWaveform(samples, 16000)
                recognizer.decode(stream)
                SenseVoiceParser.parse(recognizer.getResult(stream).text).text.take(1024)
            } finally {
                stream.release()
                samples.fill(0f)
            }
        }

        override fun cancelBatch() {
            if (android.os.Binder.getCallingUid() == Process.myUid()) abortInference()
        }

        @Synchronized
        override fun transcribe(audio: ParcelFileDescriptor, options: Bundle): String {
            val isForeground = options.getBoolean("foreground", false)
            val isManual = options.getBoolean("manual", false)
            val reqId = if (isForeground || isManual) options.getLong("requestId", 0L) else 0L
            if (!isForeground && !isManual) batchCancelled.set(false)
            if (reqId != 0L) foreground.set(reqId)
            running.set(true)
            fun checkAllowed() {
                when {
                    isManual -> check(AiBatchPolicy.manualBackgroundEligible(this@AiInferenceService))
                    isForeground -> check(AiBatchPolicy.foregroundAsrEligible(this@AiInferenceService))
                    else -> check(!batchCancelled.get() && AiBatchPolicy.eligible(this@AiInferenceService))
                }
            }
            return try {
                ParcelFileDescriptor.AutoCloseInputStream(audio).use { input ->
                    check(android.os.Binder.getCallingUid() == Process.myUid())
                    check(Application.getProcessName() == "$packageName:ai")
                    checkAllowed()
                    val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                    if (options.getBoolean("audioPrivacy")) {
                        check(options.getBoolean("knownOnly"))
                        return SpeakerDiarization(manager, options).use { detector ->
                            detector.maskPlan(input) { checkAllowed() }
                        }
                    }
                    if (options.getBoolean("health")) {
                        return AudioHealthTagger(manager) { checkAllowed() }
                            .analyze(input, options.getBoolean("sleep"), options.getString("phrase").orEmpty())
                    }
                    if (options.getBoolean("relabel")) {
                        return SpeakerDiarization(manager, options).use { detector ->
                            detector.relabelRanges(input, options.getString("ranges").orEmpty()) { checkAllowed() }
                        }
                    }
                    if (options.getBoolean("enroll")) {
                        val startMs = options.getLong("startMs", 0L).coerceAtLeast(0L)
                        val endMs = options.getLong("endMs", 0L)
                        val skipTarget = startMs * 16L
                        val targetLen = if (endMs > startMs) {
                            ((endMs - startMs) * 16L).coerceIn(16000L, 160_000L).toInt()
                        } else {
                            64000
                        }
                        val sample = FloatArray(targetLen)
                        var skipped = 0L
                        var used = 0
                        var slice: FloatArray? = null
                        try {
                            OpusStream.decode(input) { pcm, count ->
                                var offset = 0
                                if (skipped < skipTarget) {
                                    val skipNow = minOf(count.toLong(), skipTarget - skipped)
                                    skipped += skipNow
                                    offset += skipNow.toInt()
                                }
                                if (offset < count && used < sample.size) {
                                    val n = minOf(count - offset, sample.size - used)
                                    pcm.copyInto(sample, used, offset, offset + n)
                                    used += n
                                }
                            }
                            checkAllowed()
                            slice = sample.copyOf(used)
                            val vector = SpeakerDiarization(manager, options).use {
                                checkNotNull(it.extract(slice, minSamples = 16000))
                            }
                            return JSONArray(vector).toString()
                        } finally {
                            slice?.fill(0f)
                            sample.fill(0f)
                        }
                    }
                    val config = OfflineRecognizerConfig().apply {
                        modelConfig.senseVoice.model = manager.verified(ModelManager.sense).path
                        modelConfig.senseVoice.language = "auto"
                        modelConfig.senseVoice.useInverseTextNormalization = true
                        modelConfig.tokens = manager.verified(ModelManager.tokens).path
                        modelConfig.numThreads = 2
                        modelConfig.modelType = "sense_voice"
                        modelConfig.debug = false
                    }
                    checkAllowed()
                    val recognizer = OfflineRecognizer(null, config)
                    try {
                        checkAllowed()
                        SpeakerDiarization(manager, options).use { recognize(input, recognizer, it, ::checkAllowed) }
                    } finally {
                        recognizer.release()
                    }
                }
            } catch (_: EOFException) {
                "corrupt"
            } catch (_: LinkageError) {
                ""
            } catch (_: Exception) {
                ""
            } finally {
                if (reqId != 0L) foreground.compareAndSet(reqId, 0L)
                running.set(false)
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent) = binder

    private fun recognize(
        input: InputStream,
        recognizer: OfflineRecognizer,
        speakers: SpeakerDiarization,
        checkAllowed: () -> Unit = { check(!batchCancelled.get() && AiBatchPolicy.eligible(this)) }
    ): String {
        val result = JSONArray()
        val hasDiarization = speakers.windowSeconds < 10
        val minSamples = SpeechChunker.SAMPLE_RATE * if (hasDiarization) 4 else 12
        val maxSamples = SpeechChunker.SAMPLE_RATE * if (hasDiarization) 10 else 20
        val block = FloatArray(maxSamples)
        var used = 0
        var start = 0L
        fun submit(flushAll: Boolean) {
            val count = if (flushAll) used else SpeechChunker.findSplit(block, used, minSamples, maxSamples)
            if (count < 16) {
                start += count
                if (count < used) block.copyInto(block, 0, count, used)
                block.fill(0f, used - count, used)
                used -= count
                return
            }
            checkAllowed()
            val samples = block.copyOf(count)
            val padded = SpeechChunker.padTail(samples)
            val stream = recognizer.createStream()
            try {
                val speaker = speakers.identify(samples)
                if (speaker != null) {
                    stream.acceptWaveform(padded, SpeechChunker.SAMPLE_RATE)
                    checkAllowed()
                    recognizer.decode(stream)
                    val raw = recognizer.getResult(stream)
                    val row = SenseVoiceParser.parse(raw.text, raw.lang, raw.emotion, raw.event)
                    if (row.text.isNotEmpty() || row.event.isNotEmpty()) {
                        val first = raw.timestamps.firstOrNull()?.times(1000)?.toLong() ?: 0L
                        val end = SenseVoiceParser.millis(start + count).coerceAtLeast(1L)
                        val begin = (SenseVoiceParser.millis(start) + first).coerceIn(0L, end - 1)
                        result.put(JSONObject().put("start", begin).put("end", end).put("text", row.text)
                            .put("speaker", speaker).put("language", row.language).put("emotion", row.emotion).put("events", row.event))
                    }
                }
                start += count
                val remain = used - count
                if (remain > 0) block.copyInto(block, 0, count, used)
                block.fill(0f, remain, used)
                used = remain
            } finally {
                padded.fill(0f)
                samples.fill(0f)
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
                    if (used == block.size) submit(flushAll = false)
                }
            }
            while (used > 0) submit(flushAll = true)
            return result.toString().also { require(it.length < 180000) }
        } finally {
            block.fill(0f)
        }
    }
}
