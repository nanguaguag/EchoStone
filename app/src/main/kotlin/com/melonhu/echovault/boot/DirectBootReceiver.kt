package com.melonhu.echovault.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Application
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.core.ai.NightlyAiBatchWorker
import com.melonhu.echovault.core.sync.ColdArchiveWorker
import com.melonhu.echovault.storage.RetentionCleanerScheduler
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Direct-Boot-aware lifecycle receiver.
 * Uses DeviceProtectedStorageContext exclusively before USER_UNLOCKED.
 */
class DirectBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_USER_UNLOCKED
        ) return

        val app = context.applicationContext
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped() ||
            com.melonhu.echovault.crypto.DuressWipeManager.isDuressDecoyActive(app)
        ) {
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val storage = StorageTierManager.create(app)
                if (Application.getProcessName() == app.packageName) {
                    RetentionCleanerScheduler.scheduleDaily(app, storage)
                    NightlyAiBatchWorker.schedule(app, storage)
                    ColdArchiveWorker.schedule(app, storage)
                    return@launch
                }
                storage.ensureActiveTierDirectories()
                if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                    try {
                        runCatching { storage.prepareKeys(storage.currentTier()) }
                        val migrated = SegmentIndex.open(app, storage).use { it.migrateStaging() }
                        EchoRuntimeCoordinator.recordEvent("Storage", "Staged segments migrated=${migrated.size}")
                    } catch (_: Exception) {
                        EchoRuntimeCoordinator.recordEvent("Storage", "Segment index unavailable. Staging kept for retry.")
                    }
                }
                RecordingStartPolicy.tryStartGuardianAfterBoot(app)
            } finally {
                pending.finish()
            }
        }
    }
}
