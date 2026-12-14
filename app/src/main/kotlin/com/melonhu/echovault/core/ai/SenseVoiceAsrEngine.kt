package com.melonhu.echovault.core.ai

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.melonhu.echovault.core.ports.AsrEnginePort
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.storage.Utterance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

internal class CorruptAudioException : IOException()

internal class SenseVoiceAsrEngine(
    private val context: Context,
    private val storage: StorageTierManager
) : AsrEnginePort {
    override suspend fun transcribeSegment(opusFilePath: String): Result<Unit> =
        transcribeSegment(opusFilePath, foreground = false, requestId = 0L)

    suspend fun transcribeSegment(
        opusFilePath: String,
        foreground: Boolean,
        requestId: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        fun allowed() = if (foreground) AiBatchPolicy.foregroundAsrEligible(context) else AiBatchPolicy.eligible(context)
        try {
            storage.requireCeAvailable()
            check(allowed())
            val file = File(opusFilePath).canonicalFile
            val root = storage.ceAudioRoot().canonicalFile
            require(file.parentFile?.parentFile == root && file.isFile)
            val relative = file.relativeTo(root).invariantSeparatorsPath
            SqlcipherSegmentStore(context, storage).use { store ->
                val uuid = store.uuidForPath(relative) ?: throw IOException("Missing segment")
                val known = context.getSharedPreferences("speaker", 0).getBoolean("knownOnly", false)
                val options = store.speakers.options(known).apply {
                    if (foreground) {
                        putBoolean("foreground", true)
                        putLong("requestId", requestId)
                    }
                }
                val results = JSONArray(infer(file, options, foreground, requestId, ::allowed))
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

    suspend fun enroll(file: File): FloatArray {
        check(AiBatchPolicy.eligible(context))
        val root = storage.ceAudioRoot().canonicalFile
        require(file.canonicalFile.parentFile?.parentFile == root && file.name.endsWith(".opus.enc"))
        val values = JSONArray(infer(file, android.os.Bundle().apply { putBoolean("enroll", true) }))
        require(values.length() in 1..1024)
        return FloatArray(values.length()) { values.getDouble(it).toFloat() }
    }

    suspend fun health(file: File, sleep: Boolean, phrase: String): JSONArray {
        check(AiBatchPolicy.eligible(context))
        require(file.canonicalFile.parentFile?.parentFile == storage.ceAudioRoot().canonicalFile)
        val options = android.os.Bundle().apply {
            putBoolean("health", true)
            putBoolean("sleep", sleep)
            putString("phrase", phrase)
        }
        return JSONArray(infer(file, options))
    }

    suspend fun embed(texts: List<String>): FloatArray = withContext(Dispatchers.IO) {
        check(AiBatchPolicy.eligible(context))
        bound { remote ->
            val request = async(Dispatchers.IO) { remote.embed(texts.map { it.take(2048) }.toTypedArray()) }
            try {
                while (!request.isCompleted) {
                    delay(250)
                    check(AiBatchPolicy.eligible(context))
                }
                request.await().also { check(it.size == texts.size * 512 && AiBatchPolicy.eligible(context)) }
            } finally {
                if (!request.isCompleted) runCatching { remote.cancelBatch() }
            }
        }
    }

    internal suspend fun <T> bound(call: suspend (IAiInference) -> T): T {
        val connected = CompletableDeferred<IAiInference>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(IAiInference.Stub.asInterface(service))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                connected.completeExceptionally(IOException("Inference disconnected"))
            }
        }
        val intent = Intent(context, AiInferenceService::class.java)
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            return call(withTimeout(15000) { connected.await() })
        } finally {
            context.unbindService(connection)
        }
    }

    suspend fun embedQuery(text: String): FloatArray = withContext(Dispatchers.IO) {
        val trimmed = text.trim().take(256)
        require(trimmed.isNotEmpty())
        bound { remote ->
            remote.embedQuery(trimmed).also { check(it.size == 512) }
        }
    }

    suspend fun privateWindows(file: File, options: android.os.Bundle): String {
        options.putBoolean("audioPrivacy", true)
        return infer(file, options)
    }

    private suspend fun infer(
        file: File,
        options: android.os.Bundle,
        foreground: Boolean = false,
        requestId: Long = 0L,
        allowed: () -> Boolean = { AiBatchPolicy.eligible(context) }
    ): String = bound { remote ->
        coroutineScope {
            val (read, write) = ParcelFileDescriptor.createReliablePipe()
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
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                        if (foreground && requestId != 0L) runCatching { remote.cancelForeground(requestId) }
                        else runCatching { remote.cancelBatch() }
                    }
                }
            }
            if (result == "corrupt") {
                writer.cancel()
                val writerError = runCatching { writer.await() }.exceptionOrNull()
                if (writerError is AEADBadTagException) throw writerError
                throw CorruptAudioException()
            }
            if (result.isNullOrEmpty()) {
                writer.cancel()
                val writerError = runCatching { writer.await() }.exceptionOrNull()
                if (writerError is AEADBadTagException) throw writerError
                throw IOException("No inference response")
            }
            writer.await()
            result
        }
    }
}
