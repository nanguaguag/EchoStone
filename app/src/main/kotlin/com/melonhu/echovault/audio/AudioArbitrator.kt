package com.melonhu.echovault.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CaptureSourceMode {
    IDLE,
    PRIVACY_MUTED,
    AMBIENT_GUARDIAN,
    MEDIA_PLAYBACK_SUPPRESSED,
    EXTERNAL_APP_BACKOFF,
    VOIP_BYPASS,
    CELLULAR_VOICE_CALL
}

data class ArbitrationSignals(
    val guardianEnabled: Boolean = false,
    val privacyMuted: Boolean = false,
    val cellularCallActive: Boolean = false,
    val voipCallActive: Boolean = false,
    val communicationModeActive: Boolean = false,
    val classroomMicActive: Boolean = false,
    val externalMicBusy: Boolean = false,
    val speakerAntiPollutionEnabled: Boolean = true,
    val speakerMediaPlaying: Boolean = false
)

/**
 * Deterministic priority arbiter preventing mic contention and speaker-playback pollution.
 * Priority: CELLULAR_VOICE_CALL > VOIP_BYPASS > EXTERNAL_APP_BACKOFF > MEDIA_PLAYBACK_SUPPRESSED > AMBIENT_GUARDIAN.
 */
internal class AudioArbitrator {

    private val _signals = MutableStateFlow(ArbitrationSignals())
    private val _activeMode = MutableStateFlow(CaptureSourceMode.IDLE)

    val signals: StateFlow<ArbitrationSignals> = _signals.asStateFlow()
    val activeMode: StateFlow<CaptureSourceMode> = _activeMode.asStateFlow()

    @Synchronized
    fun updateSignals(transform: (ArbitrationSignals) -> ArbitrationSignals): CaptureSourceMode {
        val updated = transform(_signals.value)
        _signals.value = updated
        val nextMode = resolveMode(updated)
        _activeMode.value = nextMode
        return nextMode
    }

    companion object {
        const val DEFAULT_RESUME_BACKOFF_MS = 120L

        fun resolveMode(s: ArbitrationSignals): CaptureSourceMode {
            if (s.cellularCallActive) return CaptureSourceMode.CELLULAR_VOICE_CALL
            if (s.voipCallActive) return CaptureSourceMode.VOIP_BYPASS
            if (!s.guardianEnabled) return CaptureSourceMode.IDLE
            if (s.privacyMuted) return CaptureSourceMode.PRIVACY_MUTED
            if (s.externalMicBusy || s.communicationModeActive || s.classroomMicActive) {
                return CaptureSourceMode.EXTERNAL_APP_BACKOFF
            }
            if (s.speakerAntiPollutionEnabled && s.speakerMediaPlaying) {
                return CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED
            }
            return CaptureSourceMode.AMBIENT_GUARDIAN
        }
    }
}
