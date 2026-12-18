package com.melonhu.echovault.audio

import android.util.Log
import com.melonhu.echovault.sos.SosBuffer
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.storage.PeerMetadata
import java.nio.ByteBuffer

/** All methods and the native handle are confined to one capture worker. */
internal class NativeCaptureSink private constructor(
    private val handle: Long,
    private val sourceTag: String,
    private val publisher: SegmentPublisher,
    private val contextAnchors: ContextAnchorProvider,
    private val controls: CaptureControls.Owner,
    private val peer: PeerMetadata?,
    initialSleep: Boolean
) : PcmCaptureSink, AutoCloseable {
    var sos: SosBuffer? = null
    var kws: KwsTriggerDetector? = null
    private val pendingScene = java.util.concurrent.atomic.AtomicReference<Scene?>()
    private var lastSleepThresholdApplied = initialSleep
    private var firstBurst = true
    private var lastStats = LongArray(5)

    fun updateScene(scene: Scene) {
        pendingScene.set(scene)
    }

    override fun process(buffer: ByteBuffer, length: Int, timestampMs: Long): Boolean {
        if (handleShred()) {
            buffer.clear()
            while (buffer.hasRemaining()) buffer.put(0)
            return true
        }
        pendingScene.getAndSet(null)?.let { updated ->
            publisher.sleep = updated.sleep
            NativeAudioEngine.nativeSetMode(handle, sourceTag, updated.bitrate)
            if (updated.sleep != lastSleepThresholdApplied) {
                if (NativeAudioEngine.nativeSetEnergyThreshold(handle, if (updated.sleep) -48.0f else -42.0f) == 0) {
                    lastSleepThresholdApplied = updated.sleep
                }
            }
        }
        sos?.feed(buffer, length, timestampMs)
        kws?.feedPcm16(buffer, length)
        val result = NativeAudioEngine.nativeProcessPcmDirect(handle, buffer, length, timestampMs)
        val freezeRequested = controls.consumeFreeze()
        var frozenPath: String? = null
        if (freezeRequested) {
            frozenPath = NativeAudioEngine.nativeFreezeRamFlashback(
                handle, publisher.captureDir.path, System.currentTimeMillis()
            )
            if (frozenPath == null) {
                EchoRuntimeCoordinator.recordEvent("Capture", "RAM flashback freeze failed")
            }
        }
        val freezeDuration = pollCompletions(frozenPath)
        if (freezeRequested) {
            CaptureControls.completeFreezeWaiters(
                when {
                    frozenPath == null -> 0L
                    freezeDuration != null -> freezeDuration
                    else -> -2L
                }
            )
        }
        val frames = publishStats()
        if (firstBurst && result == 0) {
            firstBurst = false
            Log.i("EchoVaultCapture", "PCM burst bytes=$length nativeFrames=$frames")
        }
        return result == 0
    }

    fun handlePendingShred(): Boolean = handleShred()

    private fun handleShred(): Boolean {
        val response = controls.request.getAndSet(null) ?: return false
        controls.consumeFreeze()
        sos?.clear()
        kws?.reset()
        response.complete(NativeAudioEngine.nativeShredRecent(handle) == 0)
        return true
    }

    override fun flush() {
        handleShred()
        val status = NativeAudioEngine.nativeFlushSegment(handle)
        if (status != 0) EchoRuntimeCoordinator.recordEvent("Capture", "Native flush failed ($status)")
        pollCompletions()
        // Clear any silence-period KWS trigger so it cannot bleed into the next capture session.
        kws?.reset()
        publishStats()
    }

    private fun publishStats(): Long {
        val current = NativeAudioEngine.nativeGetStats(handle)
        EchoRuntimeCoordinator.recordNativeDelta(current, lastStats)
        lastStats = current
        return current[0]
    }

    private fun pollCompletions(frozenPath: String? = null): Long? {
        var frozenResult: Long? = null
        while (true) {
            val segment = NativeAudioEngine.nativePollCompletedSegment(handle) ?: return frozenResult
            val extraFlags = kws?.consumeFlags() ?: 0
            val stored = publisher.publish(segment, contextAnchors.snapshot(publisher.tier), peer, extraFlags)
            if (frozenPath != null && segment.filePath == frozenPath) {
                frozenResult = if (stored) segment.durationMs else -2L
            }
            EchoRuntimeCoordinator.recordEvent("Storage", if (stored) "Segment stored" else "Segment publication pending")
            Log.i("EchoVaultCapture", "Opus completed durationMs=${segment.durationMs} indexed=$stored")
        }
    }

    override fun close() {
        kws?.close()
        kws = null
        sos?.close()
        controls.close()
        handleShred()
        NativeAudioEngine.nativeDestroy(handle)
    }

    companion object {
        fun open(
            sampleRateHz: Int,
            channels: Int,
            sourceTag: String,
            publisher: SegmentPublisher,
            contextAnchors: ContextAnchorProvider,
            peer: PeerMetadata? = null,
            ramOnly: Boolean = false,
            scene: Scene? = null
        ): NativeCaptureSink? {
            if (!NativeAudioEngine.ensureLoaded()) return null
            if (!publisher.prepare()) return null
            val model = if (sampleRateHz == 16000 && channels == 1 && (sourceTag == "amb" || sourceTag == "bt")) {
                publisher.sileroModel()
            } else null
            val handle = NativeAudioEngine.nativeCreate(
                sampleRateHz = sampleRateHz,
                channels = channels,
                bitrateBps = if (channels == 2) 32000 else 24000,
                hpfCutoffHz = 120.0f,
                energyThresholdDbfs = if (scene?.sleep == true) -48.0f else -42.0f,
                preRollSeconds = 3,
                outputDir = publisher.captureDir.absolutePath,
                sourceTag = sourceTag
            )
            if (handle != 0L && model != null && !NativeAudioEngine.nativeInstallSilero(handle, model)) {
                EchoRuntimeCoordinator.recordEvent("Capture", "Silero VAD unavailable; using energy gate")
            }
            if (handle == 0L) return null
            if (scene != null && NativeAudioEngine.nativeSetMode(handle, sourceTag, scene.bitrate) != 0) {
                NativeAudioEngine.nativeDestroy(handle)
                return null
            }
            if (ramOnly && NativeAudioEngine.nativeSetRamFlashbackMode(handle, true, 11 * 512 * 1024) != 0) {
                NativeAudioEngine.nativeDestroy(handle)
                return null
            }
            return NativeCaptureSink(
                handle,
                sourceTag,
                publisher,
                contextAnchors,
                CaptureControls.Owner(ramOnly),
                peer,
                initialSleep = scene?.sleep == true
            )
        }
    }
}
