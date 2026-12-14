package com.melonhu.echovault.storage

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.concurrent.TimeUnit

internal object RetentionCleanerScheduler {
    const val UNIQUE_WORK_NAME = "echovault-retention"

    // WorkManager does not support device-protected storage or Direct Boot execution.
    fun scheduleDaily(context: Context, storage: StorageTierManager) {
        if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return
        val daily = PeriodicWorkRequestBuilder<RetentionCleanerWorker>(24, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, daily)
    }
}

/** Only verified remote copies permit hot payload eviction. */
internal class RetentionCleanerWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val storage = StorageTierManager.create(applicationContext)
        if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return@withContext Result.retry()
        try {
            SqlcipherSegmentStore(applicationContext, storage).use { store ->
                RetentionCleaner(storage.ceAudioRoot(), store, storage).prune()
            }
            Result.success()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: SQLiteException) {
            Result.retry()
        }
    }
}

/**
 * A same-directory rename hides the payload before SQLite commits the deletion.
 * The tombstone can be restored after rollback or removed after a successful commit.
 */
internal class RetentionCleaner(
    private val audioRoot: File,
    private val store: SegmentStore,
    private val storage: StorageTierManager,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private fun locked(block: () -> Unit) {
        storage.withPublicationLock(block)
    }

    fun prune() {
        val now = clockMs()
        val age = Duration.ofDays(30).toMillis()
        val cutoff = now - age
        locked(::recoverTombstones)
        for (record in store.queryExpired(cutoff)) {
            if (record.flags and SegmentRecord.RETENTION_PROTECTED != 0) continue
            val path = File(audioRoot, record.relativePath)
            val day = requireNotNull(path.parentFile)
            if (!dateBucket.matches(day.name)) continue
            val tombstone = File(day, ".purge-${record.id}-${path.name}")
            locked {
                val deleted = store.evictIfVerified(record.id, cutoff) {
                    if (Files.exists(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                        if (!Files.isRegularFile(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                            throw IOException("Invalid segment payload")
                        }
                        Files.move(path.toPath(), tombstone.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    }
                }
                if (deleted) Files.deleteIfExists(tombstone.toPath())
                removeEmptyDay(day)
            }
        }

    }

    private fun recoverTombstones() {
        for (day in dayDirectories(audioRoot)) {
            for (file in day.listFiles().orEmpty()) {
                val match = tombstoneName.matchEntire(file.name) ?: continue
                val id = match.groupValues[1].toLongOrNull() ?: continue
                val original = File(day, match.groupValues[2])
                val record = store.findById(id)
                if (record == null || store.isEvicted(record.segmentUuid)) {
                    Files.deleteIfExists(file.toPath())
                } else if (record.relativePath == "${day.name}/${original.name}" && !original.exists()) {
                    Files.move(file.toPath(), original.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
            }
        }
    }

    companion object {
        private val tombstoneName = Regex("""\.purge-(\d+)-([^/]+\.opus(?:\.enc)?)""")
    }
}

private val dateBucket = Regex("""\d{4}-\d{2}-\d{2}""")

private fun dayDirectories(root: File): List<File> = root.listFiles { entry ->
    dateBucket.matches(entry.name) && Files.isDirectory(entry.toPath(), LinkOption.NOFOLLOW_LINKS)
}.orEmpty().toList()

private fun removeEmptyDay(day: File) {
    try {
        Files.deleteIfExists(day.toPath())
    } catch (_: DirectoryNotEmptyException) {
        // Published or protected files still occupy this bucket.
    }
}
