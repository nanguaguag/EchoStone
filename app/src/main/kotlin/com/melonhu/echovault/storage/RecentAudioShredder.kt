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
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal data class ShredResult(
    val guardianResetOk: Boolean,
    val localPurgeOk: Boolean
) {
    val success: Boolean get() = guardianResetOk && localPurgeOk
}

internal object RecentAudioShredder {
    private const val WINDOW = 900_000L
    private const val IPC_WINDOW_SLACK_MS = 2_000L

    private val DATE_DIR_PATTERN = Regex("""\d{4}-\d{2}-\d{2}""")
    private val UTC_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)

    internal suspend fun afterReset(reset: suspend () -> Boolean?, purge: () -> Unit) {
        check(reset() == true)
        purge()
    }

    private suspend fun resetOwner(context: Context): Boolean? {
        if (Application.getProcessName() != "${context.packageName}:guardian") {
            return GuardianControlClient(context).call { it.shredActiveCapture() }
        }
        CaptureControls.shredActive {
            com.melonhu.echovault.service.EchoKeepAliveService.interruptActiveCapture()
        }
        SosCoordinator.queued.value = emptyList()
        return true
    }

    suspend fun run(context: Context): Boolean = runDetailed(context).success

    suspend fun runDetailed(context: Context): ShredResult = withContext(Dispatchers.IO) {
        val requestMs = System.currentTimeMillis()
        val resetOk = runCatching { resetOwner(context) == true }.getOrDefault(false)
        val purgeEndMs = maxOf(System.currentTimeMillis(), requestMs) + IPC_WINDOW_SLACK_MS
        val windowStartMs = requestMs - WINDOW
        val localPurgeOk = runCatching {
            val storage = StorageTierManager.create(context)
            storage.withPublicationLock {
                purgeFiles(storage.stagingRoot(), purgeEndMs, windowStart = windowStartMs)
                if (storage.currentTier() == StorageTier.CE_HOT_VAULT) {
                    SqlcipherSegmentStore(context, storage).use { store ->
                        val deletedUuids = purgeVault(
                            storage.ceAudioRoot(),
                            store,
                            purgeEndMs,
                            windowStart = windowStartMs
                        )
                        if (deletedUuids.isNotEmpty()) {
                            val prefs = context.getSharedPreferences("enroll_windows", Context.MODE_PRIVATE)
                            val editor = prefs.edit()
                            deletedUuids.forEach { editor.remove(it) }
                            editor.commit()
                        }
                    }
                }
            }
        }.isSuccess
        val result = ShredResult(guardianResetOk = resetOk, localPurgeOk = localPurgeOk)
        VerificationMetrics.record(context, "shred_completed", if (result.success) 1 else 0)
        if (Application.getProcessName() == "${context.packageName}:guardian") {
            EchoRuntimeCoordinator.recordEvent(
                "Storage",
                when {
                    result.success -> "Recent audio deleted"
                    result.localPurgeOk -> "Local audio deleted (guardian reset pending)"
                    else -> "Deletion incomplete"
                }
            )
        }
        result
    }

    private fun overlaps(row: SegmentRecord, windowStart: Long, now: Long) =
        row.startEpochMs <= now && row.durationMs >= windowStart - row.startEpochMs

    fun purgeVault(
        root: File,
        store: SegmentStore,
        now: Long,
        windowStart: Long = now - WINDOW
    ): List<String> {
        val rows = if (store is SqlcipherSegmentStore) {
            store.queryOverlappingForShred(windowStart, now)
        } else {
            store.queryRange(0, now + 1).filter {
                it.storageTier == StorageTier.CE_HOT_VAULT && overlaps(it, windowStart, now)
            }
        }
        for (row in rows) wipe(File(root, row.relativePath))
        if (store is SqlcipherSegmentStore) {
            check(store.deleteForShred(rows.map { it.id }, windowStart, now) == rows.size)
        } else if (rows.isNotEmpty()) {
            check(store.deleteByIds(rows.map { it.id }) == rows.size)
        }
        val protected = if (store is SqlcipherSegmentStore) {
            store.pathsInTierSince(StorageTier.CE_HOT_VAULT, (windowStart - 86_400_000L).coerceAtLeast(0L))
        } else {
            store.pathsInTier(StorageTier.CE_HOT_VAULT)
        }
        purgeFiles(root, now, protected, windowStart = windowStart)
        return rows.map { it.segmentUuid }
    }

    fun purgeFiles(
        root: File,
        now: Long,
        protected: Set<String> = emptySet(),
        windowStart: Long = now - WINDOW
    ) {
        val minDateDir = UTC_DATE.format(Instant.ofEpochMilli((windowStart - 86_400_000L).coerceAtLeast(0L)))
        val maxDateDir = UTC_DATE.format(Instant.ofEpochMilli(now + 86_400_000L))
        root.walkTopDown().onEnter { dir ->
            if (Files.isSymbolicLink(dir.toPath())) return@onEnter false
            if (dir.parentFile == root && DATE_DIR_PATTERN.matches(dir.name)) {
                return@onEnter dir.name in minDateDir..maxDateDir
            }
            true
        }.forEach { file ->
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return@forEach
            val inCaptureDir = file.parentFile?.name?.startsWith(".capture-") == true
            if (file.name.endsWith(".meta")) {
                val payload = File(file.parentFile, file.name.removeSuffix(".meta"))
                if (!payload.name.isAudioName()) return@forEach
                val row = runCatching { SegmentSidecar.read(payload) }.getOrNull()
                if (row == null) {
                    if (file.lastModified() in windowStart..now) {
                        wipe(payload)
                        if (payload.name.endsWith(".enc")) wipe(File(payload.path.removeSuffix(".enc")))
                        wipe(file)
                    }
                    return@forEach
                }
                if (overlaps(row, windowStart, now)) {
                    wipe(payload)
                    if (payload.name.endsWith(".enc")) wipe(File(payload.path.removeSuffix(".enc")))
                    wipe(file)
                }
            } else if (inCaptureDir) {
                if ((file.name.isAudioName() || file.name.endsWith(".part")) &&
                    !hasSidecar(file) && file.lastModified() in windowStart..now
                ) {
                    wipe(file)
                }
            } else if (file.name.isAudioName() &&
                file.relativeTo(root).invariantSeparatorsPath !in protected &&
                !SegmentSidecar.pathFor(file).exists() && file.lastModified() in windowStart..now
            ) {
                wipe(file)
            }
        }
    }

    private fun hasSidecar(file: File): Boolean {
        val parent = file.parentFile ?: return false
        return SegmentSidecar.pathFor(file).exists() ||
            File(parent, "${file.name}.enc.meta").exists() ||
            File(parent, "${file.name}.meta").exists()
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
