package com.melonhu.echovault.audio.nativeengine

import java.nio.ByteBuffer

internal class NativeCompletedSegment(
    val filePath: String,
    val sourceTag: String,
    val startEpochMs: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val sampleRateHz: Int,
    val channels: Int,
    val flags: Int
)

/**
 * JNI wrapper over native-audio-engine (libechovault_jni.so).
 * Each handle belongs to one worker, which serializes every use and destroys it once.
 */
internal object NativeAudioEngine {

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var loadError: String? = null

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        return synchronized(this) {
            if (loaded) return@synchronized true
            try {
                System.loadLibrary("echovault_jni")
                loaded = true
                loadError = null
                true
            } catch (t: Throwable) {
                loadError = t.message ?: t::class.java.simpleName
                false
            }
        }
    }

    fun lastLoadError(): String? = loadError

    external fun nativeCreate(
        sampleRateHz: Int,
        channels: Int,
        bitrateBps: Int,
        hpfCutoffHz: Float,
        energyThresholdDbfs: Float,
        preRollSeconds: Int,
        outputDir: String,
        sourceTag: String
    ): Long

    external fun nativeInstallSilero(handle: Long, model: ByteArray): Boolean

    external fun nativeProcessPcmDirect(
        handle: Long,
        pcmBuffer: ByteBuffer,
        byteLength: Int,
        timestampMs: Long
    ): Int

    external fun nativeShredRecent(handle: Long): Int

    external fun nativeFlushSegment(handle: Long): Int

    external fun nativeSetMode(handle: Long, sourceTag: String, bitrateBps: Int): Int

    external fun nativeSetEnergyThreshold(handle: Long, energyThresholdDbfs: Float): Int

    external fun nativePollCompletedSegment(handle: Long): NativeCompletedSegment?

    external fun nativeSetRamFlashbackMode(handle: Long, enabled: Boolean, maxRamBytes: Int): Int

    external fun nativeFreezeRamFlashback(handle: Long, outputDir: String, timestampMs: Long): String?

    /** Processed, gated, encoded, encoded bytes and written segments. */
    external fun nativeGetStats(handle: Long): LongArray

    external fun nativePinToLittleCores(): Boolean

    external fun nativePrivacyCreate(): Long
    external fun nativePrivacyFrame(handle: Long, input: ShortArray): Boolean
    external fun nativePrivacyFinish(handle: Long): ByteArray?
    external fun nativePrivacyDestroy(handle: Long)

    external fun nativeDecoderCreate(channels: Int): Long
    external fun nativeDecodePacket(handle: Long, packet: ByteArray, count: Int, pcm: FloatArray): Int
    external fun nativeDecoderDestroy(handle: Long)

    external fun nativeDestroy(handle: Long)
}
