package com.melonhu.echovault

import com.melonhu.echovault.audio.AudioArbitrator
import com.melonhu.echovault.audio.CaptureSourceMode.*
import com.melonhu.echovault.audio.PcmFrameAligner
import com.melonhu.echovault.ipc.EchoBridgeProvider
import org.junit.Assert.*
import org.junit.Test

class VoipArbitrationTest {
    @Test
    fun voipBypassPriorityAndCommunicationBackoffIsolation() {
        val arbiter = AudioArbitrator()
        assertEquals(AMBIENT_GUARDIAN, arbiter.updateSignals { it.copy(guardianEnabled = true) })
        // Unhooked communication mode yields to EXTERNAL_APP_BACKOFF without claiming VOIP_BYPASS.
        assertEquals(EXTERNAL_APP_BACKOFF, arbiter.updateSignals { it.copy(communicationModeActive = true) })
        // Hooked VoIP session claims VOIP_BYPASS above EXTERNAL_APP_BACKOFF.
        assertEquals(VOIP_BYPASS, arbiter.updateSignals { it.copy(voipCallActive = true) })
        assertEquals(VOIP_BYPASS, arbiter.updateSignals { it.copy(externalMicBusy = true) })
        // Cellular call still preempts VOIP_BYPASS.
        assertEquals(CELLULAR_VOICE_CALL, arbiter.updateSignals { it.copy(cellularCallActive = true) })
        assertEquals(VOIP_BYPASS, arbiter.updateSignals { it.copy(cellularCallActive = false) })
        // Releasing VOIP_BYPASS drops to EXTERNAL_APP_BACKOFF until communication & external mic clear.
        assertEquals(EXTERNAL_APP_BACKOFF, arbiter.updateSignals { it.copy(voipCallActive = false) })
        assertEquals(EXTERNAL_APP_BACKOFF, arbiter.updateSignals { it.copy(externalMicBusy = false) })
        assertEquals(AMBIENT_GUARDIAN, arbiter.updateSignals { it.copy(communicationModeActive = false) })
    }

    @Test
    fun bridgeAuthorizationSeparatesSystemAndWhitelistedVoipCallers() {
        for (uid in listOf(-1, 0, 1000, 10001, 101000, 110001)) {
            assertFalse(EchoBridgeProvider.allowsBridge("acquire_voip_sink", uid))
            assertEquals(uid == 1000 || uid == 101000, EchoBridgeProvider.allowsBridge("acquire_system_bridge", uid))
        }
        val enabled = setOf("com.tencent.mm", "org.telegram.messenger")
        // Allowed: real app UID owning enabled whitelisted VoIP package.
        assertTrue(EchoBridgeProvider.allowsVoipCaller(
            "acquire_voip_sink", 10245, setOf("com.tencent.mm"), enabled, "com.tencent.mm"
        ))
        // Rejected: UID does not own requested package (spoofing attempt).
        assertFalse(EchoBridgeProvider.allowsVoipCaller(
            "acquire_voip_sink", 10246, setOf("com.untrusted.spy"), enabled, "com.tencent.mm"
        ))
        // Rejected: supported VoIP package not opted-in by user.
        assertFalse(EchoBridgeProvider.allowsVoipCaller(
            "acquire_voip_sink", 10247, setOf("com.tencent.mobileqq"), enabled, "com.tencent.mobileqq"
        ))
        // Allowed: any LSPosed-scoped user app UID owning its enabled package.
        assertTrue(EchoBridgeProvider.allowsVoipCaller(
            "acquire_voip_sink", 10248, setOf("com.discord"), setOf("com.discord"), "com.discord"
        ))
        // Rejected: reserved system package cannot impersonate VoIP sink caller even if in enabled set.
        assertFalse(EchoBridgeProvider.allowsVoipCaller(
            "acquire_voip_sink", 10248, setOf("com.android.systemui"), setOf("com.android.systemui"), "com.android.systemui"
        ))
        // Rejected: system UID cannot impersonate VoIP sink caller.
        assertFalse(EchoBridgeProvider.allowsVoipCaller(
            "acquire_voip_sink", 1000, setOf("com.tencent.mm"), enabled, "com.tencent.mm"
        ))
    }

    @Test
    fun frameAlignerPreservesSplitPcmCarryAcrossReads() {
        val stereo = PcmFrameAligner(frameAlignBytes = 4)
        val out = ByteArray(16)
        // 3 bytes held in carry; nothing emitted yet.
        assertEquals(0, stereo.align(byteArrayOf(1, 2, 3), 3, out))
        // Next 3 bytes combine to 6 bytes -> emit 4 aligned bytes, keep [5, 6].
        assertEquals(4, stereo.align(byteArrayOf(4, 5, 6), 3, out))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), out.copyOfRange(0, 4))
        // Next 2 bytes complete the second frame [5, 6, 7, 8].
        assertEquals(4, stereo.align(byteArrayOf(7, 8), 2, out))
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), out.copyOfRange(0, 4))
        // Clear drops carry cleanly (e.g. on shred).
        assertEquals(0, stereo.align(byteArrayOf(9), 1, out))
        stereo.clear()
        assertEquals(4, stereo.align(byteArrayOf(10, 11, 12, 13), 4, out))
        assertArrayEquals(byteArrayOf(10, 11, 12, 13), out.copyOfRange(0, 4))
    }

    @Test
    fun classroomLeaseYieldsAmbientAndRestoresCleanly() {
        val arbiter = AudioArbitrator()
        assertEquals(AMBIENT_GUARDIAN, arbiter.updateSignals { it.copy(guardianEnabled = true) })
        assertEquals(EXTERNAL_APP_BACKOFF, arbiter.updateSignals { it.copy(classroomMicActive = true) })
        assertEquals(AMBIENT_GUARDIAN, arbiter.updateSignals { it.copy(classroomMicActive = false) })
    }
}
