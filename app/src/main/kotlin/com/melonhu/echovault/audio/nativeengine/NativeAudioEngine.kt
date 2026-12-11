package com.melonhu.echovault.audio.nativeengine

import java.nio.ByteBuffer

/**
 * JNI wrapper over native-audio-engine (libechovault_jni.so).
 * Lifecycle is strictly controlled through opaque native handle pointers.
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

    external fun nativeProcessPcmDirect(
        handle: Long,
        pcmBuffer: ByteBuffer,
        byteLength: Int,
        timestampMs: Long
    ): Int

    external fun nativeFlushSegment(handle: Long): Int

    external fun nativeSetMode(handle: Long, sourceTag: String, bitrateBps: Int): Int

    external fun nativePinToLittleCores(): Boolean

    external fun nativeDestroy(handle: Long)
}
