package com.melonhu.echovault

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.melonhu.echovault.boot.DirectBootReceiver
import com.melonhu.echovault.core.ai.NightlyAiBatchWorker
import com.melonhu.echovault.core.sync.ColdArchiveWorker
import com.melonhu.echovault.storage.RetentionCleanerScheduler
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.storage.StorageTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class EchoVaultApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val guardian = getProcessName() == "$packageName:guardian"
        if (!guardian && getProcessName() != packageName) return
        ensureNotificationChannels(this)
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressDecoyActive(this)) {
            com.melonhu.echovault.crypto.DuressWipeManager.tripDuress()
            return
        }
        ContextCompat.registerReceiver(
            this,
            DirectBootReceiver(),
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (guardian) {
            com.melonhu.echovault.sos.SosCoordinator.attach(this)
            return
        }
        com.melonhu.echovault.ipc.LsposedServiceBridge.register(this)
        CoroutineScope(Dispatchers.IO).launch {
            val storage = StorageTierManager.create(this@EchoVaultApp)
            if (storage.currentTier() == StorageTier.CE_HOT_VAULT) {
                runCatching { storage.prepareKeys(StorageTier.CE_HOT_VAULT) }
            }
            RetentionCleanerScheduler.scheduleDaily(this@EchoVaultApp, storage)
            NightlyAiBatchWorker.schedule(this@EchoVaultApp, storage)
            ColdArchiveWorker.schedule(this@EchoVaultApp, storage)
        }
    }

    companion object {
        const val CHANNEL_GUARDIAN = "echovault_guardian"
        const val CHANNEL_GUARDIAN_MINIMAL = "echovault_guardian_minimal"
        const val CHANNEL_BOOT_PROMPT = "echovault_boot_prompt"
        const val CHANNEL_AI_PROGRESS = "echovault_ai_progress"
        const val EXTRA_HIDE_GUARDIAN_NOTIFICATION = "echovault_hide_guardian_notification"

        fun guardianChannelId(minimal: Boolean): String =
            if (minimal) CHANNEL_GUARDIAN_MINIMAL else CHANNEL_GUARDIAN

        fun ensureNotificationChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val guardianChannel = NotificationChannel(
                CHANNEL_GUARDIAN,
                context.getString(R.string.channel_guardian_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_guardian_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            val minimalGuardianChannel = NotificationChannel(
                CHANNEL_GUARDIAN_MINIMAL,
                context.getString(R.string.channel_guardian_minimal_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = context.getString(R.string.channel_guardian_minimal_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            val bootChannel = NotificationChannel(
                CHANNEL_BOOT_PROMPT,
                context.getString(R.string.channel_boot_prompt_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_boot_prompt_desc)
            }
            val aiProgressChannel = NotificationChannel(
                CHANNEL_AI_PROGRESS,
                context.getString(R.string.channel_ai_progress_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_ai_progress_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(guardianChannel)
            nm.createNotificationChannel(minimalGuardianChannel)
            nm.createNotificationChannel(bootChannel)
            nm.createNotificationChannel(aiProgressChannel)
        }
    }
}
