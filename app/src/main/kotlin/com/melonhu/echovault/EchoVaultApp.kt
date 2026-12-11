package com.melonhu.echovault

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.melonhu.echovault.storage.StorageTierManager

class EchoVaultApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
    }

    companion object {
        const val CHANNEL_GUARDIAN = "echovault_guardian"
        const val CHANNEL_BOOT_PROMPT = "echovault_boot_prompt"

        fun ensureNotificationChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val guardianChannel = NotificationChannel(
                CHANNEL_GUARDIAN,
                context.getString(R.string.channel_guardian_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_guardian_desc)
                setShowBadge(false)
            }
            val bootChannel = NotificationChannel(
                CHANNEL_BOOT_PROMPT,
                context.getString(R.string.channel_boot_prompt_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_boot_prompt_desc)
            }
            nm.createNotificationChannel(guardianChannel)
            nm.createNotificationChannel(bootChannel)

            // Pre-create DE directories safely without touching CE when locked.
            StorageTierManager.create(context).ensureActiveTierDirectories()
        }
    }
}
