package com.melonhu.echovault.boot

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.melonhu.echovault.BuildConfig
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.service.EchoKeepAliveService
import com.melonhu.echovault.ui.GuardianArmActivity

internal enum class BootStartAction {
    SKIP,
    START,
    PROMPT
}

internal enum class ForegroundGuardianAction {
    NONE,
    RESUME_SERVICE,
    REQUEST_MIC_PERMISSION
}

internal object RecordingStartPolicy {
    private const val DE_PREFS_NAME = "echovault_de_boot_prefs"
    private const val KEY_GUARDIAN_ARMED = "guardian_armed"
    private const val KEY_MINIMAL_NOTIFICATION = "minimal_notification"
    private const val KEY_HIDE_NOTIFICATION = "hide_guardian_notification"
    private const val KEY_SPEAKER_ANTI_POLLUTION = "speaker_anti_pollution"
    private const val HOTWORD = "prefer_hotword_source"
    @Volatile var sourceRevision = 0L
        private set

    fun bumpSourceRevision() { sourceRevision++ }

    fun preferHotword(context: Context) = dePrefs(context).getBoolean(HOTWORD, false)

    fun allowHotword(context: Context) = preferHotword(context) && !isStealthModeInDePrefs(context) &&
        !isMinimalNotificationInDePrefs(context) &&
        !isHideNotificationInDePrefs(context) &&
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    fun setPreferHotword(context: Context, enabled: Boolean) =
        dePrefs(context).edit().putBoolean(HOTWORD, enabled).commit().also { if (it) sourceRevision++ }

    private const val KEY_STEALTH_MODE = "stealth_mode"
    private const val BOOT_PROMPT_NOTIFICATION_ID = 2001
    internal const val PERM_START_FGS_FROM_BACKGROUND =
        "android.permission.START_FOREGROUND_SERVICES_FROM_BACKGROUND"
    private const val PRODUCTION_PACKAGE_ID = "com.melonhu.echovault"

    private fun dePrefs(context: Context) =
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)

    fun isGuardianArmedInDePrefs(context: Context): Boolean =
        dePrefs(context)
            .getBoolean(KEY_GUARDIAN_ARMED, false)
            .also(EchoRuntimeCoordinator::setGuardianArmed)

    fun setGuardianArmedInDePrefs(context: Context, armed: Boolean): Boolean {
        val saved = dePrefs(context)
            .edit()
            .putBoolean(KEY_GUARDIAN_ARMED, armed)
            .commit()
        if (saved) EchoRuntimeCoordinator.setGuardianArmed(armed)
        return saved
    }

    fun isMinimalNotificationInDePrefs(context: Context): Boolean =
        dePrefs(context).getBoolean(KEY_MINIMAL_NOTIFICATION, true)

    fun setMinimalNotificationInDePrefs(context: Context, minimal: Boolean): Boolean =
        dePrefs(context)
            .edit()
            .putBoolean(KEY_MINIMAL_NOTIFICATION, minimal)
            .commit().also { if (it) sourceRevision++ }

    fun isHideNotificationInDePrefs(context: Context): Boolean =
        dePrefs(context).getBoolean(KEY_HIDE_NOTIFICATION, false)

    fun setHideNotificationInDePrefs(context: Context, hidden: Boolean): Boolean =
        dePrefs(context)
            .edit()
            .putBoolean(KEY_HIDE_NOTIFICATION, hidden)
            .commit().also { if (it) sourceRevision++ }

    fun defaultStealthEnabled(applicationId: String = BuildConfig.APPLICATION_ID): Boolean =
        applicationId == PRODUCTION_PACKAGE_ID

    fun isStealthModeInDePrefs(context: Context): Boolean =
        dePrefs(context).getBoolean(KEY_STEALTH_MODE, defaultStealthEnabled())

    fun setSpeakerAntiPollutionInDePrefs(context: Context, enabled: Boolean): Boolean =
        dePrefs(context).edit().putBoolean(KEY_SPEAKER_ANTI_POLLUTION, enabled).commit()

    fun isSpeakerAntiPollutionInDePrefs(context: Context): Boolean =
        dePrefs(context).getBoolean(KEY_SPEAKER_ANTI_POLLUTION, true)

    fun setStealthModeInDePrefs(context: Context, enabled: Boolean): Boolean =
        dePrefs(context)
            .edit()
            .putBoolean(KEY_STEALTH_MODE, enabled)
            .commit().also { if (it) sourceRevision++ }

    fun hasPrivilegedBackgroundFgsGrant(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERM_START_FGS_FROM_BACKGROUND) ==
            PackageManager.PERMISSION_GRANTED

    fun decideBootStartAction(
        sdkInt: Int,
        guardianArmed: Boolean,
        alreadyRunning: Boolean,
        hasPrivilegedBackgroundStart: Boolean = false
    ): BootStartAction =
        when {
            !guardianArmed || alreadyRunning -> BootStartAction.SKIP
            hasPrivilegedBackgroundStart -> BootStartAction.START
            sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> BootStartAction.PROMPT
            else -> BootStartAction.START
        }

    fun decideForegroundGuardianAction(
        guardianArmed: Boolean,
        serviceRunning: Boolean,
        hasMicPermission: Boolean
    ): ForegroundGuardianAction = when {
        !guardianArmed || serviceRunning -> ForegroundGuardianAction.NONE
        hasMicPermission -> ForegroundGuardianAction.RESUME_SERVICE
        else -> ForegroundGuardianAction.REQUEST_MIC_PERMISSION
    }

    fun tryStartGuardianAfterBoot(context: Context): Boolean {
        val action = decideBootStartAction(
            sdkInt = Build.VERSION.SDK_INT,
            guardianArmed = isGuardianArmedInDePrefs(context),
            alreadyRunning = EchoRuntimeCoordinator.serviceRunning.value,
            hasPrivilegedBackgroundStart = hasPrivilegedBackgroundFgsGrant(context)
        )
        return performBootStart(action, { startGuardian(context) }, {
            postBootArmingPrompt(context)
            EchoRuntimeCoordinator.recordEvent("Boot", "Microphone start deferred until user action")
        })
    }

    fun performBootStart(action: BootStartAction, start: () -> Boolean, prompt: () -> Unit): Boolean {
        if (action == BootStartAction.SKIP) return false
        if (action == BootStartAction.START && start()) return true
        prompt()
        return false
    }

    fun startGuardian(context: Context): Boolean = tryStartForeground {
        ContextCompat.startForegroundService(context, Intent(context, EchoKeepAliveService::class.java))
    }

    fun tryStartForeground(start: () -> Unit): Boolean = try {
        start()
        true
    } catch (_: IllegalStateException) {
        // Includes ForegroundServiceStartNotAllowedException on API 31+.
        false
    } catch (_: SecurityException) {
        false
    }

    fun armingIntent(context: Context): Intent =
        Intent(context, GuardianArmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun armingPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(context, 0, armingIntent(context), PendingIntent.FLAG_IMMUTABLE)

    fun postBootArmingPrompt(context: Context) {
        EchoVaultApp.ensureNotificationChannels(context)
        val notification = NotificationCompat.Builder(context, EchoVaultApp.CHANNEL_BOOT_PROMPT)
            .setSmallIcon(R.drawable.ic_qs_echostone)
            .setContentTitle(context.getString(R.string.boot_prompt_title))
            .setContentText(context.getString(R.string.boot_prompt_text))
            .setContentIntent(armingPendingIntent(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(BOOT_PROMPT_NOTIFICATION_ID, notification)
    }
}
