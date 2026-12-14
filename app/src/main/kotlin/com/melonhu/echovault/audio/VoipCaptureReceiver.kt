package com.melonhu.echovault.audio

import android.content.Context
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.StorageTierManager
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Receives brokered VoIP PCM streams inside :guardian, preempts ambient mic capture
 * via VOIP_BYPASS (priority #2), and routes frames into NativeCaptureSink ("voip").
 */
internal object VoipCaptureReceiver {
    private const val TAG = "VoipCaptureReceiver"
    private const val CHUNK_BYTES = 16000 // 500 ms @ 16kHz mono PCM16

    private val lock = Any()
    private var activeSession: Session? = null

    val isVoipActive: Boolean
        get() = synchronized(lock) { activeSession != null }

    private class Session(
        val pkg: String,
        val token: IBinder,
        val stopFlag: AtomicBoolean = AtomicBoolean(),
        var readPipe: ParcelFileDescriptor? = null,
        var worker: Thread? = null,
        var deathRecipient: IBinder.DeathRecipient? = null
    )

    fun onCallStateChanged(
        context: Context,
        pkg: String,
        active: Boolean,
        sampleRateHz: Int,
        channels: Int,
        sessionToken: IBinder
    ) {
        if (!active) {
            stopSession(pkg, sessionToken)
            return
        }
        synchronized(lock) {
            val current = activeSession
            if (current != null && current.token !== sessionToken) {
                stopLocked(current)
            }
            if (activeSession == null) {
                val created = Session(pkg, sessionToken)
                val death = IBinder.DeathRecipient { stopSession(pkg, sessionToken) }
                created.deathRecipient = death
                runCatching { sessionToken.linkToDeath(death, 0) }
                activeSession = created
                EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(voipCallActive = true) }
                EchoRuntimeCoordinator.recordEvent("VoIP", "VoIP bypass active ($pkg ${sampleRateHz}Hz/${channels}ch)")
            }
        }
    }

    fun acquireAudioPipe(
        context: Context,
        pkg: String,
        sampleRateHz: Int,
        channels: Int,
        sessionToken: IBinder
    ): ParcelFileDescriptor? {
        val safeRate = if (sampleRateHz in setOf(8000, 16000, 24000, 48000)) sampleRateHz else 16000
        val safeChannels = channels.coerceIn(1, 2)
        val app = context.applicationContext
        val pipe = runCatching { ParcelFileDescriptor.createReliablePipe() }.getOrNull() ?: return null
        val readEnd = pipe[0]
        val writeEnd = pipe[1]

        synchronized(lock) {
            val current = activeSession
            if (current != null && current.token !== sessionToken) {
                stopLocked(current)
            }
            val session = activeSession ?: Session(pkg, sessionToken).also { created ->
                val death = IBinder.DeathRecipient { stopSession(pkg, sessionToken) }
                created.deathRecipient = death
                runCatching { sessionToken.linkToDeath(death, 0) }
                activeSession = created
                EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(voipCallActive = true) }
            }
            runCatching { session.readPipe?.close() }
            session.readPipe = readEnd
            val worker = Thread({
                drainVoipPipe(app, session, readEnd, safeRate, safeChannels)
            }, "EchoVault-VoipWorker").apply { isDaemon = true }
            session.worker = worker
            worker.start()
        }
        return writeEnd
    }

    fun stopSession(pkg: String, sessionToken: IBinder) {
        val toStop = synchronized(lock) {
            val current = activeSession ?: return
            if (current.pkg != pkg || current.token !== sessionToken) return
            stopLocked(current)
        }
        toStop.worker?.join(1500)
    }

    fun stopForDuress() {
        val toStop = synchronized(lock) {
            val current = activeSession ?: return
            stopLocked(current)
        }
        toStop.worker?.join(1500)
    }

    fun stopPackagesNotIn(allowed: Set<String>) {
        val toStop = synchronized(lock) {
            val current = activeSession ?: return
            if (current.pkg in allowed) return
            stopLocked(current)
        }
        toStop.worker?.join(1500)
    }

    private fun stopLocked(session: Session): Session {
        session.stopFlag.set(true)
        session.deathRecipient?.let { runCatching { session.token.unlinkToDeath(it, 0) } }
        runCatching { session.readPipe?.close() }
        if (activeSession === session) {
            activeSession = null
            EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(voipCallActive = false) }
            EchoRuntimeCoordinator.recordEvent("VoIP", "VoIP bypass released (${session.pkg})")
        }
        return session
    }

    private fun drainVoipPipe(
        context: Context,
        session: Session,
        readEnd: ParcelFileDescriptor,
        sampleRateHz: Int,
        channels: Int
    ) {
        val storage = StorageTierManager.create(context)
        val frameAlign = 2 * channels
        val direct = ByteBuffer.allocateDirect(CHUNK_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val staging = ByteArray(CHUNK_BYTES)
        try {
            if (!NativeAudioEngine.ensureLoaded()) return
            NativeAudioEngine.nativePinToLittleCores()
            SegmentIndex.open(context, storage).use { index ->
                val paths = storage.ensureActiveTierDirectories()
                val publisher = SegmentPublisher(storage, paths, index, "voip")
                val anchors = ContextAnchorProvider(context) { session.pkg }
                val sink = NativeCaptureSink.open(
                    sampleRateHz = sampleRateHz,
                    channels = channels,
                    sourceTag = "voip",
                    publisher = publisher,
                    contextAnchors = anchors
                ) ?: return
                sink.use { nativeSink ->
                    ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                        while (!session.stopFlag.get()) {
                            val n = try {
                                input.read(staging)
                            } catch (_: IOException) {
                                break
                            }
                            if (n <= 0) break
                            val aligned = n - (n % frameAlign)
                            if (aligned <= 0) continue
                            direct.clear()
                            direct.put(staging, 0, aligned)
                            direct.flip()
                            if (!nativeSink.process(direct, aligned, System.currentTimeMillis())) break
                        }
                    }
                    nativeSink.flush()
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "VoIP capture stream ended with error: ${error.javaClass.simpleName}")
        } finally {
            staging.fill(0)
            synchronized(lock) {
                if (activeSession === session) stopLocked(session)
            }
        }
    }
}
