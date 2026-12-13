package com.melonhu.echovault.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer

internal class AndroidMicCaptureSource(private val audioSources: IntArray) : PcmCaptureSource {
    var preferred: android.media.AudioDeviceInfo? = null
    private val lifecycleLock = Any()

    @Volatile
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission") // Start policy and Android enforce RECORD_AUDIO or the privileged source grant.
    override fun open(sampleRateHz: Int, channels: Int, bufferBytes: Int): Boolean = synchronized(lifecycleLock) {
        close()
        val mask = when (channels) {
            1 -> AudioFormat.CHANNEL_IN_MONO
            2 -> AudioFormat.CHANNEL_IN_STEREO
            else -> return@synchronized false
        }
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(sampleRateHz, mask, encoding)
        if (minimum <= 0) return@synchronized false
        val format = AudioFormat.Builder().setSampleRate(sampleRateHz).setChannelMask(mask).setEncoding(encoding).build()
        for (audioSource in audioSources) {
            var attempt: AudioRecord? = null
            try {
                attempt = AudioRecord.Builder().setAudioSource(audioSource).setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(bufferBytes, minimum)).build()
                if (attempt.state == AudioRecord.STATE_INITIALIZED) {
                    val device = preferred
                    if (device != null && !attempt.setPreferredDevice(device)) continue
                    EchoRuntimeCoordinator.rememberRecordingSession(attempt.audioSessionId)
                    attempt.startRecording()
                    if (attempt.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        if (device != null) {
                            // Give AudioFlinger brief time to settle async Bluetooth SCO/BLE routing.
                            var settled = attempt.routedDevice
                            var checks = 0
                            while (settled != null && settled.id != device.id && checks < 6) {
                                Thread.sleep(50)
                                settled = attempt.routedDevice
                                checks++
                            }
                            if (settled != null && settled.id != device.id) continue
                        }
                        record = attempt
                        return@synchronized true
                    }
                }
            } catch (_: IllegalStateException) {
                // An unsupported or busy source may be retried with the next candidate.
            } catch (_: IllegalArgumentException) {
                // Some HALs reject an unavailable source/format at construction.
            } catch (_: SecurityException) {
                // Allow fallback from the optional privileged source.
            } finally {
                if (attempt != null && attempt !== record) attempt.release()
            }
        }
        false
    }

    override fun read(directBuffer: ByteBuffer, byteCount: Int): Int =
        record?.read(directBuffer, byteCount, AudioRecord.READ_BLOCKING) ?: AudioRecord.ERROR_INVALID_OPERATION

    override fun interruptRead() {
        synchronized(lifecycleLock) { stopLocked() }
    }

    override fun close() {
        synchronized(lifecycleLock) {
            stopLocked()
            val released = record
            record = null
            released?.release()
        }
    }

    private fun stopLocked() {
        try {
            record?.takeIf { it.recordingState == AudioRecord.RECORDSTATE_RECORDING }?.stop()
        } catch (_: IllegalStateException) {
            // An invalidated or disconnected source is still released by the owner.
        }
    }

    companion object {
        // Hidden AOSP AudioSource.HOTWORD constant. Tried only with the explicit option and permission.
        private const val AUDIO_SOURCE_HOTWORD = 1999

        fun candidates(preferHotword: Boolean, granted: Boolean): IntArray {
            val standard = intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
            return if (preferHotword && granted) intArrayOf(AUDIO_SOURCE_HOTWORD) + standard else standard
        }

        fun ambient(context: Context, preferHotword: Boolean = false): AndroidMicCaptureSource {
            val granted = ContextCompat.checkSelfPermission(
                context, "android.permission.CAPTURE_AUDIO_HOTWORD"
            ) == PackageManager.PERMISSION_GRANTED
            return AndroidMicCaptureSource(candidates(preferHotword, granted))
        }
    }
}
