package com.melonhu.echovault.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Open, read and close run on the capture owner. Interrupt may run on a control worker. */
internal interface PcmCaptureSource {
    fun open(sampleRateHz: Int, channels: Int, bufferBytes: Int): Boolean
    fun read(directBuffer: ByteBuffer, byteCount: Int): Int
    fun interruptRead()
    fun close()
}

internal interface PcmCaptureSink {
    fun process(buffer: ByteBuffer, length: Int, timestampMs: Long): Boolean
    fun flush()
}

internal enum class CaptureResult { YIELDED, OPEN_FAILED, READ_FAILED, PROCESS_FAILED }

/** Reuses one direct buffer for all reads and sessions at the configured PCM format. */
internal class PcmCaptureLoop(
    private val sampleRateHz: Int,
    private val channels: Int,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val frameBytes = channels * Short.SIZE_BYTES
    private val burstBytes = sampleRateHz * frameBytes / 2
    private val buffer = ByteBuffer.allocateDirect(burstBytes).order(ByteOrder.LITTLE_ENDIAN)

    fun capture(
        source: PcmCaptureSource,
        sink: PcmCaptureSink,
        shouldCapture: () -> Boolean,
        alreadyOpen: Boolean = false,
        onMicrophoneOpen: (Boolean) -> Unit = {}
    ): CaptureResult {
        if (!shouldCapture()) return CaptureResult.YIELDED
        try {
            if (!alreadyOpen && !source.open(sampleRateHz, channels, burstBytes)) return CaptureResult.OPEN_FAILED
            onMicrophoneOpen(true)
            var framesRead = 0L
            var firstFrameMs = 0L
            while (shouldCapture()) {
                buffer.clear()
                val read = source.read(buffer, burstBytes)
                if (!shouldCapture()) break
                if (read <= 0 || read > burstBytes || read % frameBytes != 0) return CaptureResult.READ_FAILED

                val frames = read / frameBytes
                if (framesRead == 0L) firstFrameMs = (clockMs() - frames * 1000L / sampleRateHz).coerceAtLeast(0)
                val timestamp = firstFrameMs + framesRead * 1000L / sampleRateHz
                if (!sink.process(buffer, read, timestamp)) return CaptureResult.PROCESS_FAILED
                framesRead += frames
            }
            return CaptureResult.YIELDED
        } finally {
            try {
                source.close()
            } finally {
                onMicrophoneOpen(false)
                sink.flush()
            }
        }
    }
}
