package com.melonhu.echovault.audio

import android.content.Context
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.StorageTierManager
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Preserves PCM frame alignment across arbitrary pipe read chunk boundaries.
 */
internal class PcmFrameAligner(private val frameAlignBytes: Int) {
    private val carry = ByteArray(frameAlignBytes.coerceAtLeast(1))
    private var carryLen = 0

    fun align(input: ByteArray, readBytes: Int, output: ByteArray): Int {
        if (readBytes <= 0 || frameAlignBytes <= 0) return 0
        val total = carryLen + readBytes
        require(output.size >= total) { "Output buffer too small: ${output.size} < $total" }
        if (carryLen > 0) System.arraycopy(carry, 0, output, 0, carryLen)
        System.arraycopy(input, 0, output, carryLen, readBytes)
        val aligned = total - (total % frameAlignBytes)
        carryLen = total - aligned
        if (carryLen > 0) System.arraycopy(output, aligned, carry, 0, carryLen)
        return aligned
    }

    fun clear() {
        carry.fill(0)
        carryLen = 0
    }
}

/**
 * Receives brokered VoIP PCM streams inside :guardian, preempts ambient mic capture
 * via VOIP_BYPASS (priority #2), and routes frames into NativeCaptureSink ("voip").
 */
internal object VoipCaptureReceiver {
    private const val TAG = "VoipCaptureReceiver"
    private const val CHUNK_BYTES = 16000 // 500 ms @ 16kHz mono PCM16
    private const val POLL_TIMEOUT_MS = 50

    private val lock = Any()
    private var activeSession: Session? = null

    val isVoipActive: Boolean
        get() = synchronized(lock) { activeSession != null }

    private class PipeSession(
        val stopFlag: AtomicBoolean = AtomicBoolean(),
        @Volatile var worker: Thread? = null
    )

    private class Session(
        val pkg: String,
        val token: IBinder,
        val stopFlag: AtomicBoolean = AtomicBoolean(),
        var pipe: PipeSession? = null,
        var deathRecipient: IBinder.DeathRecipient? = null
    )

    private fun attachDeathRecipient(token: IBinder, death: IBinder.DeathRecipient): Boolean =
        try {
            token.linkToDeath(death, 0)
            true
        } catch (_: Exception) {
            false
        }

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
                if (!attachDeathRecipient(sessionToken, death)) {
                    Log.w(TAG, "Rejected VoIP session with dead token ($pkg)")
                    return
                }
                created.deathRecipient = death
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
        val pipe = runCatching { ParcelFileDescriptor.createReliablePipe() }.getOrElse { e ->
            EchoRuntimeCoordinator.recordEvent("VoIP", "VoIP pipe create failed (${e.javaClass.simpleName})")
            return null
        }
        val readEnd = pipe[0]
        val writeEnd = pipe[1]

        val replacedWorker: Thread?
        val rejectedInitial: Boolean
        synchronized(lock) {
            val current = activeSession
            if (current != null && current.token !== sessionToken) {
                stopLocked(current)
            }
            var session = activeSession
            if (session == null) {
                val created = Session(pkg, sessionToken)
                val death = IBinder.DeathRecipient { stopSession(pkg, sessionToken) }
                if (!attachDeathRecipient(sessionToken, death)) {
                    Log.w(TAG, "Rejected VoIP pipe acquisition with dead token ($pkg)")
                    EchoRuntimeCoordinator.recordEvent("VoIP", "Rejected VoIP pipe for dead session ($pkg)")
                    replacedWorker = null
                    rejectedInitial = true
                } else {
                    created.deathRecipient = death
                    activeSession = created
                    EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(voipCallActive = true) }
                    replacedWorker = null
                    rejectedInitial = false
                }
            } else {
                replacedWorker = session.pipe?.let { oldPipe ->
                    oldPipe.stopFlag.set(true)
                    oldPipe.worker
                }
                session.pipe = null
                rejectedInitial = false
            }
        }
        if (rejectedInitial) {
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            return null
        }
        // Wait for the previous pipe worker to exit and close .capture-voip BEFORE spawning the replacement worker.
        replacedWorker?.let { oldWorker ->
            runCatching { oldWorker.join(500) }
            if (oldWorker.isAlive) {
                EchoRuntimeCoordinator.recordEvent("VoIP", "Previous VoIP pipe worker slow to exit ($pkg)")
            }
        }
        val started = synchronized(lock) {
            val session = activeSession
            if (session == null || session.pkg != pkg || session.token !== sessionToken || session.stopFlag.get()) {
                false
            } else {
                session.pipe?.let { stale ->
                    stale.stopFlag.set(true)
                }
                val nextPipe = PipeSession()
                session.pipe = nextPipe
                val worker = Thread({
                    drainVoipPipe(app, session, nextPipe, readEnd, safeRate, safeChannels)
                }, "EchoVault-VoipWorker").apply { isDaemon = true }
                nextPipe.worker = worker
                worker.start()
                true
            }
        }
        if (!started) {
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            return null
        }
        return writeEnd
    }

    fun stopSession(pkg: String, sessionToken: IBinder) {
        val worker = synchronized(lock) {
            val current = activeSession ?: return
            if (current.pkg != pkg || current.token !== sessionToken) return
            stopLocked(current)
        }
        worker?.join(1500)
    }

    fun stopForDuress() {
        val worker = synchronized(lock) {
            val current = activeSession ?: return
            stopLocked(current)
        }
        worker?.join(1500)
    }

    fun stopPackagesNotIn(allowed: Set<String>) {
        val worker = synchronized(lock) {
            val current = activeSession ?: return
            if (current.pkg in allowed) return
            stopLocked(current)
        }
        worker?.join(1500)
    }

    private fun stopLocked(session: Session): Thread? {
        session.stopFlag.set(true)
        val pipeWorker = session.pipe?.let {
            it.stopFlag.set(true)
            it.worker
        }
        session.pipe = null
        session.deathRecipient?.let { runCatching { session.token.unlinkToDeath(it, 0) } }
        if (activeSession === session) {
            activeSession = null
            EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(voipCallActive = false) }
            EchoRuntimeCoordinator.recordEvent("VoIP", "VoIP bypass released (${session.pkg})")
        }
        return pipeWorker
    }

    private fun drainVoipPipe(
        context: Context,
        session: Session,
        pipeSession: PipeSession,
        readEnd: ParcelFileDescriptor,
        sampleRateHz: Int,
        channels: Int
    ) {
        val storage = StorageTierManager.create(context)
        val frameAlign = 2 * channels
        val aligner = PcmFrameAligner(frameAlign)
        val direct = ByteBuffer.allocateDirect(CHUNK_BYTES + frameAlign).order(ByteOrder.LITTLE_ENDIAN)
        val staging = ByteArray(CHUNK_BYTES)
        val alignedBuf = ByteArray(CHUNK_BYTES + frameAlign)
        try {
            if (!NativeAudioEngine.ensureLoaded()) {
                EchoRuntimeCoordinator.recordEvent("VoIP", "VoIP native engine unavailable (${session.pkg})")
                return
            }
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
                ) ?: run {
                    EchoRuntimeCoordinator.recordEvent("VoIP", "VoIP native capture sink open failed (${session.pkg})")
                    return
                }
                sink.use { nativeSink ->
                    ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                        val pollfd = StructPollfd().apply {
                            fd = readEnd.fileDescriptor
                            events = (OsConstants.POLLIN or OsConstants.POLLERR or OsConstants.POLLHUP).toShort()
                        }
                        val pollSet = arrayOf(pollfd)
                        while (!session.stopFlag.get() && !pipeSession.stopFlag.get()) {
                            if (nativeSink.handlePendingShred()) {
                                aligner.clear()
                                staging.fill(0)
                                alignedBuf.fill(0)
                            }
                            pollfd.revents = 0
                            val ready = try {
                                Os.poll(pollSet, POLL_TIMEOUT_MS)
                            } catch (e: ErrnoException) {
                                if (e.errno == OsConstants.EINTR) continue
                                break
                            }
                            if (ready == 0) continue
                            if ((pollfd.revents.toInt() and (OsConstants.POLLIN or OsConstants.POLLHUP or OsConstants.POLLERR)) == 0) {
                                continue
                            }
                            val n = try {
                                input.read(staging)
                            } catch (_: IOException) {
                                break
                            }
                            if (n <= 0) break
                            val aligned = aligner.align(staging, n, alignedBuf)
                            if (aligned <= 0) continue
                            direct.clear()
                            direct.put(alignedBuf, 0, aligned)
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
            aligner.clear()
            staging.fill(0)
            alignedBuf.fill(0)
            runCatching { readEnd.close() }
            synchronized(lock) {
                val replaced = pipeSession.stopFlag.get() && session.pipe !== pipeSession
                if (!replaced && session.pipe === pipeSession) {
                    session.pipe = null
                }
                if (!replaced && activeSession === session) {
                    stopLocked(session)
                }
            }
        }
    }
}
