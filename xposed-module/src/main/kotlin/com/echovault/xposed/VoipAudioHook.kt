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
import android.os.SystemClock
import com.echovault.ipc.IVoipStreamSink
import com.melonhu.echovault.xposed.BuildConfig
import io.github.libxposed.api.XposedInterface
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * Bounded, non-blocking, frame-aligned PCM ring buffer for real-time audio hook callbacks.
 * Drops oldest whole frames under backpressure, never blocks, and performs zero heap allocations.
 */
internal class NonBlockingPcmRing(private val slotCount: Int = 64, private val maxSlotBytes: Int = 4096) {
    private val slots = Array(slotCount) { ByteArray(maxSlotBytes) }
    private val lengths = IntArray(slotCount)
    private var head = 0
    private var tail = 0
    private var size = 0

    @Synchronized
    fun offer(data: ByteArray, offset: Int, length: Int, frameBytes: Int = 2): Boolean {
        if (offset < 0 || offset >= data.size || length <= 0 || frameBytes <= 0) return false
        val usableSlot = maxSlotBytes - (maxSlotBytes % frameBytes)
        if (usableSlot <= 0) return false
        val bounded = length.coerceAtMost(data.size - offset)
        var remaining = bounded - (bounded % frameBytes)
        if (remaining <= 0) return false
        var pos = offset
        while (remaining > 0) {
            val chunk = if (remaining > usableSlot) usableSlot else remaining
            advanceSlotForWrite()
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
    fun offerShorts(data: ShortArray, offset: Int, sampleCount: Int, channels: Int): Boolean {
        val ch = channels.coerceIn(1, 2)
        val frameBytes = ch * 2
        if (offset < 0 || offset >= data.size || sampleCount <= 0) return false
        val usableSlot = maxSlotBytes - (maxSlotBytes % frameBytes)
        val usableSamples = usableSlot / 2
        if (usableSamples <= 0) return false
        val bounded = sampleCount.coerceAtMost(data.size - offset)
        var remaining = bounded - (bounded % ch)
        if (remaining <= 0) return false
        var pos = offset
        while (remaining > 0) {
            val chunkSamples = if (remaining > usableSamples) usableSamples else remaining
            advanceSlotForWrite()
            val dst = slots[tail]
            var outIdx = 0
            for (i in 0 until chunkSamples) {
                val sample = data[pos + i].toInt()
                dst[outIdx++] = (sample and 0xFF).toByte()
                dst[outIdx++] = ((sample ushr 8) and 0xFF).toByte()
            }
            lengths[tail] = outIdx
            tail = (tail + 1) % slotCount
            size++
            pos += chunkSamples
            remaining -= chunkSamples
        }
        return true
    }

    @Synchronized
    fun offerByteBuffer(buffer: ByteBuffer, startPos: Int, byteCount: Int, frameBytes: Int): Boolean {
        if (startPos < 0 || startPos >= buffer.limit() || byteCount <= 0 || frameBytes <= 0) return false
        val usableSlot = maxSlotBytes - (maxSlotBytes % frameBytes)
        if (usableSlot <= 0) return false
        val bounded = byteCount.coerceAtMost(buffer.limit() - startPos)
        var remaining = bounded - (bounded % frameBytes)
        if (remaining <= 0) return false
        var pos = startPos
        while (remaining > 0) {
            val chunk = if (remaining > usableSlot) usableSlot else remaining
            advanceSlotForWrite()
            val dst = slots[tail]
            for (i in 0 until chunk) {
                dst[i] = buffer.get(pos + i)
            }
            lengths[tail] = chunk
            tail = (tail + 1) % slotCount
            size++
            pos += chunk
            remaining -= chunk
        }
        return true
    }

    private fun advanceSlotForWrite() {
        if (size == slotCount) {
            head = (head + 1) % slotCount
            size--
        }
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
 * - Never block AudioTrack/AudioRecord callbacks; zero per-callback heap allocation.
 * - Separate downlink and uplink rings; resample & mix to 16 kHz mono on the background pipe worker.
 */
internal object VoipAudioHook {
    private const val AUTHORITY = BuildConfig.BRIDGE_AUTHORITY
    private const val METHOD_ACQUIRE_VOIP_SINK = "acquire_voip_sink"
    private const val EXTRA_BINDER = "binder"
    private const val POLICY_ALLOW_BY_SYSTEM = 2
    private const val POLICY_ALLOW_BY_NONE = 3
    private const val OUTPUT_SAMPLE_RATE = 16000
    private const val OUTPUT_CHANNELS = 1
    private val retryDelaysMs = longArrayOf(1000L, 2000L, 4000L, 8000L, 15000L)

    private val initialized = AtomicBoolean()
    private val workerStarted = AtomicBoolean()
    private val active = AtomicBoolean()
    private val stateLock = Any()
    private val activeTracks: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())
    private val activeRecords: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())
    private val sessionToken = Binder()
    private val downlinkRing = NonBlockingPcmRing()
    private val uplinkRing = NonBlockingPcmRing()
    private val savedWritePos = ThreadLocal<IntArray>()
    private val savedReadPos = ThreadLocal<IntArray>()

    @Volatile private var appContext: Context? = null
    @Volatile private var targetPackage: String = ""
    @Volatile private var cachedEnabled: Boolean = false
    @Volatile private var lastRefreshMs: Long = 0L
    @Volatile private var downlinkRate: Int = OUTPUT_SAMPLE_RATE
    @Volatile private var downlinkChannels: Int = OUTPUT_CHANNELS
    @Volatile private var uplinkRate: Int = OUTPUT_SAMPLE_RATE
    @Volatile private var uplinkChannels: Int = OUTPUT_CHANNELS
    @Volatile private var workerThread: Thread? = null

    fun rewriteCapturePolicy(requestedPolicy: Int, optInEnabled: Boolean): Int {
        if (!optInEnabled) return requestedPolicy
        return if (requestedPolicy == POLICY_ALLOW_BY_NONE) POLICY_ALLOW_BY_SYSTEM else requestedPolicy
    }

    fun shouldHookProcess(packageName: String, processName: String?): Boolean {
        if (processName.isNullOrEmpty() || processName == packageName) return true
        return processName.endsWith(":voip") ||
            processName.endsWith(":call") ||
            processName.endsWith(":video")
    }

    fun init(module: XposedInterface, packageName: String, processName: String?) {
        if (!shouldHookProcess(packageName, processName)) return
        if (!initialized.compareAndSet(false, true)) return
        targetPackage = packageName
        startWorker()
        try {
            XposedReflect.hookAllMethods(module, Application::class.java, "onCreate", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    guardCallback {
                        val app = chain.thisObject as? Context ?: return@guardCallback
                        appContext = app.applicationContext ?: app
                        wakeWorker()
                    }
                    return result
                }
            })

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                XposedReflect.hookMethod(
                    module,
                    AudioAttributes.Builder::class.java,
                    "setAllowedCapturePolicy",
                    Int::class.javaPrimitiveType!!,
                    hooker = object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            var replaced: Array<Any?>? = null
                            guardCallback {
                                val policy = chain.args.firstOrNull() as? Int ?: return@guardCallback
                                val updated = rewriteCapturePolicy(policy, cachedEnabled)
                                if (updated != policy) {
                                    replaced = arrayOf<Any?>(updated)
                                }
                            }
                            val nextArgs = replaced
                            return if (nextArgs != null) chain.proceed(nextArgs) else chain.proceed()
                        }
                    }
                )
            }

            hookAudioTrack(module)
            hookAudioRecord(module)
        } catch (_: LinkageError) {
            HookEntry.log("VoipAudioHook linkage unavailable for $packageName")
        } catch (_: NoSuchMethodError) {
            HookEntry.log("VoipAudioHook method signature unavailable for $packageName")
        } catch (_: RuntimeException) {
            HookEntry.log("VoipAudioHook init skipped for $packageName")
        }
    }

    private fun hookAudioTrack(module: XposedInterface) {
        XposedReflect.hookAllMethods(module, AudioTrack::class.java, "play", object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                guardCallback {
                    val track = chain.thisObject as? AudioTrack ?: return@guardCallback
                    if (!isVoiceTrack(track)) return@guardCallback
                    updateDownlinkFormat(track.sampleRate, track.channelCount)
                    markActive(isTrack = true, instance = track, isActive = true)
                }
                return result
            }
        })
        for (method in listOf("stop", "release")) {
            XposedReflect.hookAllMethods(module, AudioTrack::class.java, method, object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    guardCallback {
                        val track = chain.thisObject as? AudioTrack ?: return@guardCallback
                        markActive(isTrack = true, instance = track, isActive = false)
                    }
                    return result
                }
            })
        }
        XposedReflect.hookAllMethods(module, AudioTrack::class.java, "write", object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val args = chain.args
                guardCallback { captureBufferPosition(savedWritePos, args) }
                val result = chain.proceed()
                guardCallback {
                    val beforePos = consumeBufferPosition(savedWritePos)
                    if (!cachedEnabled) return@guardCallback
                    val track = chain.thisObject as? AudioTrack ?: return@guardCallback
                    if (!isVoiceTrack(track)) return@guardCallback
                    if (track.audioFormat != AudioFormat.ENCODING_PCM_16BIT) return@guardCallback
                    val written = (result as? Int) ?: return@guardCallback
                    if (written <= 0) return@guardCallback
                    val ch = updateDownlinkFormat(track.sampleRate, track.channelCount)
                    markActive(isTrack = true, instance = track, isActive = true)
                    enqueueArgs(downlinkRing, args, written, ch, beforePos)
                }
                return result
            }
        })
    }

    private fun hookAudioRecord(module: XposedInterface) {
        XposedReflect.hookAllMethods(module, AudioRecord::class.java, "startRecording", object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                guardCallback {
                    val record = chain.thisObject as? AudioRecord ?: return@guardCallback
                    if (record.audioSource != MediaRecorder.AudioSource.VOICE_COMMUNICATION) return@guardCallback
                    updateUplinkFormat(record.sampleRate, record.channelCount)
                    markActive(isTrack = false, instance = record, isActive = true)
                }
                return result
            }
        })
        for (method in listOf("stop", "release")) {
            XposedReflect.hookAllMethods(module, AudioRecord::class.java, method, object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    guardCallback {
                        val record = chain.thisObject as? AudioRecord ?: return@guardCallback
                        markActive(isTrack = false, instance = record, isActive = false)
                    }
                    return result
                }
            })
        }
        XposedReflect.hookAllMethods(module, AudioRecord::class.java, "read", object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val args = chain.args
                guardCallback { captureBufferPosition(savedReadPos, args) }
                val result = chain.proceed()
                guardCallback {
                    val beforePos = consumeBufferPosition(savedReadPos)
                    if (!cachedEnabled) return@guardCallback
                    val record = chain.thisObject as? AudioRecord ?: return@guardCallback
                    if (record.audioSource != MediaRecorder.AudioSource.VOICE_COMMUNICATION) return@guardCallback
                    if (record.audioFormat != AudioFormat.ENCODING_PCM_16BIT) return@guardCallback
                    val read = (result as? Int) ?: return@guardCallback
                    if (read <= 0) return@guardCallback
                    val ch = updateUplinkFormat(record.sampleRate, record.channelCount)
                    markActive(isTrack = false, instance = record, isActive = true)
                    enqueueArgs(uplinkRing, args, read, ch, beforePos)
                }
                return result
            }
        })
    }

    private fun updateDownlinkFormat(sampleRate: Int, channelCount: Int): Int {
        val safeRate = sampleRate.takeIf { it > 0 } ?: OUTPUT_SAMPLE_RATE
        val safeCh = channelCount.coerceIn(1, 2)
        if (downlinkRate != safeRate || downlinkChannels != safeCh) {
            downlinkRing.clear()
            downlinkRate = safeRate
            downlinkChannels = safeCh
        }
        return safeCh
    }

    private fun updateUplinkFormat(sampleRate: Int, channelCount: Int): Int {
        val safeRate = sampleRate.takeIf { it > 0 } ?: OUTPUT_SAMPLE_RATE
        val safeCh = channelCount.coerceIn(1, 2)
        if (uplinkRate != safeRate || uplinkChannels != safeCh) {
            uplinkRing.clear()
            uplinkRate = safeRate
            uplinkChannels = safeCh
        }
        return safeCh
    }

    private fun markActive(isTrack: Boolean, instance: Any, isActive: Boolean) {
        val changed = synchronized(stateLock) {
            val wasActive = activeTracks.isNotEmpty() || activeRecords.isNotEmpty()
            val set = if (isTrack) activeTracks else activeRecords
            if (isActive) set.add(instance) else set.remove(instance)
            val nowActive = activeTracks.isNotEmpty() || activeRecords.isNotEmpty()
            active.set(nowActive)
            wasActive != nowActive
        }
        if (changed) wakeWorker()
    }

    private fun captureBufferPosition(slot: ThreadLocal<IntArray>, args: List<Any?>) {
        val buf = args.firstOrNull() as? ByteBuffer ?: return
        val holder = slot.get() ?: IntArray(1).also { slot.set(it) }
        holder[0] = buf.position()
    }

    private fun consumeBufferPosition(slot: ThreadLocal<IntArray>): Int {
        val holder = slot.get() ?: return -1
        val value = holder[0]
        holder[0] = -1
        return value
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

    private fun enqueueArgs(
        ring: NonBlockingPcmRing,
        args: List<Any?>,
        count: Int,
        channels: Int,
        beforeBufferPos: Int
    ) {
        if (args.isEmpty()) return
        val frameBytes = channels * 2
        when (val first = args[0]) {
            is ByteArray -> {
                val offset = args.getOrNull(1) as? Int ?: 0
                if (ring.offer(first, offset, count, frameBytes)) wakeWorker()
            }
            is ShortArray -> {
                val offset = args.getOrNull(1) as? Int ?: 0
                if (ring.offerShorts(first, offset, count, channels)) wakeWorker()
            }
            is ByteBuffer -> {
                val start = if (beforeBufferPos >= 0) beforeBufferPos else (first.position() - count).coerceAtLeast(0)
                if (ring.offerByteBuffer(first, start, count, frameBytes)) wakeWorker()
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
        val downScratch = ByteArray(4096)
        val upScratch = ByteArray(4096)
        val mixScratch = ByteArray(8192)
        var sink: IVoipStreamSink? = null
        var pipeOut: OutputStream? = null
        var notifiedActive = false
        var pipeRetryAttempt = 0
        var nextPipeRetryAtMs = 0L
        while (true) {
            val ctx = appContext
            if (ctx == null) {
                LockSupport.parkNanos(200_000_000L)
                continue
            }
            val now = SystemClock.elapsedRealtime()
            if (sink == null || !runCatching { sink.asBinder().isBinderAlive }.getOrDefault(false) ||
                lastRefreshMs == 0L || now - lastRefreshMs >= 5000L
            ) {
                lastRefreshMs = now
                sink = runCatching { acquireSink(ctx) }.getOrNull()
                cachedEnabled = runCatching { sink?.isPackageEnabled(targetPackage) == true }.getOrDefault(false)
                if (!cachedEnabled && notifiedActive) {
                    closePipe(pipeOut, sink)
                    pipeOut = null
                    notifiedActive = false
                    downlinkRing.clear()
                    uplinkRing.clear()
                }
            }
            val isCallActive = active.get() && cachedEnabled
            if (isCallActive && !notifiedActive && sink != null && now >= nextPipeRetryAtMs) {
                val pfd = try {
                    sink.onVoipCallStateChanged(targetPackage, true, OUTPUT_SAMPLE_RATE, OUTPUT_CHANNELS, sessionToken)
                    val acquired = sink.acquireAudioPipe(targetPackage, OUTPUT_SAMPLE_RATE, OUTPUT_CHANNELS, sessionToken)
                    if (acquired == null) {
                        runCatching {
                            sink.onVoipCallStateChanged(targetPackage, false, OUTPUT_SAMPLE_RATE, OUTPUT_CHANNELS, sessionToken)
                        }
                    }
                    acquired
                } catch (_: Exception) {
                    runCatching {
                        sink.onVoipCallStateChanged(targetPackage, false, OUTPUT_SAMPLE_RATE, OUTPUT_CHANNELS, sessionToken)
                    }
                    null
                }
                if (pfd != null) {
                    pipeOut = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                    notifiedActive = true
                    pipeRetryAttempt = 0
                    nextPipeRetryAtMs = 0L
                } else {
                    val delay = retryDelaysMs[pipeRetryAttempt.coerceAtMost(retryDelaysMs.lastIndex)]
                    pipeRetryAttempt = (pipeRetryAttempt + 1).coerceAtMost(retryDelaysMs.lastIndex)
                    nextPipeRetryAtMs = now + delay
                }
            } else if (!isCallActive && notifiedActive) {
                closePipe(pipeOut, sink)
                pipeOut = null
                notifiedActive = false
                pipeRetryAttempt = 0
                nextPipeRetryAtMs = 0L
                downlinkRing.clear()
                uplinkRing.clear()
            }
            val out = pipeOut
            if (out != null && notifiedActive) {
                val downLen = downlinkRing.poll(downScratch)
                val upLen = uplinkRing.poll(upScratch)
                if (downLen > 0 || upLen > 0) {
                    val mixedLen = resampleAndMixToMono16k(
                        downScratch, downLen, downlinkRate, downlinkChannels,
                        upScratch, upLen, uplinkRate, uplinkChannels,
                        mixScratch
                    )
                    if (mixedLen > 0) {
                        val ok = runCatching { out.write(mixScratch, 0, mixedLen) }.isSuccess
                        if (!ok) {
                            closePipe(out, sink)
                            pipeOut = null
                            notifiedActive = false
                            downlinkRing.clear()
                            uplinkRing.clear()
                        }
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
        if (sink != null) {
            runCatching {
                sink.onVoipCallStateChanged(targetPackage, false, OUTPUT_SAMPLE_RATE, OUTPUT_CHANNELS, sessionToken)
            }
        }
    }

    internal fun resampleAndMixToMono16k(
        downlink: ByteArray,
        downLen: Int,
        downRate: Int,
        downChannels: Int,
        uplink: ByteArray,
        upLen: Int,
        upRate: Int,
        upChannels: Int,
        out: ByteArray
    ): Int {
        val maxOutSamples = out.size / 2
        if (maxOutSamples <= 0) return 0
        val downOut = outputSampleCount(downLen, downRate, downChannels, maxOutSamples)
        val upOut = outputSampleCount(upLen, upRate, upChannels, maxOutSamples)
        val total = if (downOut > upOut) downOut else upOut
        if (total <= 0) return 0
        for (i in 0 until total) {
            var sum = 0
            if (i < downOut) sum += sampleMonoResampled(downlink, downLen, downRate, downChannels, i)
            if (i < upOut) sum += sampleMonoResampled(uplink, upLen, upRate, upChannels, i)
            val clamped = sum.coerceIn(-32768, 32767)
            val byteIdx = i * 2
            out[byteIdx] = (clamped and 0xFF).toByte()
            out[byteIdx + 1] = ((clamped ushr 8) and 0xFF).toByte()
        }
        return total * 2
    }

    private fun outputSampleCount(len: Int, rate: Int, channels: Int, maxOutSamples: Int): Int {
        val ch = channels.coerceIn(1, 2)
        val safeRate = if (rate > 0) rate else OUTPUT_SAMPLE_RATE
        val inFrames = len / (2 * ch)
        if (inFrames <= 0) return 0
        val outFrames = ((inFrames.toLong() * OUTPUT_SAMPLE_RATE) / safeRate).toInt().coerceAtLeast(1)
        return outFrames.coerceAtMost(maxOutSamples)
    }

    private fun sampleMonoResampled(buf: ByteArray, len: Int, rate: Int, channels: Int, outIndex: Int): Int {
        val ch = channels.coerceIn(1, 2)
        val safeRate = if (rate > 0) rate else OUTPUT_SAMPLE_RATE
        val inFrames = len / (2 * ch)
        if (inFrames <= 0) return 0
        val srcPos = (outIndex.toDouble() * safeRate) / OUTPUT_SAMPLE_RATE
        val idx0 = srcPos.toInt().coerceIn(0, inFrames - 1)
        val idx1 = (idx0 + 1).coerceAtMost(inFrames - 1)
        val frac = srcPos - idx0
        val s0 = readMonoFrame(buf, idx0, ch)
        val s1 = readMonoFrame(buf, idx1, ch)
        return (s0 + (s1 - s0) * frac).toInt()
    }

    private fun readMonoFrame(buf: ByteArray, frameIndex: Int, channels: Int): Int {
        val base = frameIndex * channels * 2
        val lo0 = buf[base].toInt() and 0xFF
        val hi0 = buf[base + 1].toInt()
        val s0 = ((hi0 shl 8) or lo0).toShort().toInt()
        if (channels < 2) return s0
        val lo1 = buf[base + 2].toInt() and 0xFF
        val hi1 = buf[base + 3].toInt()
        val s1 = ((hi1 shl 8) or lo1).toShort().toInt()
        return (s0 + s1) / 2
    }
}
