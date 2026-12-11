package com.melonhu.echovault.audio

import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

internal class MicConcurrencyMonitor(
    private val audio: AudioManager,
    private val handler: Handler,
    private val arbitrator: AudioArbitrator
) {
    suspend fun monitor() {
        val busy = MutableStateFlow(false)
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                busy.value = hasExternalRecording(configs.orEmpty().map { it.clientAudioSessionId },
                    EchoRuntimeCoordinator::ownsRecordingSession)
            }
        }
        audio.registerAudioRecordingCallback(callback, handler)
        handler.post { callback.onRecordingConfigChanged(audio.activeRecordingConfigurations.toMutableList()) }
        try {
            applyMicBackoff(busy) { occupied ->
                arbitrator.updateSignals { it.copy(externalMicBusy = occupied) }
                Log.i("EchoVaultPolicy", "External microphone busy=$occupied")
            }
        } finally {
            audio.unregisterAudioRecordingCallback(callback)
            arbitrator.updateSignals { it.copy(externalMicBusy = false) }
        }
    }
}

internal fun hasExternalRecording(sessions: Iterable<Int>, ownSession: (Int) -> Boolean): Boolean =
    sessions.any { !ownSession(it) }

/** A renewed claim cancels the pending release. Changes are delivered on the monitor's worker. */
internal suspend fun applyMicBackoff(externalBusy: Flow<Boolean>, onChange: (Boolean) -> Unit) {
    var latched = false
    externalBusy.collectLatest { busy ->
        if (busy && !latched) {
            latched = true
            onChange(true)
        } else if (!busy && latched) {
            delay(AudioArbitrator.DEFAULT_RESUME_BACKOFF_MS)
            latched = false
            onChange(false)
        }
    }
}
