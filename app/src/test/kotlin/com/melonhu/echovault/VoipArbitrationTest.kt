package com.melonhu.echovault

import com.melonhu.echovault.audio.AudioArbitrator
import com.melonhu.echovault.audio.CaptureSourceMode.*
import com.melonhu.echovault.ipc.EchoBridgeProvider
import org.junit.Assert.*
import org.junit.Test

class VoipArbitrationTest {
    @Test
    fun communicationHoldsAmbientUntilAllClaimsClear() {
        val arbiter = AudioArbitrator()
        assertEquals(AMBIENT_GUARDIAN, arbiter.updateSignals { it.copy(guardianEnabled = true) })
        assertEquals(VOIP_BYPASS, arbiter.updateSignals { it.copy(voipCallActive = true) })
        assertEquals(VOIP_BYPASS, arbiter.updateSignals { it.copy(externalMicBusy = true) })
        assertEquals(CELLULAR_VOICE_CALL, arbiter.updateSignals { it.copy(cellularCallActive = true) })
        assertEquals(VOIP_BYPASS, arbiter.updateSignals { it.copy(cellularCallActive = false) })
        assertEquals(EXTERNAL_APP_BACKOFF, arbiter.updateSignals { it.copy(voipCallActive = false) })
        assertEquals(AMBIENT_GUARDIAN, arbiter.updateSignals { it.copy(externalMicBusy = false) })
    }

    @Test
    fun noAudioCapabilityForAnyCaller() {
        for (uid in listOf(-1, 0, 1000, 10001, 101000, 110001)) {
            assertFalse(EchoBridgeProvider.allowsBridge("acquire_voip_sink", uid))
            assertEquals(uid == 1000 || uid == 101000, EchoBridgeProvider.allowsBridge("acquire_system_bridge", uid))
        }
    }
}
