package com.melonhu.echovault.audio

import android.util.Log
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.storage.PeerMetadata
import java.nio.ByteBuffer

/** All methods and the native handle are confined to one capture worker. */
internal class NativeCaptureSink private constructor(
    private val handle: Long,
    private val publisher: SegmentPublisher,
    private val contextAnchors: ContextAnchorProvider,
    private val peer: PeerMetadata?
) : PcmCaptureSink, AutoCloseable {
    private var firstBurst = true
    private var lastStats = LongArray(5)

    override fun process(buffer: ByteBuffer, length: Int, timestampMs: Long): Boolean {
        val result = NativeAudioEngine.nativeProcessPcmDirect(handle, buffer, length, timestampMs)
        pollCompletions()
        val frames = publishStats()
        if (firstBurst && result == 0) {
            firstBurst = false
            Log.i("EchoVaultCapture", "PCM burst bytes=$length nativeFrames=$frames")
        }
        return result == 0
    }

    override fun flush() {
        val status = NativeAudioEngine.nativeFlushSegment(handle)
        if (status != 0) EchoRuntimeCoordinator.recordEvent("Capture", "Native flush failed ($status)")
        pollCompletions()
        publishStats()
    }

    private fun publishStats(): Long {
        val current = NativeAudioEngine.nativeGetStats(handle)
        EchoRuntimeCoordinator.recordNativeDelta(current, lastStats)
        lastStats = current
        return current[0]
    }

    private fun pollCompletions() {
        while (true) {
            val segment = NativeAudioEngine.nativePollCompletedSegment(handle) ?: return
            val stored = publisher.publish(segment, contextAnchors.snapshot(), peer)
            EchoRuntimeCoordinator.recordEvent("Storage", if (stored) "Segment stored" else "Segment publication pending")
            Log.i("EchoVaultCapture", "Opus completed durationMs=${segment.durationMs} indexed=$stored")
        }
    }

    override fun close() {
        NativeAudioEngine.nativeDestroy(handle)
    }

    companion object {
        fun open(
            sampleRateHz: Int,
            channels: Int,
            sourceTag: String,
            publisher: SegmentPublisher,
            contextAnchors: ContextAnchorProvider,
            peer: PeerMetadata? = null
        ): NativeCaptureSink? {
            if (!NativeAudioEngine.ensureLoaded()) return null
            if (!publisher.prepare()) return null
            val model = if (sampleRateHz == 16000 && channels == 1 && sourceTag == "amb") {
                publisher.sileroModel()
            } else null
            val handle = NativeAudioEngine.nativeCreate(
                sampleRateHz = sampleRateHz,
                channels = channels,
                bitrateBps = if (channels == 2) 32000 else 24000,
                hpfCutoffHz = 120.0f,
                energyThresholdDbfs = -42.0f,
                preRollSeconds = 3,
                outputDir = publisher.captureDir.absolutePath,
                sourceTag = sourceTag
            )
            if (handle != 0L && model != null) NativeAudioEngine.nativeInstallSilero(handle, model)
            return if (handle == 0L) null else NativeCaptureSink(handle, publisher, contextAnchors, peer)
        }
    }
}
