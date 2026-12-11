package com.melonhu.echovault

import com.melonhu.echovault.audio.ArbitrationSignals
import com.melonhu.echovault.audio.AudioArbitrator
import com.melonhu.echovault.audio.CaptureSourceMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioArbitratorTest {

    @Test
    fun `cellular voice call overrides external mic and speaker suppression`() {
        val signals = ArbitrationSignals(
            guardianEnabled = true,
            cellularCallActive = true,
            externalMicBusy = true,
            speakerMediaPlaying = true
        )
        assertEquals(CaptureSourceMode.CELLULAR_VOICE_CALL, AudioArbitrator.resolveMode(signals))
    }

    @Test
    fun `external app mic contention yields ambient capture`() {
        val signals = ArbitrationSignals(
            guardianEnabled = true,
            externalMicBusy = true,
            speakerMediaPlaying = false
        )
        assertEquals(CaptureSourceMode.EXTERNAL_APP_BACKOFF, AudioArbitrator.resolveMode(signals))
    }

    @Test
    fun `speaker media playback pauses ambient capture when anti-pollution enabled`() {
        val suppressed = ArbitrationSignals(
            guardianEnabled = true,
            speakerAntiPollutionEnabled = true,
            speakerMediaPlaying = true
        )
        assertEquals(
            CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED,
            AudioArbitrator.resolveMode(suppressed)
        )

        val allowed = suppressed.copy(speakerAntiPollutionEnabled = false)
        assertEquals(CaptureSourceMode.AMBIENT_GUARDIAN, AudioArbitrator.resolveMode(allowed))
    }
}
