package com.melonhu.echovault.audio

import android.media.AudioManager
import android.os.Build
import android.os.Handler
import androidx.annotation.RequiresApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Communication mode is a reason to release the ambient source. No peer audio is requested. */
internal class CommunicationBackoff(
    private val audio: AudioManager,
    private val handler: Handler,
    private val arbiter: AudioArbitrator
) {
    private fun update(mode: Int) {
        arbiter.updateSignals { it.copy(communicationModeActive = mode == AudioManager.MODE_IN_COMMUNICATION) }
    }

    suspend fun monitor() {
        try {
            if (Build.VERSION.SDK_INT >= 31) observe()
            else while (true) {
                update(audio.mode)
                delay(1000)
            }
        } finally {
            update(AudioManager.MODE_NORMAL)
        }
    }

    @RequiresApi(31)
    private suspend fun observe() {
        val modes = MutableStateFlow(audio.mode)
        val callback = AudioManager.OnModeChangedListener { modes.value = it }
        audio.addOnModeChangedListener({ handler.post(it) }, callback)
        try {
            handler.post { modes.value = audio.mode }
            modes.collect(::update)
        } finally {
            audio.removeOnModeChangedListener(callback)
        }
    }
}
