package com.melonhu.echovault

import com.melonhu.echovault.core.ai.AiBatchPolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NightlyAiSchedulerTest {
    @Test
    fun everyPowerConstraintIsRequired() {
        for (mask in 0..127) {
            fun bit(i: Int) = mask and (1 shl i) != 0
            assertEquals(mask == 127, AiBatchPolicy.permits(
                bit(0), bit(1), bit(2), !bit(3), if (bit(4)) 2 else 3, bit(5), bit(6)
            ))
        }
    }

    @Test
    fun unplugLeavesUnfinishedWorkPending() = runTest {
        var charging = true
        var releases = 0
        val completed = mutableListOf<Int>()
        val result = AiBatchPolicy.batch(listOf(1, 2, 3), { charging }) { id ->
            try {
                if (id == 2) charging = false
                if (charging) completed.add(id)
                charging
            } finally {
                releases++
            }
        }
        assertFalse(result)
        assertEquals(listOf(1), completed)
        assertEquals(2, releases)
    }

    @Test
    fun configurableChargingAndForegroundAsrPoliciesEnforceThermalAndBattery() {
        // Charging without Wi-Fi or screen-off is allowed when opted in.
        assertTrue(AiBatchPolicy.permits(
            unlocked = true, charging = true, plugged = true, interactive = true,
            thermal = 2, wifi = false, ready = true,
            requireScreenOff = false, requireWifi = false
        ))
        // Screen-off toggle still blocks interactive sessions when enabled.
        assertFalse(AiBatchPolicy.permits(
            unlocked = true, charging = true, plugged = true, interactive = true,
            thermal = 2, wifi = false, ready = true,
            requireScreenOff = true, requireWifi = false
        ))
        // Foreground app-open ASR honors battery threshold, charging override, lowMemory, and thermal.
        assertTrue(AiBatchPolicy.foregroundAsrPermits(
            unlocked = true, interactive = true, thermal = 2, lowMemory = false,
            charging = false, batteryPercent = 25, minBatteryPercent = 20
        ))
        assertFalse(AiBatchPolicy.foregroundAsrPermits(
            unlocked = true, interactive = true, thermal = 2, lowMemory = false,
            charging = false, batteryPercent = 15, minBatteryPercent = 20
        ))
        assertTrue(AiBatchPolicy.foregroundAsrPermits(
            unlocked = true, interactive = true, thermal = 2, lowMemory = false,
            charging = true, batteryPercent = 5, minBatteryPercent = 20
        ))
        assertFalse(AiBatchPolicy.foregroundAsrPermits(
            unlocked = true, interactive = true, thermal = 3, lowMemory = false,
            charging = true, batteryPercent = 80, minBatteryPercent = 20
        ))
        assertFalse(AiBatchPolicy.foregroundAsrPermits(
            unlocked = true, interactive = true, thermal = 1, lowMemory = true,
            charging = true, batteryPercent = 80, minBatteryPercent = 20
        ))
    }
}
