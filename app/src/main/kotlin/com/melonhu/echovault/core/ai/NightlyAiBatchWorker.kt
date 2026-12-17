package com.melonhu.echovault.core.ai

import com.melonhu.echovault.core.VerificationMetrics
import com.melonhu.echovault.crypto.DuressWipeManager
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZonedDateTime
import java.time.Duration
import java.util.concurrent.TimeUnit

internal class NightlyAiBatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        if (DuressWipeManager.isDuressTripped()) return@withContext Result.failure()
        val storage = StorageTierManager.create(context)
        fun allowed() = !isStopped && !DuressWipeManager.isDuressTripped() && AiBatchPolicy.eligible(context)
        if (!allowed()) return@withContext Result.retry()
        OfflineAiPipelineLock.mutex.withLock {
            if (!allowed()) return@withLock Result.retry()
            try {
            val start = VerificationMetrics.now()
            var processedMs = 0L
            val models = ModelManager(storage)
            val engine = SenseVoiceAsrEngine(context, storage)
            SqlcipherSegmentStore(context, storage).use { store ->
                engine.withBatchSession {
                if (models.installed(ModelManager.camp)) {
                    val windowPrefs = context.getSharedPreferences("enroll_windows", 0)
                    for ((uuid, relative) in store.speakers.pending()) {
                        if (!allowed()) return@withBatchSession Result.retry()
                        val file = File(storage.ceAudioRoot(), relative)
                        if (!file.isFile) continue
                        val parts = windowPrefs.getString(uuid, null)?.split(':')
                        val startMs = parts?.getOrNull(0)?.toLongOrNull() ?: 0L
                        val endMs = parts?.getOrNull(1)?.toLongOrNull() ?: 0L
                        val sample = try {
                            engine.enroll(file, startMs, endMs)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            continue
                        }
                        try {
                            if (!allowed()) return@withBatchSession Result.retry()
                            store.speakers.complete(uuid, sample)
                            windowPrefs.edit().remove(uuid).apply()
                        } catch (_: IllegalArgumentException) {
                            store.speakers.dropQueued(uuid)
                            windowPrefs.edit().remove(uuid).apply()
                        } finally {
                            sample.fill(0f)
                        }
                    }
                }
                if (models.installed(ModelManager.camp) && allowed()) {
                    try {
                        AudioPrivacyRedactor(context, storage, store, engine).run(::allowed)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Leave incomplete redactions eligible for the next constrained batch.
                    }
                }
                if (models.installed(ModelManager.ced) && models.installed(ModelManager.labels)) {
                    val phrase = context.getSharedPreferences("kws", 0).getString("phrase", "").orEmpty()
                    val blockedHealthUuids = mutableSetOf<String>()
                    var healthPasses = 0
                    while (allowed() && healthPasses < 16) {
                        val batch = store.pendingHealth().filterNot { it.segmentUuid in blockedHealthUuids }
                        if (batch.isEmpty()) break
                        healthPasses++
                        for (row in batch) {
                            if (!allowed()) return@withBatchSession Result.retry()
                            val file = File(storage.ceAudioRoot(), row.relativePath)
                            if (!file.isFile || file.length() != row.sizeBytes) {
                                store.health.skipCorrupt(row.segmentUuid)
                                continue
                            }
                            try {
                                val hour = java.time.Instant.ofEpochMilli(row.startEpochMs)
                                    .atZone(java.time.ZoneId.systemDefault()).hour
                                val sleep = (row.flags and com.melonhu.echovault.storage.SegmentRecord.FLAG_SLEEP != 0) ||
                                    hour >= 22 || hour < 7
                                val result = engine.health(file, sleep, phrase)
                                if (!allowed()) return@withBatchSession Result.retry()
                                store.health.commit(row.segmentUuid, result)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: CorruptAudioException) {
                                if (allowed()) store.health.skipCorrupt(row.segmentUuid)
                            } catch (_: Exception) {
                                // Isolate transient failures so one segment cannot loop or block remaining segments.
                                blockedHealthUuids.add(row.segmentUuid)
                            }
                        }
                    }
                }
                val blockedAsrIds = mutableSetOf<Long>()
                var asrFailed = false
                if (allowed() && models.installed(ModelManager.sense) && models.installed(ModelManager.tokens)) {
                    try {
                        models.verified(ModelManager.sense)
                        models.verified(ModelManager.tokens)
                        while (allowed()) {
                            val batch = store.pendingAsr().filterNot { it.id in blockedAsrIds }
                            if (batch.isEmpty()) break
                            if (!AiBatchPolicy.batch(batch, ::allowed) { row ->
                                    val file = File(storage.ceAudioRoot(), row.relativePath)
                                    if (!file.isFile || file.length() != row.sizeBytes || !file.canRead()) {
                                        store.skipAsr(row.id)
                                        true
                                    } else {
                                        val result = engine.transcribeSegment(file.path)
                                        if (result.isSuccess) {
                                            processedMs += row.durationMs
                                            true
                                        } else if (result.exceptionOrNull() is CorruptAudioException && allowed()) {
                                            store.skipAsr(row.id)
                                            true
                                        } else {
                                            blockedAsrIds.add(row.id)
                                            true
                                        }
                                    }
                                }
                            ) break
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        asrFailed = true
                    }
                }
                if (allowed() && models.installed(ModelManager.bge) && models.installed(ModelManager.vocab)) {
                    try {
                        while (allowed()) {
                            val pending = store.vectors.pending()
                            if (pending.isEmpty()) break
                            val vectors = engine.embed(pending.map { it.text })
                            if (!allowed()) return@withBatchSession Result.retry()
                            store.vectors.insert(pending, vectors)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Keep vector indexing isolated so digest and metrics still run.
                    }
                }
                val statusDays = store.digests.recentDigestStatus(lookbackDays = 7)
                for ((dayIso, _) in statusDays) {
                    if (!allowed()) break
                    runCatching { DailyDigestWorker.analyzeCoaching(store.digests, dayIso) }
                }
                if (allowed() && LlmPolicy.eligible(context) && models.installed(ModelManager.qwen)) {
                    for (dayIso in store.digests.pendingDigestDays(lookbackDays = 7)) {
                        if (!allowed()) break
                        try {
                            DailyDigestWorker(context, engine, store.digests).summarizeDay(dayIso)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            // Digest remains retryable on next constrained batch.
                        }
                    }
                }
                if (allowed()) {
                    try {
                        MarkdownVaultSync(context).sync(store)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                    }
                }
                if (processedMs > 0) {
                    VerificationMetrics.record(
                        context, "asr_audio_ms", processedMs, "asr_wall_ms" to (VerificationMetrics.now() - start)
                    )
                }
                if (!allowed() || asrFailed || blockedAsrIds.isNotEmpty()) Result.retry() else Result.success()
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Result.retry()
        }
        }
    }

    companion object {
        private const val PERIODIC_NAME = "nightly-asr"
        private const val CHARGING_NOW_NAME = "charging-asr-now"

        fun schedule(context: Context, storage: StorageTierManager, forceUpdate: Boolean = false) {
            if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return
            val manager = WorkManager.getInstance(context)
            manager.cancelUniqueWork(CHARGING_NOW_NAME)
            val settings = TranscriptionPrefs.load(context)
            if (!settings.transcribeOnCharging) {
                manager.cancelUniqueWork(PERIODIC_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(settings.requireScreenOffWhenCharging)
                .build()
            val periodic = PeriodicWorkRequestBuilder<NightlyAiBatchWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            val policy = if (forceUpdate) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            }
            manager.enqueueUniquePeriodicWork(PERIODIC_NAME, policy, periodic)
        }
    }
}
