package com.echovault.xposed

import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import com.echovault.ipc.IVoipStreamSink
import com.melonhu.echovault.xposed.BuildConfig
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * Bounded, non-blocking PCM ring buffer for real-time audio hook callbacks.
 * Drops oldest frames under backpressure and never blocks the calling audio thread.
 */
internal class NonBlockingPcmRing(private val slotCount: Int = 64, private val maxSlotBytes: Int = 4096) {
    private val slots = Array(slotCount) { ByteArray(maxSlotBytes) }
    private val lengths = IntArray(slotCount)
    private var head = 0
    private var tail = 0
    private var size = 0

    @Synchronized
    fun offer(data: ByteArray, offset: Int, length: Int): Boolean {
        if (length <= 0) return false
        var pos = offset
        var remaining = length
        while (remaining > 0) {
            val chunk = if (remaining > maxSlotBytes) maxSlotBytes else remaining
            if (size == slotCount) {
                head = (head + 1) % slotCount
                size--
            }
            System.arraycopy(data, pos, slots[tail], 0, chunk)
            lengths[tail] = chunk
            tail = (tail + 1) % slotCount
            size++
            pos += chunk
            remaining -= chunk
        }
        return true
    }

    @Synchronized
    fun poll(dest: ByteArray): Int {
        if (size == 0) return 0
        val len = lengths[head]
        System.arraycopy(slots[head], 0, dest, 0, len)
        head = (head + 1) % slotCount
        size--
        return len
    }

    @Synchronized
    fun clear() {
        head = 0
        tail = 0
        size = 0
    }
}

/**
 * Defensive Xposed hook for whitelisted VoIP apps.
 * Red lines:
 * - Zero UI/DB/Coroutines/AI dependencies (kotlin-stdlib + annotations only).
 * - Never block AudioTrack/AudioRecord callbacks; stream asynchronously over Binder + PFD pipe.
 * - Guard every reflection/method hook against LinkageError / NoSuchMethodError / RuntimeException.
 */
internal object VoipAudioHook {
    private const val AUTHORITY = BuildConfig.BRIDGE_AUTHORITY
    private const val METHOD_ACQUIRE_VOIP_SINK = "acquire_voip_sink"
    private const val EXTRA_BINDER = "binder"
    private const val POLICY_ALLOW_BY_SYSTEM = 2
    private const val POLICY_ALLOW_BY_NONE = 3

    private val initialized = AtomicBoolean()
    private val workerStarted = AtomicBoolean()
    private val active = AtomicBoolean()
    private val sessionToken = Binder()
    private val ring = NonBlockingPcmRing()

    @Volatile private var appContext: Context? = null
    @Volatile private var targetPackage: String = ""
    @Volatile private var cachedEnabled: Boolean = false
    @Volatile private var lastRefreshMs: Long = 0L
    @Volatile private var currentSampleRate: Int = 16000
    @Volatile private var currentChannels: Int = 1
    @Volatile private var workerThread: Thread? = null

    fun rewriteCapturePolicy(requestedPolicy: Int, optInEnabled: Boolean): Int {
        if (!optInEnabled) return requestedPolicy
        return if (requestedPolicy == POLICY_ALLOW_BY_NONE) POLICY_ALLOW_BY_SYSTEM else requestedPolicy
    }

    fun init(lpparam: LoadPackageParam) {
        if (!initialized.compareAndSet(false, true)) return
        targetPackage = lpparam.packageName
        startWorker()
        try {
            XposedBridge.hookAllMethods(Application::class.java, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    val app = param.thisObject as? Context ?: return@guardCallback
                    appContext = app.applicationContext ?: app
                    wakeWorker()
                }
            })

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                XposedHelpers.findAndHookMethod(
                    AudioAttributes.Builder::class.java,
                    "setAllowedCapturePolicy",
                    Int::class.javaPrimitiveType,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                            val policy = param.args.firstOrNull() as? Int ?: return@guardCallback
                            val updated = rewriteCapturePolicy(policy, cachedEnabled)
                            if (updated != policy) param.args[0] = updated
                        }
                    }
                )
            }

            hookAudioTrack()
            hookAudioRecord()
        } catch (_: LinkageError) {
            HookEntry.log("VoipAudioHook linkage unavailable for ${lpparam.packageName}")
        } catch (_: NoSuchMethodError) {
            HookEntry.log("VoipAudioHook method signature unavailable for ${lpparam.packageName}")
        } catch (_: RuntimeException) {
            HookEntry.log("VoipAudioHook init skipped for ${lpparam.packageName}")
        }
    }

    private fun hookAudioTrack() {
        XposedBridge.hookAllMethods(AudioTrack::class.java, "play", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                val track = param.thisObject as? AudioTrack ?: return@guardCallback
                if (!isVoiceTrack(track)) return@guardCallback
                currentSampleRate = track.sampleRate.takeIf { it > 0 } ?: 16000
                currentChannels = track.channelCount.coerceIn(1, 2)
                if (active.compareAndSet(false, true)) wakeWorker()
            }
        })
        for (method in listOf("stop", "release")) {
            XposedBridge.hookAllMethods(AudioTrack::class.java, method, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    val track = param.thisObject as? AudioTrack ?: return@guardCallback
                    if (!isVoiceTrack(track)) return@guardCallback
                    if (active.compareAndSet(true, false)) wakeWorker()
                }
            })
        }
        XposedBridge.hookAllMethods(AudioTrack::class.java, "write", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                if (!cachedEnabled) return@guardCallback
                val track = param.thisObject as? AudioTrack ?: return@guardCallback
                if (!isVoiceTrack(track)) return@guardCallback
                if (track.audioFormat != AudioFormat.ENCODING_PCM_16BIT) return@guardCallback
                val written = (param.result as? Int) ?: return@guardCallback
                if (written <= 0) return@guardCallback
                currentSampleRate = track.sampleRate.takeIf { it > 0 } ?: 16000
                currentChannels = track.channelCount.coerceIn(1, 2)
                active.set(true)
                enqueueArgs(param.args, written)
            }
        })
    }

    private fun hookAudioRecord() {
        XposedBridge.hookAllMethods(AudioRecord::class.java, "startRecording", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                val record = param.thisObject as? AudioRecord ?: return@guardCallback
                if (record.audioSource != MediaRecorder.AudioSource.VOICE_COMMUNICATION) return@guardCallback
                currentSampleRate = record.sampleRate.takeIf { it > 0 } ?: 16000
                currentChannels = record.channelCount.coerceIn(1, 2)
                if (active.compareAndSet(false, true)) wakeWorker()
            }
        })
        for (method in listOf("stop", "release")) {
            XposedBridge.hookAllMethods(AudioRecord::class.java, method, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    val record = param.thisObject as? AudioRecord ?: return@guardCallback
                    if (record.audioSource != MediaRecorder.AudioSource.VOICE_COMMUNICATION) return@guardCallback
                    if (active.compareAndSet(true, false)) wakeWorker()
                }
            })
        }
        XposedBridge.hookAllMethods(AudioRecord::class.java, "read", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                if (!cachedEnabled) return@guardCallback
                val record = param.thisObject as? AudioRecord ?: return@guardCallback
                if (record.audioSource != MediaRecorder.AudioSource.VOICE_COMMUNICATION) return@guardCallback
                if (record.audioFormat != AudioFormat.ENCODING_PCM_16BIT) return@guardCallback
                val read = (param.result as? Int) ?: return@guardCallback
                if (read <= 0) return@guardCallback
                currentSampleRate = record.sampleRate.takeIf { it > 0 } ?: 16000
                currentChannels = record.channelCount.coerceIn(1, 2)
                active.set(true)
                enqueueArgs(param.args, read)
            }
        })
    }

    private fun isVoiceTrack(track: AudioTrack): Boolean {
        val attrs = runCatching { track.audioAttributes }.getOrNull()
        if (attrs != null) {
            if (attrs.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION ||
                attrs.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING
            ) return true
        }
        @Suppress("DEPRECATION")
        return runCatching { track.streamType == AudioManager.STREAM_VOICE_CALL }.getOrDefault(false)
    }

    private fun enqueueArgs(args: Array<Any?>?, count: Int) {
        if (args == null || args.isEmpty()) return
        when (val first = args[0]) {
            is ByteArray -> {
                val offset = (args.getOrNull(1) as? Int)?.coerceAtLeast(0) ?: 0
                val len = count.coerceAtMost(first.size - offset)
                if (len > 0) {
                    ring.offer(first, offset, len)
                    wakeWorker()
                }
            }
            is ShortArray -> {
                val offset = (args.getOrNull(1) as? Int)?.coerceAtLeast(0) ?: 0
                val samples = count.coerceAtMost(first.size - offset)
                if (samples > 0) {
                    val bytes = ByteArray(samples * 2)
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(first, offset, samples)
                    ring.offer(bytes, 0, bytes.size)
                    wakeWorker()
                }
            }
            is ByteBuffer -> {
                val dup = first.duplicate()
                val start = (dup.position() - count).coerceAtLeast(0)
                val len = count.coerceAtMost(dup.limit() - start)
                if (len > 0) {
                    dup.position(start)
                    val bytes = ByteArray(len)
                    dup.get(bytes)
                    ring.offer(bytes, 0, len)
                    wakeWorker()
                }
            }
        }
    }

    private fun startWorker() {
        if (!workerStarted.compareAndSet(false, true)) return
        val thread = Thread({ runPipeLoop() }, "EchoVault-VoipPipe").apply { isDaemon = true }
        workerThread = thread
        thread.start()
    }

    private fun wakeWorker() {
        workerThread?.let(LockSupport::unpark)
    }

    private fun acquireSink(context: Context): IVoipStreamSink? {
        val uri = Uri.parse("content://$AUTHORITY")
        val reply = context.contentResolver.call(uri, METHOD_ACQUIRE_VOIP_SINK, targetPackage, null)
        return IVoipStreamSink.Stub.asInterface(reply?.getBinder(EXTRA_BINDER))
    }

    private fun runPipeLoop() {
        val scratch = ByteArray(4096)
        var sink: IVoipStreamSink? = null
        var pipeOut: OutputStream? = null
        var notifiedActive = false
        while (true) {
            val ctx = appContext
            if (ctx == null) {
                LockSupport.parkNanos(200_000_000L)
                continue
            }
            val now = System.currentTimeMillis()
            if (sink == null || !sink.asBinder().isBinderAlive || now - lastRefreshMs >= 5000L) {
                lastRefreshMs = now
                sink = runCatching { acquireSink(ctx) }.getOrNull()
                cachedEnabled = runCatching { sink?.isPackageEnabled(targetPackage) == true }.getOrDefault(false)
                if (!cachedEnabled && notifiedActive) {
                    closePipe(pipeOut, sink)
                    pipeOut = null
                    notifiedActive = false
                    ring.clear()
                }
            }
            val isCallActive = active.get() && cachedEnabled
            if (isCallActive && !notifiedActive && sink != null) {
                val pfd = runCatching {
                    sink.onVoipCallStateChanged(targetPackage, true, currentSampleRate, currentChannels, sessionToken)
                    sink.acquireAudioPipe(targetPackage, currentSampleRate, currentChannels, sessionToken)
                }.getOrNull()
                if (pfd != null) {
                    pipeOut = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                    notifiedActive = true
                }
            } else if (!isCallActive && notifiedActive) {
                closePipe(pipeOut, sink)
                pipeOut = null
                notifiedActive = false
                ring.clear()
            }
            val out = pipeOut
            if (out != null && notifiedActive) {
                val n = ring.poll(scratch)
                if (n > 0) {
                    val ok = runCatching { out.write(scratch, 0, n) }.isSuccess
                    if (!ok) {
                        closePipe(out, sink)
                        pipeOut = null
                        notifiedActive = false
                        ring.clear()
                    }
                    continue
                }
            }
            LockSupport.parkNanos(50_000_000L)
        }
    }

    private fun closePipe(out: OutputStream?, sink: IVoipStreamSink?) {
        runCatching { out?.flush() }
        runCatching { out?.close() }
        runCatching { sink?.onVoipCallStateChanged(targetPackage, false, currentSampleRate, currentChannels, sessionToken) }
    }
}
