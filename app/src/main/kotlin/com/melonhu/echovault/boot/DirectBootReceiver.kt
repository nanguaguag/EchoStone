package com.melonhu.echovault.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.storage.StorageTierManager

/**
 * Direct-Boot-aware lifecycle receiver.
 * Uses DeviceProtectedStorageContext exclusively before USER_UNLOCKED.
 */
class DirectBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        EchoVaultApp.ensureNotificationChannels(context)
        val storage = StorageTierManager.create(context)
        storage.ensureActiveTierDirectories()

        when (action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                EchoRuntimeCoordinator.recordEvent("Boot", "LOCKED_BOOT_COMPLETED (DE tier active)")
                RecordingStartPolicy.tryStartGuardianAfterBoot(context)
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                EchoRuntimeCoordinator.recordEvent("Boot", "BOOT_COMPLETED received")
                if (!EchoRuntimeCoordinator.serviceRunning.value) {
                    RecordingStartPolicy.tryStartGuardianAfterBoot(context)
                }
            }

            Intent.ACTION_USER_UNLOCKED -> {
                val migrated = storage.migrateDeStagingToCeIfUnlocked()
                EchoRuntimeCoordinator.recordEvent(
                    "Storage",
                    "USER_UNLOCKED: CE vault ready (migrated=$migrated)"
                )
            }
        }
    }
}
