package com.echovault.xposed

import com.melonhu.echovault.xposed.BuildConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AntiKillPolicyTest {
    private val pkg = "com.melonhu.echovault"
    private val guardianProc = "com.melonhu.echovault:guardian"
    private val otherPkg = "com.tencent.mm"

    @Test
    fun allowsMainUiTaskCloseWhileProtectingGuardianAndBlockingSwipeForceStop() {
        // 1. UI removeTask / main process kill is ALLOWED so Recents card closes cleanly.
        assertEquals(
            KillDecision.ALLOW,
            AntiKillPolicy.decideProcessKill(
                targetPackage = pkg,
                packageName = pkg,
                processName = pkg,
                reason = "SwipeUpClean",
                isPackageWideForceStop = false,
                antiKillProtected = true
            )
        )

        // 2. Single-process kill targeting :guardian is BLOCKED (PROTECT_GUARDIAN_ONLY).
        for (reason in listOf("SwipeUpClean", "LockScreenClean", "OneKeyClean", "AutoClean", "SmartPower", "Millet")) {
            assertEquals(
                reason,
                KillDecision.PROTECT_GUARDIAN_ONLY,
                AntiKillPolicy.decideProcessKill(
                    targetPackage = pkg,
                    packageName = pkg,
                    processName = guardianProc,
                    reason = reason,
                    isPackageWideForceStop = false,
                    antiKillProtected = true
                )
            )
        }

        // 3. Package-wide forceStop from MIUI/HyperOS background cleaners is BLOCKED so :guardian survives.
        for (reason in listOf("SwipeUpClean", "LockScreenClean", "OneKeyClean", "AutoClean", "AutoIdleKill")) {
            assertEquals(
                reason,
                KillDecision.BLOCK_PACKAGE_FORCE_STOP,
                AntiKillPolicy.decideProcessKill(
                    targetPackage = pkg,
                    packageName = pkg,
                    processName = null,
                    reason = reason,
                    isPackageWideForceStop = true,
                    antiKillProtected = true
                )
            )
        }

        // 4. MIUI ProcessConfig policy codes (7=SwipeUpClean, 3=LockScreenClean, 1=OneKeyClean) also protect.
        assertEquals(
            KillDecision.BLOCK_PACKAGE_FORCE_STOP,
            AntiKillPolicy.decideProcessKill(
                targetPackage = pkg,
                packageName = pkg,
                processName = null,
                reason = null,
                isPackageWideForceStop = true,
                antiKillProtected = true,
                policyCode = 7
            )
        )
    }

    @Test
    fun neverBlocksExplicitUserForceStopUninstallOrWhenGuardianIsDisarmed() {
        for (reason in listOf(
            "force stop from settings",
            "uninstall pkg",
            "pkg removed",
            "clear application user data",
            "clearApplicationUserData",
            "forceStop",
            "force_stop",
            "pkg_removed",
            "removePackage",
            "upgrade package",
            "user request",
            "from pid 4123" // Direct Settings App Info forceStopPackage without cleaner reason
        )) {
            assertEquals(
                reason,
                KillDecision.ALLOW,
                AntiKillPolicy.decideProcessKill(
                    targetPackage = pkg,
                    packageName = pkg,
                    processName = null,
                    reason = reason,
                    isPackageWideForceStop = true,
                    antiKillProtected = true
                )
            )
        }

        // Explicit user disable of Guardian inside App -> antiKillProtected = false -> ALLOW all.
        assertEquals(
            KillDecision.ALLOW,
            AntiKillPolicy.decideProcessKill(
                targetPackage = pkg,
                packageName = pkg,
                processName = guardianProc,
                reason = "SwipeUpClean",
                isPackageWideForceStop = false,
                antiKillProtected = false
            )
        )
        assertEquals(
            KillDecision.ALLOW,
            AntiKillPolicy.decideProcessKill(
                targetPackage = pkg,
                packageName = pkg,
                processName = null,
                reason = "SwipeUpClean",
                isPackageWideForceStop = true,
                antiKillProtected = false
            )
        )

        // Third-party packages are never protected.
        assertEquals(
            KillDecision.ALLOW,
            AntiKillPolicy.decideProcessKill(
                targetPackage = pkg,
                packageName = otherPkg,
                processName = otherPkg,
                reason = "SwipeUpClean",
                isPackageWideForceStop = true,
                antiKillProtected = true
            )
        )
    }

    @Test
    fun freezerAndOomAdjProtectOnlyGuardianWhenArmed() {
        // Freeze checks: :guardian blocked, main UI process allowed, package-wide freeze blocked.
        assertTrue(AntiKillPolicy.shouldBlockFreeze(pkg, pkg, guardianProc, 2222, 2222, true))
        assertTrue(AntiKillPolicy.shouldBlockFreeze(pkg, null, null, 2222, 2222, true))
        assertTrue(AntiKillPolicy.shouldBlockFreeze(pkg, pkg, null, -1, 2222, true))
        assertFalse(AntiKillPolicy.shouldBlockFreeze(pkg, pkg, null, 1111, 2222, true))
        assertFalse(AntiKillPolicy.shouldBlockFreeze(pkg, pkg, pkg, 1111, 2222, true))
        assertFalse(AntiKillPolicy.shouldBlockFreeze(pkg, pkg, guardianProc, 2222, 2222, false))
        assertFalse(AntiKillPolicy.shouldBlockFreeze(pkg, otherPkg, otherPkg, 3333, 2222, true))

        // PID array filter strips ONLY guardianPid.
        assertArrayEquals(
            intArrayOf(1111, 3333),
            AntiKillPolicy.filterFreezePids(intArrayOf(1111, 2222, 3333), 2222, true)
        )
        assertNull(AntiKillPolicy.filterFreezePids(intArrayOf(1111, 3333), 2222, true))
        assertNull(AntiKillPolicy.filterFreezePids(intArrayOf(1111, 2222), 2222, false))

        // UID array filter strips ONLY guardianUid while :guardian is alive.
        assertArrayEquals(
            intArrayOf(10200),
            AntiKillPolicy.filterFreezeUids(intArrayOf(10150, 10200), 10150, 2222, true)
        )
        assertNull(AntiKillPolicy.filterFreezeUids(intArrayOf(10150), 10150, -1, true))

        // OomAdjuster clamps :guardian adj > 0 only when protected.
        assertTrue(AntiKillPolicy.shouldProtectOomAdj(pkg, guardianProc, 200, true))
        assertTrue(AntiKillPolicy.shouldProtectOomAdj(pkg, guardianProc, 900, true))
        assertFalse(AntiKillPolicy.shouldProtectOomAdj(pkg, guardianProc, 0, true))
        assertFalse(AntiKillPolicy.shouldProtectOomAdj(pkg, guardianProc, -900, true))
        assertFalse(AntiKillPolicy.shouldProtectOomAdj(pkg, pkg, 900, true))
        assertFalse(AntiKillPolicy.shouldProtectOomAdj(pkg, guardianProc, 900, false))
    }

    @Test
    fun privacyStealthFiltersOnlyOwnMicrophoneIndicatorsAndPreservesThirdPartyAndCameraLocation() {
        // Own microphone hidden only when stealthEnabled = true.
        assertTrue(AntiKillPolicy.shouldHidePrivacyItem(pkg, pkg, "TYPE_MICROPHONE", true))
        assertTrue(AntiKillPolicy.shouldHidePrivacyItem(pkg, pkg, "MICROPHONE", true))
        assertFalse(AntiKillPolicy.shouldHidePrivacyItem(pkg, pkg, "TYPE_MICROPHONE", false))

        assertTrue(AntiKillPolicy.shouldHideMicAppOp(pkg, pkg, 27, null, true))
        assertTrue(AntiKillPolicy.shouldHideMicAppOp(pkg, pkg, 100, null, true))
        assertTrue(AntiKillPolicy.shouldHideMicAppOp(pkg, pkg, null, "android:record_audio", true))
        assertFalse(AntiKillPolicy.shouldHideMicAppOp(pkg, pkg, 27, null, false))

        // Camera and location NEVER hidden even for own package.
        assertFalse(AntiKillPolicy.shouldHidePrivacyItem(pkg, pkg, "TYPE_CAMERA", true))
        assertFalse(AntiKillPolicy.shouldHidePrivacyItem(pkg, pkg, "TYPE_LOCATION", true))
        assertFalse(AntiKillPolicy.shouldHideMicAppOp(pkg, pkg, 26, "android:camera", true))
        assertFalse(AntiKillPolicy.shouldHideMicAppOp(pkg, pkg, 1, "android:fine_location", true))

        // Third-party apps' microphone indicators NEVER hidden.
        assertFalse(AntiKillPolicy.shouldHidePrivacyItem(pkg, otherPkg, "TYPE_MICROPHONE", true))
        assertFalse(AntiKillPolicy.shouldHideMicAppOp(pkg, otherPkg, 27, "android:record_audio", true))
    }

    @Test
    fun systemServerHelpersReturnArrayListAndPreferTargetIdentityAndRethrowVmErrors() {
        val listRet = SystemServerHook.safeReturnForReturnType(java.util.ArrayList::class.java)
        assertTrue(listRet is java.util.ArrayList<*>)

        val identity = SystemServerHook.extractTargetIdentity(listOf("com.android.systemui", BuildConfig.TARGET_PACKAGE))
        assertEquals(BuildConfig.TARGET_PACKAGE, identity.first)

        val vmBomber = object {
            @Suppress("unused")
            fun boom() {
                throw OutOfMemoryError("simulated OOM")
            }
        }
        assertThrows(OutOfMemoryError::class.java) {
            XposedReflect.callNoArgMethodOrNull(vmBomber, "boom")
        }
    }

    @Test
    fun hideGuardianNotificationTargetsOnlyOwnGuardianChannels() {
        assertTrue(AntiKillPolicy.shouldHideGuardianNotification(pkg, pkg, "echovault_guardian", true))
        assertTrue(AntiKillPolicy.shouldHideGuardianNotification(pkg, pkg, "echovault_guardian_minimal", true))
        assertFalse(AntiKillPolicy.shouldHideGuardianNotification(pkg, pkg, "echovault_guardian", false))
        assertFalse(AntiKillPolicy.shouldHideGuardianNotification(pkg, pkg, "echovault_boot_prompt", true))
        assertFalse(AntiKillPolicy.shouldHideGuardianNotification(pkg, pkg, "echovault_ai_progress", true))
        assertFalse(AntiKillPolicy.shouldHideGuardianNotification(pkg, pkg, null, true))
        assertFalse(AntiKillPolicy.shouldHideGuardianNotification(pkg, otherPkg, "echovault_guardian", true))
    }
}
