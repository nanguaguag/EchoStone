package com.melonhu.echovault.storage

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.File
import java.time.Duration

/**
 * V1 30-day rolling hot vault pruning skeleton (full DB integration in V1-10).
 */
internal class RetentionCleanerWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val manager = StorageTierManager.create(applicationContext)
        if (manager.currentTier() != StorageTier.CE_HOT_VAULT) {
            return Result.retry()
        }
        val paths = manager.resolveActivePaths()
        pruneExpiredAudioFiles(
            vaultAudioRoot = paths.audioOutputDir,
            nowEpochMs = System.currentTimeMillis(),
            maxAgeMs = Duration.ofDays(RETENTION_DAYS).toMillis()
        )
        return Result.success()
    }

    internal companion object {
        const val RETENTION_DAYS = 30L

        fun pruneExpiredAudioFiles(
            vaultAudioRoot: File,
            nowEpochMs: Long,
            maxAgeMs: Long
        ): Int {
            if (!vaultAudioRoot.exists()) return 0
            val cutoff = nowEpochMs - maxAgeMs
            var deletedCount = 0
            vaultAudioRoot.walkBottomUp()
                .filter { it.isFile && it.name.endsWith(".opus") && it.lastModified() < cutoff }
                .forEach { file ->
                    if (file.delete()) {
                        deletedCount++
                    }
                }
            return deletedCount
        }
    }
}
