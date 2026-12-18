package com.melonhu.echovault

import android.content.Intent
import com.melonhu.echovault.core.ai.AiBatchPolicy
import com.melonhu.echovault.core.ai.AiTaskStage
import com.melonhu.echovault.core.ai.ManualAiCoordinator
import com.melonhu.echovault.core.ai.shouldAbortOnPowerBroadcast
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

    @Test
    fun lowMemoryAndPowerBroadcastRulesEnforceConstraintsWithoutFalseScreenOnAborts() {
        assertFalse(AiBatchPolicy.permits(
            unlocked = true, charging = true, plugged = true, interactive = false,
            thermal = 1, wifi = true, ready = true,
            requireScreenOff = true, requireWifi = true, lowMemory = true
        ))
        assertTrue(AiBatchPolicy.interactiveForegroundPermits(unlocked = true, interactive = true, thermal = 2, lowMemory = false))
        assertFalse(AiBatchPolicy.interactiveForegroundPermits(unlocked = false, interactive = true, thermal = 2, lowMemory = false))
        assertFalse(AiBatchPolicy.interactiveForegroundPermits(unlocked = true, interactive = true, thermal = 3, lowMemory = false))
        assertFalse(AiBatchPolicy.interactiveForegroundPermits(unlocked = true, interactive = true, thermal = 1, lowMemory = true))

        // Screen turning ON must NOT abort a charging batch unless the active task requires screen-off.
        assertFalse(shouldAbortOnPowerBroadcast(Intent.ACTION_SCREEN_ON, requiresCharging = true, requiresScreenOff = false))
        assertTrue(shouldAbortOnPowerBroadcast(Intent.ACTION_SCREEN_ON, requiresCharging = true, requiresScreenOff = true))
        assertTrue(shouldAbortOnPowerBroadcast(Intent.ACTION_POWER_DISCONNECTED, requiresCharging = true, requiresScreenOff = false))
        assertFalse(shouldAbortOnPowerBroadcast(Intent.ACTION_POWER_DISCONNECTED, requiresCharging = false, requiresScreenOff = false))
    }

    @Test
    fun autoStageBlockingCooldownStopsLoopUntilCleared() {
        ManualAiCoordinator.clearBlockedAutoStages()
        assertFalse(ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.DIGEST, nowMs = 1_000L))
        ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.DIGEST, cooldownMs = 60_000L)
        assertTrue(ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.DIGEST))
        ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.DIGEST, cooldownMs = Long.MAX_VALUE)
        assertTrue(ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.DIGEST, nowMs = Long.MAX_VALUE - 1L))
        ManualAiCoordinator.clearBlockedAutoStages(AiTaskStage.DIGEST)
        assertFalse(ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.DIGEST))
    }

    @Test
    fun diagnosticDenyReasonsPinpointExactGuardCondition() {
        assertNull(AiBatchPolicy.formatManualDenyReason(unlocked = true, thermal = 2, lowMemory = false, availMemMb = 2048L))
        assertTrue("温控" in AiBatchPolicy.formatManualDenyReason(true, 3, false, 2048L).orEmpty())
        assertTrue("内存" in AiBatchPolicy.formatManualDenyReason(true, 1, true, 180L).orEmpty())
        assertTrue("解锁" in AiBatchPolicy.formatManualDenyReason(false, 0, false, 2048L).orEmpty())

        assertNull(
            AiBatchPolicy.formatForegroundDenyReason(
                unlocked = true, interactive = true, thermal = 2, lowMemory = false,
                availMemMb = 2048L, charging = false, batteryPercent = 50, minBatteryPercent = 20
            )
        )
        val lowBat = AiBatchPolicy.formatForegroundDenyReason(
            unlocked = true, interactive = true, thermal = 1, lowMemory = false,
            availMemMb = 2048L, charging = false, batteryPercent = 15, minBatteryPercent = 20
        ).orEmpty()
        assertTrue("15%" in lowBat && "20%" in lowBat)
    }
}
