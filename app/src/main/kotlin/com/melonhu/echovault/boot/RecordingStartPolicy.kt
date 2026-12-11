package com.melonhu.echovault.boot

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.service.EchoKeepAliveService
import com.melonhu.echovault.ui.MainActivity

internal object RecordingStartPolicy {

    private const val TAG = "RecordingStartPolicy"
    private const val DE_PREFS_NAME = "echovault_de_boot_prefs"
    private const val KEY_GUARDIAN_ARMED = "guardian_armed"
    private const val BOOT_PROMPT_NOTIFICATION_ID = 2001

    fun isGuardianArmedInDePrefs(context: Context): Boolean {
        val deContext = context.createDeviceProtectedStorageContext()
        val prefs = deContext.getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_GUARDIAN_ARMED, false)
    }

    fun setGuardianArmedInDePrefs(context: Context, armed: Boolean) {
        val deContext = context.createDeviceProtectedStorageContext()
        deContext.getSharedPreferences(DE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GUARDIAN_ARMED, armed)
            .apply()
    }

    fun tryStartGuardianAfterBoot(context: Context): Boolean {
        if (!isGuardianArmedInDePrefs(context)) {
            EchoRuntimeCoordinator.recordEvent("Boot", "Guardian disarmed in DE config; skipping start")
            return false
        }

        val serviceIntent = Intent(context, EchoKeepAliveService::class.java)
        return try {
            ContextCompat.startForegroundService(context, serviceIntent)
            EchoRuntimeCoordinator.recordEvent("Boot", "Ambient Guardian started post-boot")
            true
        } catch (ex: Throwable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ex is ForegroundServiceStartNotAllowedException
            ) {
                Log.w(TAG, "OS boot policy blocked direct microphone FGS start; posting action prompt")
                EchoRuntimeCoordinator.recordEvent(
                    "Boot",
                    "Android 14+ deferred mic FGS at boot; posted arming prompt"
                )
                postBootArmingPrompt(context)
                false
            } else {
                Log.e(TAG, "Failed to start guardian service post-boot", ex)
                EchoRuntimeCoordinator.recordEvent("Boot", "Service start error: ${ex.javaClass.simpleName}")
                false
            }
        }
    }

    private fun postBootArmingPrompt(context: Context) {
        EchoVaultApp.ensureNotificationChannels(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, EchoVaultApp.CHANNEL_BOOT_PROMPT)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("EchoVault Ready to Arm")
            .setContentText("Tap to resume 24h Ambient Guardian after reboot")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        val nm = context.getSystemService(NotificationManager::class.java)
        nm?.notify(BOOT_PROMPT_NOTIFICATION_ID, notification)
    }
}
