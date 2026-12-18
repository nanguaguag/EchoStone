package com.echovault.xposed

/**
 * Pure, unit-testable policy for domestic ROM anti-kill protection and self-only
 * microphone privacy-indicator stealth (ADR-019).
 *
 * Red lines enforced here:
 * - Never blocks explicit Settings Force Stop, Uninstall, Clear Data, or App Upgrade.
 * - Allows closing/swiping away the main UI task/process while protecting `:guardian`.
 * - Never hides third-party apps' privacy dots or any camera/location indicator.
 * - Never suppresses SOS review or post-reboot arming prompt notifications.
 */
internal enum class KillDecision {
    ALLOW,
    PROTECT_GUARDIAN_ONLY,
    BLOCK_PACKAGE_FORCE_STOP
}

internal object AntiKillPolicy {
    const val PROTECTED_OOM_ADJ = 0

    // MIUI / HyperOS ProcessConfig background & recents cleanup policy IDs.
    private val PROTECTED_PROCESS_CONFIG_POLICIES = setOf(
        1,  // POLICY_ONE_KEY_CLEAN
        2,  // POLICY_FORCE_CLEAN
        3,  // POLICY_LOCK_SCREEN_CLEAN
        4,  // POLICY_GAME_CLEAN
        5,  // POLICY_OPTIMIZATION_CLEAN
        6,  // POLICY_GARBAGE_CLEAN
        7,  // POLICY_SWIPE_UP_CLEAN
        11, // POLICY_AUTO_POWER_KILL
        12, // POLICY_AUTO_THERMAL_KILL
        13, // POLICY_AUTO_IDLE_KILL
        14, // POLICY_AUTO_SLEEP_CLEAN
        15, // POLICY_AUTO_LOCK_OFF_CLEAN
        16, // POLICY_AUTO_SYSTEM_ABNORMAL_CLEAN
        17, // POLICY_AUTO_LOCK_OFF_CLEAN_BY_PRIORITY
        19, // POLICY_AUTO_THERMAL_KILL_ALL_LEVEL_1
        20, // POLICY_AUTO_THERMAL_KILL_ALL_LEVEL_2
        21, // POLICY_AUTO_IDLE_KILL_ALL
        22  // POLICY_AUTO_POWER_KILL_ALL
    )

    private val EXPLICIT_STOP_MARKERS = arrayOf(
        "uninstall",
        "pkg removed",
        "pkg_removed",
        "package removed",
        "removepackage",
        "clear data",
        "clear application user data",
        "clearapplicationuserdata",
        "install",
        "upgrade",
        "replace",
        "force stop",
        "force_stop",
        "forcestop",
        "user request",
        "settings",
        "app info",
        "disable",
        "suspend"
    )

    private val BACKGROUND_CLEAN_MARKERS = arrayOf(
        "swipeupclean",
        "swipeclean",
        "swipe_up",
        "swipe",
        "onekeyclean",
        "one_key",
        "lockscreenclean",
        "lock_screen",
        "lockoff",
        "autoclean",
        "auto_clean",
        "autokill",
        "autopower",
        "autoidle",
        "autosleep",
        "autothermal",
        "garbageclean",
        "gameclean",
        "optimizationclean",
        "smartpower",
        "powerkeeper",
        "millet",
        "greeze",
        "hans",
        "bg_clean",
        "background",
        "remove task",
        "removetask",
        "recent",
        "idle",
        "sleep",
        "clean",
        "cached",
        "empty",
        "trim",
        "abnormal",
        "forceclean"
    )

    // AOSP AppOpsManager microphone op codes only (excludes camera 26/101 and location 0/1).
    private val MICROPHONE_APP_OP_CODES = setOf(
        27,  // OP_RECORD_AUDIO
        100, // OP_PHONE_CALL_MICROPHONE
        102, // OP_RECORD_AUDIO_HOTWORD
        106, // OP_RECORD_AUDIO_OUTPUT
        120, // OP_RECEIVE_AMBIENT_TRIGGER_AUDIO
        121, // OP_RECORD_INCOMING_PHONE_AUDIO
        136  // OP_RECEIVE_EXPLICIT_USER_INTERACTION_AUDIO
    )

    private val MICROPHONE_APP_OP_NAMES = setOf(
        "android:record_audio",
        "android:phone_call_microphone",
        "android:record_audio_hotword",
        "android:record_audio_output",
        "android:receive_ambient_trigger_audio",
        "android:record_incoming_phone_audio",
        "android:receive_explicit_user_interaction_audio",
        "record_audio",
        "phone_call_microphone"
    )

    fun guardianProcessName(targetPackage: String): String = "$targetPackage:guardian"

    fun isGuardianProcess(processName: String?, targetPackage: String): Boolean =
        processName == guardianProcessName(targetPackage)

    fun isMainUiProcess(processName: String?, targetPackage: String): Boolean =
        processName == targetPackage

    fun isTargetPackageProcess(packageName: String?, processName: String?, targetPackage: String): Boolean =
        packageName == targetPackage ||
            processName == targetPackage ||
            (processName != null && processName.startsWith("$targetPackage:"))

    fun isExplicitUserForceStopOrUninstall(reason: String?): Boolean {
        val lower = reason?.lowercase() ?: return false
        return EXPLICIT_STOP_MARKERS.any { lower.contains(it) }
    }

    fun isBackgroundCleanReason(reason: String?): Boolean {
        val lower = reason?.lowercase() ?: return false
        if (isExplicitUserForceStopOrUninstall(lower)) return false
        return BACKGROUND_CLEAN_MARKERS.any { lower.contains(it) }
    }

    fun isProtectedProcessConfigPolicy(policy: Int): Boolean =
        policy in PROTECTED_PROCESS_CONFIG_POLICIES

    fun decideProcessKill(
        targetPackage: String,
        packageName: String?,
        processName: String?,
        reason: String?,
        isPackageWideForceStop: Boolean,
        antiKillProtected: Boolean,
        policyCode: Int? = null
    ): KillDecision {
        if (!antiKillProtected) return KillDecision.ALLOW
        if (!isTargetPackageProcess(packageName, processName, targetPackage)) return KillDecision.ALLOW
        if (isExplicitUserForceStopOrUninstall(reason)) return KillDecision.ALLOW

        val isBgClean = (policyCode != null && isProtectedProcessConfigPolicy(policyCode)) ||
            isBackgroundCleanReason(reason)

        if (isPackageWideForceStop) {
            return if (isBgClean) KillDecision.BLOCK_PACKAGE_FORCE_STOP else KillDecision.ALLOW
        }

        // Single-process kill / removeTask: allow closing main UI task, protect :guardian.
        return if (isGuardianProcess(processName, targetPackage)) {
            KillDecision.PROTECT_GUARDIAN_ONLY
        } else {
            KillDecision.ALLOW
        }
    }

    fun shouldBlockFreeze(
        targetPackage: String,
        packageName: String?,
        processName: String?,
        targetPid: Int,
        guardianPid: Int,
        antiKillProtected: Boolean
    ): Boolean {
        if (!antiKillProtected) return false
        if (guardianPid > 0 && targetPid == guardianPid) return true
        if (isGuardianProcess(processName, targetPackage)) return true
        if (isMainUiProcess(processName, targetPackage)) return false
        if (processName == null && targetPid > 0 && guardianPid > 0 && targetPid != guardianPid) return false
        return processName == null && packageName == targetPackage
    }

    fun filterFreezePids(pids: IntArray, guardianPid: Int, antiKillProtected: Boolean): IntArray? {
        if (!antiKillProtected || guardianPid <= 0) return null
        if (pids.none { it == guardianPid }) return null
        return pids.filter { it != guardianPid }.toIntArray()
    }

    fun filterFreezeUids(
        uids: IntArray,
        guardianUid: Int,
        guardianPid: Int,
        antiKillProtected: Boolean
    ): IntArray? {
        if (!antiKillProtected || guardianUid <= 0 || guardianPid <= 0) return null
        if (uids.none { it == guardianUid }) return null
        return uids.filter { it != guardianUid }.toIntArray()
    }

    fun shouldProtectOomAdj(
        targetPackage: String,
        processName: String?,
        currentAdj: Int,
        antiKillProtected: Boolean
    ): Boolean =
        antiKillProtected &&
            isGuardianProcess(processName, targetPackage) &&
            currentAdj > PROTECTED_OOM_ADJ

    fun isMicrophonePrivacyType(typeName: String?): Boolean {
        val upper = typeName?.uppercase() ?: return false
        return upper == "TYPE_MICROPHONE" || upper == "MICROPHONE"
    }

    fun isMicrophoneAppOp(opCode: Int?, opName: String?): Boolean =
        (opCode != null && opCode in MICROPHONE_APP_OP_CODES) ||
            (opName != null && opName.lowercase() in MICROPHONE_APP_OP_NAMES)

    fun shouldHidePrivacyItem(
        targetPackage: String,
        itemPackage: String?,
        privacyTypeName: String?,
        stealthEnabled: Boolean
    ): Boolean =
        stealthEnabled &&
            itemPackage == targetPackage &&
            isMicrophonePrivacyType(privacyTypeName)

    fun shouldHideMicAppOp(
        targetPackage: String,
        opPackage: String?,
        opCode: Int?,
        opName: String?,
        stealthEnabled: Boolean
    ): Boolean =
        stealthEnabled &&
            opPackage == targetPackage &&
            isMicrophoneAppOp(opCode, opName)

    private val GUARDIAN_NOTIFICATION_CHANNELS = setOf(
        "echovault_guardian",
        "echovault_guardian_minimal"
    )

    fun shouldHideGuardianNotification(
        targetPackage: String,
        packageName: String?,
        channelId: String?,
        hideNotificationEnabled: Boolean
    ): Boolean =
        hideNotificationEnabled &&
            packageName == targetPackage &&
            channelId in GUARDIAN_NOTIFICATION_CHANNELS
}
