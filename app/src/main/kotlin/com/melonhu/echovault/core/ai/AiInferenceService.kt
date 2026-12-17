package com.melonhu.echovault.core.ai

import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.AudioTagging
import com.k2fsa.sherpa.onnx.AudioTaggingConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.melonhu.echovault.audio.OpusStream
import com.melonhu.echovault.core.sync.ColdRemote
import com.melonhu.echovault.core.sync.Destination
import com.melonhu.echovault.storage.StorageTierManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal fun shouldAbortOnPowerBroadcast(
    action: String?,
    requiresCharging: Boolean,
    requiresScreenOff: Boolean
): Boolean = when (action) {
    Intent.ACTION_POWER_DISCONNECTED -> requiresCharging
    Intent.ACTION_SCREEN_ON -> requiresScreenOff
    else -> false
}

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
    private val foreground = AtomicLong()
    private val running = AtomicBoolean()
    private val cancelGeneration = AtomicLong(0L)
    private val lastBatchCancelElapsedMs = AtomicLong(0L)
    private val cancelledIds = Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    @Volatile private var activeTaskRequiresCharging = false
    @Volatile private var activeTaskRequiresScreenOff = false

    private val powerChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (shouldAbortOnPowerBroadcast(intent.action, activeTaskRequiresCharging, activeTaskRequiresScreenOff)) {
                abortInference()
            }
        }
    }

    private fun recordCancelledId(id: Long) {
        if (id == 0L) return
        if (cancelledIds.size >= 256) cancelledIds.clear()
        cancelledIds.add(id)
    }

    private fun isCancelled(reqId: Long, submittedAtMs: Long, startCancelGen: Long): Boolean {
        if (reqId != 0L && reqId in cancelledIds) return true
        if (reqId == 0L && submittedAtMs > 0L && submittedAtMs <= lastBatchCancelElapsedMs.get()) return true
        return cancelGeneration.get() != startCancelGen
    }

    // The native decoder cannot interrupt an in-flight ONNX call. Only this dedicated
    // child process may terminate itself. The app retains all pending database rows.
    private fun abortInference() {
        lastBatchCancelElapsedMs.set(SystemClock.elapsedRealtime())
        cancelGeneration.incrementAndGet()
        LocalLlmEngine.cancel()
        if (running.get() && foreground.get() == 0L && Application.getProcessName() == "$packageName:ai") {
            Process.killProcess(Process.myPid())
        }
    }

    private fun requireSameUid() {
        check(Binder.getCallingUid() == Process.myUid()) { "Unauthorized IPC caller" }
    }

    private fun requireAiProcess() {
        check(Application.getProcessName() == "$packageName:ai") { "Invalid inference process" }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_POWER_DISCONNECTED).apply { addAction(Intent.ACTION_SCREEN_ON) }
        ContextCompat.registerReceiver(this, powerChanged, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun releaseIdleCachesLocked() {
        runCatching { live?.release() }
        live = null
        runCatching { cachedExtractor?.release() }
        cachedExtractor = null
        runCatching { cachedTagger?.release() }
        cachedTagger = null
        runCatching { cachedKws?.release() }
        cachedKws = null
        runCatching { embedder?.close() }
        embedder = null
        runCatching { LocalLlmEngine.release() }
    }

    private fun isSystemLowMemory(): Boolean = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(info)
        info.lowMemory
    }.getOrDefault(false)

    override fun onDestroy() {
        releaseIdleCachesLocked()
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
                            releaseIdleCachesLocked()
                        }
                    }
                }, "EchoVault-AiTrim").apply { isDaemon = true }.start()
            } else if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                isSystemLowMemory()
            ) {
                abortInference()
            }
        }
    }

    private var live: OfflineRecognizer? = null
    private var cachedExtractor: SpeakerEmbeddingExtractor? = null
    private var cachedTagger: AudioTagging? = null
    private var cachedKws: KeywordSpotter? = null
    private var embedder: TextEmbeddingEngine? = null

    private fun acquireEmbedder(): TextEmbeddingEngine =
        embedder ?: TextEmbeddingEngine(ModelManager(StorageTierManager.create(this))).also { embedder = it }

    private fun acquireRecognizer(manager: ModelManager): OfflineRecognizer =
        live ?: OfflineRecognizer(
            null,
            OfflineRecognizerConfig().apply {
                modelConfig.senseVoice.model = manager.verified(ModelManager.sense).path
                modelConfig.senseVoice.language = "auto"
                modelConfig.senseVoice.useInverseTextNormalization = true
                modelConfig.tokens = manager.verified(ModelManager.tokens).path
                modelConfig.numThreads = optimalOnnxThreads()
                modelConfig.modelType = "sense_voice"
                modelConfig.debug = false
            }
        ).also { live = it }

    private fun acquireExtractor(manager: ModelManager): SpeakerEmbeddingExtractor? =
        if (!manager.installed(ModelManager.camp)) null
        else cachedExtractor ?: SpeakerEmbeddingExtractor(
            null,
            SpeakerEmbeddingExtractorConfig(
                manager.verified(ModelManager.camp).path,
                optimalOnnxThreads(),
                false,
                "cpu"
            )
        ).also { cachedExtractor = it }

    private fun acquireTagger(manager: ModelManager): AudioTagging =
        cachedTagger ?: AudioTagging(
            null,
            AudioTaggingConfig().apply {
                model.ced = manager.verified(ModelManager.ced).path
                model.numThreads = optimalOnnxThreads()
                model.debug = false
                labels = manager.verified(ModelManager.labels).path
                topK = 10
            }
        ).also { cachedTagger = it }

    private fun acquireKws(manager: ModelManager, phrase: String): KeywordSpotter? {
        if (phrase.isBlank()) return null
        return cachedKws ?: runCatching {
            KeywordSpotter(
                null,
                KeywordSpotterConfig().apply {
                    modelConfig.transducer.encoder = manager.verified(ModelManager.encoder).path
                    modelConfig.transducer.decoder = manager.verified(ModelManager.decoder).path
                    modelConfig.transducer.joiner = manager.verified(ModelManager.joiner).path
                    modelConfig.tokens = manager.verified(ModelManager.kwsTokens).path
                    modelConfig.debug = false
                    modelConfig.numThreads = minOf(2, optimalOnnxThreads())
                    keywordsFile = manager.verified(ModelManager.keywords).path
                }
            )
        }.getOrNull()?.also { cachedKws = it }
    }

    private val binder = object : IAiInference.Stub() {
        @Synchronized
        override fun syncCold(sealedFile: ParcelFileDescriptor, options: Bundle): Boolean {
            requireSameUid()
            val submittedAtMs = options.getLong("submittedAtMs", 0L)
            val startGen = cancelGeneration.get()
            activeTaskRequiresCharging = true
            activeTaskRequiresScreenOff = true
            running.set(true)
            return try {
                ParcelFileDescriptor.AutoCloseInputStream(sealedFile).use { input ->
                    requireAiProcess()
                    check(!isCancelled(0L, submittedAtMs, startGen))
                    val destination = Destination(
                        options.getString("base")!!, options.getString("user")!!,
                        options.getString("password")!!, options.getString("region")!!
                    )
                    ColdRemote(destination) {
                        check(!isCancelled(0L, submittedAtMs, startGen) && AiBatchPolicy.eligibleStrict(this@AiInferenceService))
                    }.upload(
                        options.getString("key")!!, options.getLong("size"), options.getByteArray("digest")!!, input
                    )
                    true
                }
            } catch (_: Exception) {
                false
            } finally {
                running.set(false)
                activeTaskRequiresCharging = false
                activeTaskRequiresScreenOff = false
            }
        }

        @Synchronized
        override fun embed(texts: Array<String>): FloatArray = embedConfigured(texts, Bundle())

        @Synchronized
        override fun embedConfigured(texts: Array<String>, options: Bundle): FloatArray {
            requireSameUid()
            val isForeground = options.getBoolean("foreground", false)
            val isManual = options.getBoolean("manual", false)
            val reqId = if (isForeground || isManual) options.getLong("requestId", 0L) else 0L
            val submittedAtMs = options.getLong("submittedAtMs", 0L)
            val startGen = cancelGeneration.get()
            val settings = TranscriptionSettings.fromBundle(options) ?: TranscriptionPrefs.load(this@AiInferenceService)
            fun allowed(): Boolean = when {
                isCancelled(reqId, submittedAtMs, startGen) -> false
                isManual -> AiBatchPolicy.manualBackgroundEligible(this@AiInferenceService)
                isForeground -> AiBatchPolicy.foregroundAsrEligible(this@AiInferenceService, settings)
                else -> AiBatchPolicy.eligible(this@AiInferenceService, settings)
            }
            if (reqId != 0L) foreground.set(reqId)
            activeTaskRequiresCharging = !isManual && !isForeground
            activeTaskRequiresScreenOff = !isManual && !isForeground && settings.requireScreenOffWhenCharging
            running.set(true)
            return try {
                requireAiProcess()
                require(texts.size in 1..32 && texts.all { it.length <= 2048 })
                check(allowed())
                val engine = acquireEmbedder()
                val result = FloatArray(texts.size * 512)
                for ((i, text) in texts.withIndex()) {
                    check(allowed())
                    engine.encode(text).copyInto(result, i * 512)
                }
                result
            } catch (_: Exception) {
                runCatching { embedder?.close() }
                embedder = null
                FloatArray(0)
            } catch (_: LinkageError) {
                runCatching { embedder?.close() }
                embedder = null
                FloatArray(0)
            } finally {
                if (reqId != 0L) foreground.compareAndSet(reqId, 0L)
                running.set(false)
                activeTaskRequiresCharging = false
                activeTaskRequiresScreenOff = false
            }
        }

        @Synchronized
        override fun embedQuery(text: String): FloatArray {
            requireSameUid()
            return try {
                requireAiProcess()
                val trimmed = text.trim()
                require(trimmed.length in 1..256)
                check(AiBatchPolicy.interactiveForegroundEligible(this@AiInferenceService))
                acquireEmbedder().encode(trimmed)
            } catch (_: Exception) {
                runCatching { embedder?.close() }
                embedder = null
                FloatArray(0)
            } catch (_: LinkageError) {
                runCatching { embedder?.close() }
                embedder = null
                FloatArray(0)
            }
        }

        @Synchronized
        override fun generate(prompt: String): String = generateConfigured(prompt, Bundle())

        @Synchronized
        override fun generateConfigured(prompt: String, options: Bundle): String {
            requireSameUid()
            val isForeground = options.getBoolean("foreground", false)
            val isManual = options.getBoolean("manual", false)
            val reqId = if (isForeground || isManual) options.getLong("requestId", 0L) else 0L
            val submittedAtMs = options.getLong("submittedAtMs", 0L)
            val startGen = cancelGeneration.get()
            val settings = TranscriptionSettings.fromBundle(options) ?: TranscriptionPrefs.load(this@AiInferenceService)
            if (reqId != 0L) foreground.set(reqId)
            activeTaskRequiresCharging = !isManual && !isForeground
            activeTaskRequiresScreenOff = !isManual && !isForeground
            running.set(true)
            return try {
                requireAiProcess()
                check(!isCancelled(reqId, submittedAtMs, startGen))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                when {
                    isManual -> LocalLlmEngine.runManual(this@AiInferenceService, manager, prompt)
                    isForeground -> LocalLlmEngine.runForegroundAuto(this@AiInferenceService, manager, prompt, settings)
                    else -> LocalLlmEngine.run(this@AiInferenceService, manager, prompt)
                }
            } catch (e: Exception) {
                android.util.Log.w("EchoVaultAi", "generateConfigured failed: ${e.javaClass.simpleName}")
                ""
            } catch (e: LinkageError) {
                android.util.Log.w("EchoVaultAi", "generateConfigured linkage failed: ${e.javaClass.simpleName}")
                ""
            } finally {
                if (reqId != 0L) foreground.compareAndSet(reqId, 0L)
                running.set(false)
                activeTaskRequiresCharging = false
                activeTaskRequiresScreenOff = false
            }
        }

        @Synchronized
        override fun generateForeground(prompt: String, requestId: Long): String =
            generateForegroundStreaming(prompt, requestId, null)

        @Synchronized
        override fun generateForegroundStreaming(
            prompt: String,
            requestId: Long,
            callback: IAiStreamCallback?
        ): String {
            requireSameUid()
            if (requestId in cancelledIds) return ""
            foreground.set(requestId)
            activeTaskRequiresCharging = false
            activeTaskRequiresScreenOff = false
            return try {
                requireAiProcess()
                check(requestId !in cancelledIds && LlmPolicy.foregroundEligible(this@AiInferenceService))
                val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                if (callback == null) {
                    LocalLlmEngine.runForeground(this@AiInferenceService, manager, prompt)
                } else {
                    LocalLlmEngine.runForegroundStreaming(this@AiInferenceService, manager, prompt) { token ->
                        runCatching { callback.onToken(token) }
                    }
                }
            } catch (_: Exception) {
                ""
            } catch (_: LinkageError) {
                ""
            } finally {
                foreground.compareAndSet(requestId, 0L)
            }
        }

        override fun cancelForeground(requestId: Long) {
            if (Binder.getCallingUid() == Process.myUid() && requestId != 0L) {
                recordCancelledId(requestId)
                LocalLlmEngine.cancel()
                if (Application.getProcessName() == "$packageName:ai" && foreground.compareAndSet(requestId, 0)) {
                    Process.killProcess(Process.myPid())
                }
            }
        }

        @Synchronized
        override fun embedManual(texts: Array<String>, requestId: Long): FloatArray =
            embedConfigured(
                texts,
                Bundle().apply {
                    putBoolean("manual", true)
                    putLong("requestId", requestId)
                }
            )

        @Synchronized
        override fun generateManual(prompt: String, requestId: Long): String =
            generateConfigured(
                prompt,
                Bundle().apply {
                    putBoolean("manual", true)
                    putLong("requestId", requestId)
                }
            )

        @Synchronized
        override fun finishGenerate() {
            requireSameUid()
            LocalLlmEngine.release()
        }

        @Synchronized
        override fun prepareCaptions() {
            requireSameUid()
            runCatching {
                requireAiProcess()
                val context = this@AiInferenceService
                check(AiBatchPolicy.interactiveForegroundEligible(context))
                val manager = ModelManager(StorageTierManager.create(context))
                acquireRecognizer(manager)
            }
        }

        @Synchronized
        override fun finishCaptions() {
            requireSameUid()
            live?.release()
            live = null
        }

        @Synchronized
        override fun caption(samples: FloatArray): String {
            requireSameUid()
            return try {
                requireAiProcess()
                require(samples.size in 1600..160_000)
                val context = this@AiInferenceService
                check(AiBatchPolicy.interactiveForegroundEligible(context))
                val recognizer = acquireRecognizer(ModelManager(StorageTierManager.create(context)))
                val padded = SpeechChunker.padTail(samples)
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(padded, 16000)
                    recognizer.decode(stream)
                    SenseVoiceParser.parse(recognizer.getResult(stream).text).text.take(1024)
                } finally {
                    if (padded !== samples) padded.fill(0f)
                    stream.release()
                }
            } catch (_: Exception) {
                ""
            } catch (_: LinkageError) {
                ""
            } finally {
                samples.fill(0f)
            }
        }

        override fun cancelBatch() {
            if (Binder.getCallingUid() == Process.myUid()) abortInference()
        }

        @Synchronized
        override fun transcribe(audio: ParcelFileDescriptor, options: Bundle): String {
            try {
                requireSameUid()
            } catch (e: Throwable) {
                runCatching { audio.close() }
                throw e
            }
            val isForeground = options.getBoolean("foreground", false)
            val isManual = options.getBoolean("manual", false)
            val reqId = if (isForeground || isManual) options.getLong("requestId", 0L) else 0L
            val submittedAtMs = options.getLong("submittedAtMs", 0L)
            val startGen = cancelGeneration.get()
            val settings = TranscriptionSettings.fromBundle(options) ?: TranscriptionPrefs.load(this@AiInferenceService)
            if (reqId != 0L) foreground.set(reqId)
            activeTaskRequiresCharging = !isManual && !isForeground
            activeTaskRequiresScreenOff = !isManual && !isForeground && settings.requireScreenOffWhenCharging
            running.set(true)
            fun checkAllowed() {
                check(!isCancelled(reqId, submittedAtMs, startGen))
                when {
                    isManual -> check(AiBatchPolicy.manualBackgroundEligible(this@AiInferenceService))
                    isForeground -> check(AiBatchPolicy.foregroundAsrEligible(this@AiInferenceService, settings))
                    else -> check(AiBatchPolicy.eligible(this@AiInferenceService, settings))
                }
            }
            return try {
                ParcelFileDescriptor.AutoCloseInputStream(audio).use { input ->
                    requireAiProcess()
                    checkAllowed()
                    val manager = ModelManager(StorageTierManager.create(this@AiInferenceService))
                    if (options.getBoolean("audioPrivacy")) {
                        check(options.getBoolean("knownOnly"))
                        return SpeakerDiarization(manager, options, acquireExtractor(manager)).use { detector ->
                            detector.maskPlan(input) { checkAllowed() }
                        }
                    }
                    if (options.getBoolean("health")) {
                        val phrase = options.getString("phrase").orEmpty()
                        return AudioHealthTagger(
                            models = manager,
                            sharedTagger = acquireTagger(manager),
                            sharedKws = acquireKws(manager, phrase)
                        ) { checkAllowed() }.analyze(input, options.getBoolean("sleep"), phrase)
                    }
                    if (options.getBoolean("relabel")) {
                        return SpeakerDiarization(manager, options, acquireExtractor(manager)).use { detector ->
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
                            OpusStream.decode(
                                input,
                                shouldContinue = {
                                    checkAllowed()
                                    used < sample.size
                                }
                            ) { pcm, count ->
                                checkAllowed()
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
                            val vector = SpeakerDiarization(manager, options, acquireExtractor(manager)).use {
                                checkNotNull(it.extract(slice, minSamples = 16000))
                            }
                            return JSONArray(vector).toString()
                        } finally {
                            slice?.fill(0f)
                            sample.fill(0f)
                        }
                    }
                    checkAllowed()
                    val recognizer = acquireRecognizer(manager)
                    SpeakerDiarization(manager, options, acquireExtractor(manager)).use {
                        recognize(input, recognizer, it, ::checkAllowed)
                    }
                }
            } catch (_: EOFException) {
                "corrupt"
            } catch (e: LinkageError) {
                android.util.Log.w("EchoVaultAi", "transcribe linkage failed: ${e.javaClass.simpleName}")
                releaseIdleCachesLocked()
                ""
            } catch (e: Exception) {
                val origin = e.stackTrace.firstOrNull()?.let { "${it.className.substringAfterLast('.')}:${it.lineNumber}" } ?: "unknown"
                android.util.Log.w("EchoVaultAi", "transcribe failed: ${e.javaClass.simpleName} at $origin")
                ""
            } finally {
                if (reqId != 0L) foreground.compareAndSet(reqId, 0L)
                running.set(false)
                activeTaskRequiresCharging = false
                activeTaskRequiresScreenOff = false
            }
        }
    }

    override fun onBind(intent: Intent) = binder

    private fun recognize(
        input: InputStream,
        recognizer: OfflineRecognizer,
        speakers: SpeakerDiarization,
        checkAllowed: () -> Unit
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
                        val chunkStartMs = SenseVoiceParser.millis(start)
                        val chunkEnd = SenseVoiceParser.millis(start + count).coerceAtLeast(chunkStartMs + 1L)
                        val maxFirstOffset = (chunkEnd - chunkStartMs - 1L).coerceAtLeast(0L)
                        val first = (raw.timestamps.firstOrNull()?.times(1000)?.toLong() ?: 0L)
                            .coerceIn(0L, maxFirstOffset)
                        val begin = (chunkStartMs + first).coerceIn(chunkStartMs, chunkEnd - 1L)
                        val lastTokenEnd = raw.timestamps.lastOrNull()?.let { sec ->
                            (chunkStartMs + (sec * 1000f).toLong() + 300L).coerceIn(begin + 1L, chunkEnd)
                        }
                        val end = (lastTokenEnd ?: chunkEnd).coerceIn(begin + 1L, chunkEnd)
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
