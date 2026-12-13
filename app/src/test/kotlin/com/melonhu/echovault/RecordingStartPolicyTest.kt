package com.melonhu.echovault

import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.boot.BootStartAction
import com.melonhu.echovault.boot.ForegroundGuardianAction
import com.melonhu.echovault.boot.RecordingStartPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingStartPolicyTest {
    @Test
    fun bootActionsCoverSupportedAndroidVersions() {
        for (sdk in 29..36) {
            val policy = RecordingStartPolicy
            assertEquals(BootStartAction.SKIP, policy.decideBootStartAction(sdk, false, false))
            assertEquals(BootStartAction.SKIP, policy.decideBootStartAction(sdk, true, true))
            val expected = if (sdk >= 34) BootStartAction.PROMPT else BootStartAction.START
            assertEquals(expected, policy.decideBootStartAction(sdk, true, false))
        }
    }

    @Test
    fun privilegedBackgroundFgsStartsDirectlyAcrossApi29To36() {
        for (sdk in 29..36) {
            assertEquals(
                BootStartAction.START,
                RecordingStartPolicy.decideBootStartAction(
                    sdkInt = sdk,
                    guardianArmed = true,
                    alreadyRunning = false,
                    hasPrivilegedBackgroundStart = true
                )
            )
            assertEquals(
                BootStartAction.SKIP,
                RecordingStartPolicy.decideBootStartAction(
                    sdkInt = sdk,
                    guardianArmed = false,
                    alreadyRunning = false,
                    hasPrivilegedBackgroundStart = true
                )
            )
            assertEquals(
                BootStartAction.SKIP,
                RecordingStartPolicy.decideBootStartAction(
                    sdkInt = sdk,
                    guardianArmed = true,
                    alreadyRunning = true,
                    hasPrivilegedBackgroundStart = true
                )
            )
        }
    }

    @Test
    fun minimalChannelAndStealthDefaultsMatchInstallIdentity() {
        assertEquals(EchoVaultApp.CHANNEL_GUARDIAN_MINIMAL, EchoVaultApp.guardianChannelId(minimal = true))
        assertEquals(EchoVaultApp.CHANNEL_GUARDIAN, EchoVaultApp.guardianChannelId(minimal = false))
        assertTrue(RecordingStartPolicy.defaultStealthEnabled("com.melonhu.echovault"))
        assertFalse(RecordingStartPolicy.defaultStealthEnabled("com.melonhu.echodebug"))
    }

    @Test
    fun blockedLegacyStartFallsBackToAnArmingPrompt() {
        var prompts = 0
        val result = RecordingStartPolicy.performBootStart(
            BootStartAction.START,
            { RecordingStartPolicy.tryStartForeground { throw IllegalStateException("start blocked") } },
            { prompts++ }
        )
        assertFalse(result)
        assertEquals(1, prompts)
        assertTrue(RecordingStartPolicy.performBootStart(BootStartAction.START, { true }, { prompts++ }))
        assertFalse(RecordingStartPolicy.performBootStart(BootStartAction.PROMPT, { error("boot start") }, { prompts++ }))
        assertEquals(2, prompts)
    }

    @Test
    fun foregroundReconciliationResumesOrPromptsWhenArmedAndStopped() {
        val policy = RecordingStartPolicy
        assertEquals(ForegroundGuardianAction.NONE, policy.decideForegroundGuardianAction(false, false, true))
        assertEquals(ForegroundGuardianAction.NONE, policy.decideForegroundGuardianAction(false, false, false))
        assertEquals(ForegroundGuardianAction.NONE, policy.decideForegroundGuardianAction(true, true, true))
        assertEquals(ForegroundGuardianAction.RESUME_SERVICE, policy.decideForegroundGuardianAction(true, false, true))
        assertEquals(
            ForegroundGuardianAction.REQUEST_MIC_PERMISSION,
            policy.decideForegroundGuardianAction(true, false, false)
        )
    }
}
