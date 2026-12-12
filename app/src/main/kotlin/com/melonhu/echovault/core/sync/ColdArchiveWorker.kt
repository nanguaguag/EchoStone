package com.melonhu.echovault.core.sync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.work.*
import com.melonhu.echovault.core.ai.AiBatchPolicy
import com.melonhu.echovault.core.ai.AiInferenceService
import com.melonhu.echovault.core.ai.IAiInference
import com.melonhu.echovault.core.ports.ColdBackupPort
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.storage.*
import kotlinx.coroutines.*
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.TimeUnit

internal class ColdArchiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext
        val storage = StorageTierManager.create(app)
        try {
            check(AiBatchPolicy.eligible(app))
            val destination = ColdConfig(storage).load() ?: return@withContext Result.success()
            SqlcipherSegmentStore(app, storage).use { store ->
                val cutoff = System.currentTimeMillis() - Duration.ofDays(30).toMillis()
                val backup = ColdBackup(app, storage, store, destination, cutoff)
                val days = store.queryExpired(cutoff).filter {
                    it.coldArchiveKey == null && it.relativePath.endsWith(".opus.enc")
                }.map { it.relativePath.substringBefore('/') }.distinct()
                for (date in days) backup.archiveDay(date).getOrThrow()
                check(AiBatchPolicy.eligible(app))
                RetentionCleaner(storage.ceAudioRoot(), store, storage).prune()
            }
            Result.success()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context, storage: StorageTierManager) {
            if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return
            val request = PeriodicWorkRequestBuilder<ColdArchiveWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true)
                    .setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("cold-sync", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

internal class ColdBackup(
    private val app: Context,
    private val storage: StorageTierManager,
    private val store: SqlcipherSegmentStore,
    private val destination: Destination,
    private val cutoff: Long
) : ColdBackupPort {
    override suspend fun archiveDay(dateIso: String): Result<Unit> = withContext(Dispatchers.IO) {
        val owner = currentCoroutineContext()
        fun checkpoint() {
            owner.ensureActive()
            check(AiBatchPolicy.eligible(app))
        }
        try {
            checkpoint()
            val date = LocalDate.parse(dateIso)
            val stager = ColdArchiveStager(storage, store, ColdKeyCustody(storage, app))
            val key = store.pendingObject(dateIso) ?: stager.stage(date, cutoff, ::checkpoint)
                ?: return@withContext Result.success(Unit)
            val obj = checkNotNull(store.coldObject(key, false))
            val file = File(storage.ceAudioRoot().parentFile, "cold/$key")
            check(file.length() == obj.size)
            checkpoint()
            send(file, obj)
            checkpoint()
            store.verifyArchive(obj)
            file.delete()
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Result.failure(java.io.IOException("Cold backup incomplete"))
        }
    }

    private suspend fun send(file: File, obj: SqlcipherSegmentStore.ColdObject) = coroutineScope {
        val service = CompletableDeferred<IAiInference>()
        val binding = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service.complete(IAiInference.Stub.asInterface(binder))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                service.completeExceptionally(java.io.IOException())
            }
        }
        val options = Bundle().apply {
            putString("base", destination.base)
            putString("user", destination.user)
            putString("password", destination.password)
            putString("region", destination.region)
            putLong("size", obj.size)
            putString("key", obj.key)
            putByteArray("digest", obj.digest)
        }
        check(app.bindService(Intent(app, AiInferenceService::class.java), binding, Context.BIND_AUTO_CREATE))
        try {
            val remote = withTimeout(15000) { service.await() }
            val result = async(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { remote.syncCold(it, options) }
            }
            try {
                while (!result.isCompleted) {
                    delay(250)
                    check(AiBatchPolicy.eligible(app))
                }
                check(result.await())
            } finally {
                if (!result.isCompleted) runCatching { remote.cancelBatch() }
            }
        } finally {
            app.unbindService(binding)
        }
    }
}
