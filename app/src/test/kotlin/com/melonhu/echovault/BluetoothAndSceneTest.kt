package com.melonhu.echovault

import android.media.AudioDeviceInfo
import com.melonhu.echovault.audio.*
import org.junit.Assert.*
import org.junit.Test

class BluetoothAndSceneTest {
    @Test
    fun onlyOptedInInputs() {
        for (type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)) {
            assertFalse(BluetoothMicRouter.accepts(false, true, type))
            assertTrue(BluetoothMicRouter.accepts(true, true, type))
            assertFalse(BluetoothMicRouter.accepts(true, false, type))
        }
        assertFalse(BluetoothMicRouter.accepts(true, true, AudioDeviceInfo.TYPE_BUILTIN_MIC))
        assertEquals("amb", MicPlan(Scene()).tag)
    }

    @Test
    fun muteBeforeMeetingAndSleep() {
        val rules = SceneRules(automatic = true, privateWifi = byteArrayOf(1), classroomWifi = byteArrayOf(2))
        fun evaluate(wifi: ByteArray?, hour: Int, meeting: Boolean = false) =
            SceneAutomationEngine.resolve(rules, wifi, null, meeting, true, true, hour)
        assertTrue(evaluate(null, 12).muted)
        assertTrue(evaluate(byteArrayOf(1), 23, true).muted)
        assertEquals(32000, evaluate(byteArrayOf(2), 12).bitrate)
        assertTrue(evaluate(byteArrayOf(3), 22).sleep)
        assertEquals(Scene(), evaluate(byteArrayOf(3), 7))
        assertEquals(16000, SceneAutomationEngine.resolve(
            SceneRules(economy = true), null, null, false, false, false, 14
        ).bitrate)
        val state = ArbitrationSignals(guardianEnabled = true, privacyMuted = true)
        assertEquals(CaptureSourceMode.PRIVACY_MUTED, AudioArbitrator.resolveMode(state))
        assertEquals(CaptureSourceMode.CELLULAR_VOICE_CALL,
            AudioArbitrator.resolveMode(state.copy(cellularCallActive = true)))
    }
}
