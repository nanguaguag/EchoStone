package com.melonhu.echovault.core

import android.content.Context
import android.os.SystemClock
import com.melonhu.echovault.BuildConfig
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager

/** Latest aggregate observations only. No paths, IDs, search terms or content. I/O worker only. */
internal object VerificationMetrics {
    fun now() = SystemClock.elapsedRealtime()

    fun record(context: Context, metric: String, value: Long, additional: Pair<String, Long>? = null) {
        if (!BuildConfig.DEBUG || value < 0) return
        runCatching {
            if (StorageTierManager.create(context).currentTier() == StorageTier.CE_HOT_VAULT) {
                val guardian = android.app.Application.getProcessName() == "${context.packageName}:guardian"
                val name = if (guardian) "guardian_metrics" else "v2_metrics"
                context.getSharedPreferences(name, Context.MODE_PRIVATE)
                    .edit().putLong(metric, value).also { edit ->
                        additional?.let { edit.putLong(it.first, it.second) }
                    }.apply()
            }
        }
    }
}
