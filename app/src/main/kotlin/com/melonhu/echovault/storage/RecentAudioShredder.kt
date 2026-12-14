package com.melonhu.echovault.storage

import com.melonhu.echovault.core.VerificationMetrics
import android.content.Context
import android.app.Application
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.sos.SosCoordinator
import com.melonhu.echovault.audio.CaptureControls
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption

internal object RecentAudioShredder {
    private const val WINDOW = 900_000L

    internal suspend fun afterReset(reset: suspend () -> Boolean?, purge: () -> Unit) {
        check(reset() == true)
        purge()
    }

    private suspend fun resetOwner(context: Context): Boolean? {
        if (Application.getProcessName() != "${context.packageName}:guardian") {
            return GuardianControlClient(context).call { it.shredActiveCapture() }
        }
        CaptureControls.shredActive()
        SosCoordinator.queued.value = emptyList()
        return true
    }

    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val success = runCatching {
            // Wait outside the publication lock so a closing owner can drain its FIFO.
            afterReset({ resetOwner(context) }) {
                val storage = StorageTierManager.create(context)
                storage.withPublicationLock {
                    purgeFiles(storage.stagingRoot(), now)
                    if (storage.currentTier() == StorageTier.CE_HOT_VAULT) {
                        SqlcipherSegmentStore(context, storage).use { store ->
                            purgeVault(storage.ceAudioRoot(), store, now)
                        }
                    }
                }
            }
        }.isSuccess
        VerificationMetrics.record(context, "shred_completed", if (success) 1 else 0)
        if (Application.getProcessName() == "${context.packageName}:guardian") {
            EchoRuntimeCoordinator.recordEvent("Storage", if (success) "Recent audio deleted" else "Deletion incomplete")
        }
        success
    }

    private fun overlaps(row: SegmentRecord, now: Long) =
        row.startEpochMs <= now && row.durationMs >= now - WINDOW - row.startEpochMs

    fun purgeVault(root: File, store: SegmentStore, now: Long) {
        val rows = store.queryRange(0, now + 1).filter {
            it.storageTier == StorageTier.CE_HOT_VAULT && overlaps(it, now)
        }
        for (row in rows) wipe(File(root, row.relativePath))
        check(store.deleteByIds(rows.map { it.id }) == rows.size)
        purgeFiles(root, now, store.pathsInTier(StorageTier.CE_HOT_VAULT))
    }

    fun purgeFiles(root: File, now: Long, protected: Set<String> = emptySet()) {
        root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.forEach { file ->
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return@forEach
            if (file.name.endsWith(".meta")) {
                val payload = File(file.parentFile, file.name.removeSuffix(".meta"))
                if (!payload.name.isAudioName()) return@forEach
                val row = runCatching { SegmentSidecar.read(payload) }.getOrNull()
                if (row == null) {
                    if (file.lastModified() in (now - WINDOW)..now) {
                        wipe(payload)
                        if (payload.name.endsWith(".enc")) wipe(File(payload.path.removeSuffix(".enc")))
                        wipe(file)
                    }
                    return@forEach
                }
                if (overlaps(row, now)) {
                    wipe(payload)
                    if (payload.name.endsWith(".enc")) wipe(File(payload.path.removeSuffix(".enc")))
                    wipe(file)
                }
            } else if (file.name.isAudioName() && file.parentFile?.name?.startsWith(".capture-") != true &&
                file.relativeTo(root).invariantSeparatorsPath !in protected &&
                !SegmentSidecar.pathFor(file).exists() && file.lastModified() in (now - WINDOW)..now
            ) {
                wipe(file)
            }
        }
    }

    fun wipe(file: File) {
        if (!Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return
        check(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
        val zeros = ByteArray(65536)
        RandomAccessFile(file, "rw").use { output ->
            var remaining = output.length()
            while (remaining > 0) {
                val count = minOf(remaining, zeros.size.toLong()).toInt()
                output.write(zeros, 0, count)
                remaining -= count
            }
            output.fd.sync()
        }
        Files.delete(file.toPath())
    }
}
