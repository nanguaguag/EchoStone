package com.melonhu.echovault.boot

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
    private const val BOOT_PROMPT_NOTIFICATION_ID = 2001

    fun isGuardianArmedInDePrefs(context: Context): Boolean =
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GUARDIAN_ARMED, false)
            .also(EchoRuntimeCoordinator::setGuardianArmed)

    fun setGuardianArmedInDePrefs(context: Context, armed: Boolean): Boolean {
        val saved = context.createDeviceProtectedStorageContext()
            .getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GUARDIAN_ARMED, armed)
            .commit()
        if (saved) EchoRuntimeCoordinator.setGuardianArmed(armed)
        return saved
    }

    fun decideBootStartAction(sdkInt: Int, guardianArmed: Boolean, alreadyRunning: Boolean): BootStartAction =
        when {
            !guardianArmed || alreadyRunning -> BootStartAction.SKIP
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
            Build.VERSION.SDK_INT,
            isGuardianArmedInDePrefs(context),
            EchoRuntimeCoordinator.serviceRunning.value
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
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(context.getString(R.string.boot_prompt_title))
            .setContentText(context.getString(R.string.boot_prompt_text))
            .setContentIntent(armingPendingIntent(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(BOOT_PROMPT_NOTIFICATION_ID, notification)
    }
}
