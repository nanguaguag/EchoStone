package com.melonhu.echovault.core.ai

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.melonhu.echovault.core.ports.AsrEnginePort
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.storage.Utterance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import javax.crypto.AEADBadTagException

internal class CorruptAudioException : IOException()

internal class SenseVoiceAsrEngine(
    private val context: Context,
    private val storage: StorageTierManager
) : AsrEnginePort {
    @Volatile
    private var activeSession: IAiInference? = null

    suspend fun <T> withBatchSession(block: suspend () -> T): T = bound { remote ->
        val prev = activeSession
        activeSession = remote
        try {
            block()
        } finally {
            activeSession = prev
        }
    }

    private fun enrichOptions(
        options: Bundle,
        foreground: Boolean,
        manual: Boolean,
        requestId: Long,
        settings: TranscriptionSettings = TranscriptionPrefs.load(context)
    ): Bundle = options.apply {
        settings.putInto(this)
        putLong("submittedAtMs", SystemClock.elapsedRealtime())
        if (manual) {
            putBoolean("manual", true)
            putBoolean("foreground", false)
            putLong("requestId", requestId)
        } else if (foreground) {
            putBoolean("foreground", true)
            putBoolean("manual", false)
            putLong("requestId", requestId)
        } else {
            putBoolean("foreground", false)
            putBoolean("manual", false)
        }
    }

    override suspend fun transcribeSegment(opusFilePath: String): Result<Unit> =
        transcribeSegment(opusFilePath, foreground = false, requestId = 0L)

    suspend fun transcribeSegment(
        opusFilePath: String,
        foreground: Boolean,
        requestId: Long,
        manual: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val settings = TranscriptionPrefs.load(context)
        fun allowed() = when {
            manual -> AiBatchPolicy.manualBackgroundEligible(context)
            foreground -> AiBatchPolicy.foregroundAsrEligible(context, settings)
            else -> AiBatchPolicy.eligible(context, settings)
        }
        try {
            storage.requireCeAvailable()
            check(allowed())
            val file = File(opusFilePath).canonicalFile
            val root = storage.ceAudioRoot().canonicalFile
            require(file.parentFile?.parentFile == root && file.isFile)
            val relative = file.relativeTo(root).invariantSeparatorsPath
            SqlcipherSegmentStore(context, storage).use { store ->
                val uuid = store.uuidForPath(relative) ?: throw IOException("Missing segment")
                val speakerPrefs = context.getSharedPreferences("speaker", 0)
                val knownRequested = speakerPrefs.getBoolean("knownOnly", false)
                val profiles = store.speakers.list()
                val effectiveKnown = knownRequested && profiles.isNotEmpty()
                if (knownRequested && profiles.isEmpty()) {
                    speakerPrefs.edit().putBoolean("knownOnly", false).apply()
                }
                val options = enrichOptions(
                    store.speakers.options(effectiveKnown, profiles),
                    foreground = foreground,
                    manual = manual,
                    requestId = requestId,
                    settings = settings
                )
                val results = JSONArray(infer(file, options, foreground || manual, requestId, ::allowed))
                val rows = List(results.length()) { i ->
                    val row = results.getJSONObject(i)
                    Utterance(uuid, i, row.getLong("start"), row.getLong("end"), row.getString("text"),
                        speaker = row.getString("speaker"), emotion = row.getString("emotion"), events = row.getString("events"))
                }
                currentCoroutineContext().ensureActive()
                check(allowed())
                store.transcripts.insertUtterances(uuid, rows)
            }
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: AEADBadTagException) {
            Result.failure(CorruptAudioException())
        } catch (invalid: CorruptAudioException) {
            Result.failure(invalid)
        } catch (_: Exception) {
            Result.failure(IOException("ASR unavailable"))
        }
    }

    suspend fun enroll(
        file: File,
        startMs: Long = 0L,
        endMs: Long = 0L,
        foreground: Boolean = false,
        requestId: Long = 0L,
        manual: Boolean = false
    ): FloatArray {
        val settings = TranscriptionPrefs.load(context)
        fun allowed() = when {
            manual -> AiBatchPolicy.manualBackgroundEligible(context)
            foreground -> AiBatchPolicy.foregroundAsrEligible(context, settings)
            else -> AiBatchPolicy.eligible(context, settings)
        }
        check(allowed())
        val root = storage.ceAudioRoot().canonicalFile
        require(file.canonicalFile.parentFile?.parentFile == root && file.name.endsWith(".opus.enc"))
        val options = enrichOptions(
            Bundle().apply {
                putBoolean("enroll", true)
                if (endMs > startMs) {
                    putLong("startMs", startMs.coerceAtLeast(0L))
                    putLong("endMs", endMs)
                }
            },
            foreground = foreground,
            manual = manual,
            requestId = requestId,
            settings = settings
        )
        val values = JSONArray(infer(file, options, foreground || manual, requestId, ::allowed))
        require(values.length() in 1..1024)
        return FloatArray(values.length()) { values.getDouble(it).toFloat() }
    }

    suspend fun relabelSegment(
        uuid: String,
        foreground: Boolean = true,
        requestId: Long = 0L
    ): Result<List<Utterance>> = withContext(Dispatchers.IO) {
        val settings = TranscriptionPrefs.load(context)
        fun allowed() = if (foreground) {
            AiBatchPolicy.foregroundAsrEligible(context, settings)
        } else {
            AiBatchPolicy.eligible(context, settings)
        }
        try {
            storage.requireCeAvailable()
            check(allowed())
            SqlcipherSegmentStore(context, storage).use { store ->
                val row = store.byUuid(uuid) ?: throw IOException("Missing segment")
                val file = File(storage.ceAudioRoot(), row.relativePath).canonicalFile
                val root = storage.ceAudioRoot().canonicalFile
                require(file.parentFile?.parentFile == root && file.isFile)
                val turns = store.transcripts.utterancesForSegment(uuid)
                if (turns.isEmpty()) return@withContext Result.success(emptyList())
                val ranges = JSONArray().apply {
                    turns.forEach { t ->
                        put(org.json.JSONObject().put("index", t.index).put("start", t.startMs).put("end", t.endMs))
                    }
                }
                val profiles = store.speakers.list()
                val options = enrichOptions(
                    store.speakers.options(knownOnly = false, profiles = profiles).apply {
                        putBoolean("relabel", true)
                        putString("ranges", ranges.toString())
                    },
                    foreground = foreground,
                    manual = false,
                    requestId = requestId,
                    settings = settings
                )
                val raw = infer(file, options, foreground, requestId, ::allowed)
                val parsed = JSONArray(raw)
                val updates = buildMap {
                    for (i in 0 until parsed.length()) {
                        val obj = parsed.getJSONObject(i)
                        put(obj.getInt("index"), obj.getString("speaker"))
                    }
                }
                currentCoroutineContext().ensureActive()
                check(allowed())
                store.transcripts.updateSpeakers(uuid, updates)
                Result.success(store.transcripts.utterancesForSegment(uuid))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Result.failure(IOException("Relabel unavailable"))
        }
    }

    suspend fun health(
        file: File,
        sleep: Boolean,
        phrase: String,
        foreground: Boolean = false,
        manual: Boolean = false,
        requestId: Long = 0L
    ): JSONArray {
        val settings = TranscriptionPrefs.load(context)
        fun allowed() = when {
            manual -> AiBatchPolicy.manualBackgroundEligible(context)
            foreground -> AiBatchPolicy.foregroundAsrEligible(context, settings)
            else -> AiBatchPolicy.eligible(context, settings)
        }
        check(allowed())
        require(file.canonicalFile.parentFile?.parentFile == storage.ceAudioRoot().canonicalFile)
        val options = enrichOptions(
            Bundle().apply {
                putBoolean("health", true)
                putBoolean("sleep", sleep)
                putString("phrase", phrase)
            },
            foreground = foreground,
            manual = manual,
            requestId = requestId,
            settings = settings
        )
        return JSONArray(infer(file, options, foreground || manual, requestId, ::allowed))
    }

    suspend fun embed(
        texts: List<String>,
        foreground: Boolean = false,
        manual: Boolean = false,
        requestId: Long = 0L
    ): FloatArray = withContext(Dispatchers.IO) {
        val settings = TranscriptionPrefs.load(context)
        fun allowed() = when {
            manual -> AiBatchPolicy.manualBackgroundEligible(context)
            foreground -> AiBatchPolicy.foregroundAsrEligible(context, settings)
            else -> AiBatchPolicy.eligible(context, settings)
        }
        check(allowed())
        val options = enrichOptions(Bundle(), foreground = foreground, manual = manual, requestId = requestId, settings = settings)
        bound { remote ->
            coroutineScope {
                val payload = texts.map { it.take(2048) }.toTypedArray()
                val request = async(Dispatchers.IO) {
                    remote.embedConfigured(payload, options)
                }
                try {
                    while (!request.isCompleted) {
                        delay(250)
                        check(allowed())
                    }
                    request.await().also { check(it.size == texts.size * 512 && allowed()) }
                } finally {
                    if (!request.isCompleted) {
                        withContext(NonCancellable + Dispatchers.IO) {
                            if ((foreground || manual) && requestId != 0L) runCatching { remote.cancelForeground(requestId) }
                            else runCatching { remote.cancelBatch() }
                        }
                    }
                }
            }
        }
    }

    suspend fun generateManual(prompt: String, requestId: Long): String = withContext(Dispatchers.IO) {
        check(LlmPolicy.manualEligible(context))
        val options = enrichOptions(Bundle(), foreground = false, manual = true, requestId = requestId)
        bound { remote ->
            coroutineScope {
                val request = async(Dispatchers.IO) { remote.generateConfigured(prompt, options) }
                try {
                    while (!request.isCompleted) {
                        delay(300)
                        check(LlmPolicy.manualEligible(context))
                    }
                    request.await().also { check(it.isNotBlank()) }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (!request.isCompleted && requestId != 0L) runCatching { remote.cancelForeground(requestId) }
                        runCatching { remote.finishGenerate() }
                    }
                }
            }
        }
    }

    internal suspend fun <T> bound(call: suspend (IAiInference) -> T): T {
        val sessionRemote = activeSession
        if (sessionRemote != null) {
            if (sessionRemote.asBinder().isBinderAlive) return call(sessionRemote)
            activeSession = null
        }
        val connected = CompletableDeferred<IAiInference>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(IAiInference.Stub.asInterface(service))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                if (activeSession?.asBinder() === serviceOrNull(connected)) activeSession = null
                connected.completeExceptionally(IOException("Inference disconnected"))
            }
            override fun onBindingDied(name: ComponentName) {
                connected.completeExceptionally(IOException("Inference binding died"))
            }
            override fun onNullBinding(name: ComponentName) {
                connected.completeExceptionally(IOException("Inference null binding"))
            }
            private fun serviceOrNull(d: CompletableDeferred<IAiInference>) =
                if (d.isCompleted && !d.isCancelled) runCatching { d.getCompleted().asBinder() }.getOrNull() else null
        }
        val intent = Intent(context, AiInferenceService::class.java)
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            val remote = withTimeout(15000) { connected.await() }
            return call(remote)
        } finally {
            runCatching { context.unbindService(connection) }
        }
    }

    suspend fun embedQuery(text: String): FloatArray = withContext(Dispatchers.IO) {
        val trimmed = text.trim().take(256)
        require(trimmed.isNotEmpty())
        bound { remote ->
            remote.embedQuery(trimmed).also { check(it.size == 512) }
        }
    }

    suspend fun privateWindows(file: File, options: Bundle): String {
        options.putBoolean("audioPrivacy", true)
        enrichOptions(options, foreground = false, manual = false, requestId = 0L)
        return infer(file, options)
    }

    private suspend fun infer(
        file: File,
        options: Bundle,
        foreground: Boolean = false,
        requestId: Long = 0L,
        allowed: () -> Boolean = { AiBatchPolicy.eligible(context) }
    ): String = bound { remote ->
        coroutineScope {
            val (read, write) = ParcelFileDescriptor.createReliablePipe()
            try {
                val writer = async(Dispatchers.IO) {
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { output ->
                        if (file.name.endsWith(".opus.enc")) {
                            RandomAccessFile(file, "r").use { fd ->
                                storage.keys().audio.open(fd).use { it.copyTo(output) }
                            }
                        } else {
                            require(file.name.endsWith(".opus"))
                            file.inputStream().use { it.copyTo(output) }
                        }
                    }
                }
                val request = async(Dispatchers.IO) { read.use { remote.transcribe(it, options) } }
                val result = try {
                    while (!request.isCompleted) {
                        delay(250)
                        check(allowed())
                    }
                    request.await()
                } finally {
                    if (!request.isCompleted) {
                        withContext(NonCancellable + Dispatchers.IO) {
                            if (foreground && requestId != 0L) runCatching { remote.cancelForeground(requestId) }
                            else runCatching { remote.cancelBatch() }
                        }
                    }
                }
                if (result == "corrupt") {
                    writer.cancel()
                    val writerError = runCatching { writer.await() }.exceptionOrNull()
                    currentCoroutineContext().ensureActive()
                    if (writerError is AEADBadTagException) throw writerError
                    throw CorruptAudioException()
                }
                if (result.isNullOrEmpty()) {
                    writer.cancel()
                    val writerError = runCatching { writer.await() }.exceptionOrNull()
                    currentCoroutineContext().ensureActive()
                    if (writerError is AEADBadTagException) throw writerError
                    throw IOException("No inference response")
                }
                writer.await()
                result
            } finally {
                runCatching { read.close() }
                runCatching { write.close() }
            }
        }
    }
}
