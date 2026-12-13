package com.melonhu.echovault

import android.media.MediaRecorder.AudioSource
import com.melonhu.echovault.audio.AndroidMicCaptureSource
import org.junit.Assert.*
import org.junit.Test

class HotwordTest {
    @Test fun candidateOrder() {
        val standard = intArrayOf(AudioSource.VOICE_RECOGNITION, AudioSource.MIC)
        for (enabled in listOf(false, true)) for (granted in listOf(false, true)) {
            val order = AndroidMicCaptureSource.candidates(enabled, granted)
            assertArrayEquals(if (enabled && granted) intArrayOf(1999) + standard else standard, order)
            assertEquals(AudioSource.VOICE_RECOGNITION, order.first { it != 1999 })
            assertEquals(AudioSource.MIC, order.last())
        }
    }
}
