package com.melonhu.echovault.core.ai

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.R
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal enum class AiTaskStage(val title: String, val modelLabel: String) {
    ASR("语音转写", "SenseVoice"),
    SPEAKER("声纹登记", "CAM++"),
    HEALTH("声音健康", "CED AudioSet"),
    VECTOR("语义索引", "BGE-small-zh"),
    DIGEST("每日简报", "Qwen 3B")
}

internal enum class AiPipelineRunMode {
    IDLE,
    AUTO_FOREGROUND,
    MANUAL_BACKGROUND
}

internal data class AiStageProgress(
    val stage: AiTaskStage,
    val installed: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val running: Boolean = false,
    val note: String = ""
) {
    val pending: Int get() = (total - done).coerceAtLeast(0)
    val fraction: Float get() = if (total <= 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f)
}

internal data class AiPipelineState(
    val running: Boolean = false,
    val manualBackground: Boolean = false,
    val runMode: AiPipelineRunMode = AiPipelineRunMode.IDLE,
    val paused: Boolean = false,
    val activeStage: AiTaskStage? = null,
    val stages: List<AiStageProgress> = AiTaskStage.entries.map { AiStageProgress(it) },
    val statusMessage: String = "",
    val latestSegmentId: Long = 0L,
    val digestRevision: Int = 0
) {
    val totalPendingInstalled: Int
        get() = stages.filter { it.installed }.sumOf { it.pending }

    val overallFraction: Float
        get() {
            val installedStages = stages.filter { it.installed && it.total > 0 }
            if (installedStages.isEmpty()) return 1f
            val total = installedStages.sumOf { it.total }
            val done = installedStages.sumOf { it.done }
            return if (total <= 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f)
        }
}

internal object ManualAiCoordinator {
    private val mutable = MutableStateFlow(AiPipelineState())
    val state: StateFlow<AiPipelineState> = mutable.asStateFlow()

    private val stageNoteOverrides = ConcurrentHashMap<AiTaskStage, String>()
    private val blockedAutoStagesUntilMs = ConcurrentHashMap<AiTaskStage, Long>()
    private val reqSeq = AtomicLong(4_000_000L)
    private val autoSeq = AtomicLong(0L)
    private val autoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoJobLock = Any()
    private val countsStoreLock = Mutex()
    private val countsStoreUseSeq = AtomicLong(0L)
    private var countsStore: SqlcipherSegmentStore? = null
    private var countsStoreDbDir: String? = null

    @Volatile private var autoJob: Job? = null
    @Volatile private var userPausedAutoSession: Boolean = false

    fun nextRequestId(): Long = reqSeq.incrementAndGet()

    fun setStageNote(stage: AiTaskStage, note: String?) {
        if (note.isNullOrBlank()) stageNoteOverrides.remove(stage) else stageNoteOverrides[stage] = note
    }

    fun clearStageNotes() = stageNoteOverrides.clear()

    fun markAutoStageBlocked(stage: AiTaskStage, cooldownMs: Long) {
        val until = if (cooldownMs == Long.MAX_VALUE) {
            Long.MAX_VALUE
        } else {
            System.currentTimeMillis() + cooldownMs.coerceAtLeast(0L)
        }
        blockedAutoStagesUntilMs[stage] = until
    }

    fun clearBlockedAutoStages(stage: AiTaskStage? = null) {
        if (stage == null) {
            blockedAutoStagesUntilMs.clear()
        } else {
            blockedAutoStagesUntilMs.remove(stage)
        }
    }

    fun isAutoStageBlocked(stage: AiTaskStage, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = blockedAutoStagesUntilMs[stage] ?: return false
        if (until == Long.MAX_VALUE || nowMs < until) return true
        blockedAutoStagesUntilMs.remove(stage, until)
        return false
    }

    fun hasUnblockedAutoWork(nowMs: Long = System.currentTimeMillis()): Boolean =
        mutable.value.stages.any { it.installed && it.total > it.done && !isAutoStageBlocked(it.stage, nowMs) }

    fun resetAutoSessionPause() {
        userPausedAutoSession = false
        clearBlockedAutoStages()
    }

    fun isUserPausedThisSession(): Boolean = userPausedAutoSession

    suspend fun stopForDuress(timeoutMs: Long = 3_000L): Boolean {
        autoSeq.incrementAndGet()
        val active = synchronized(autoJobLock) {
            autoJob.also { autoJob = null }
        }
        active?.cancel()
        clearBlockedAutoStages()
        updateRunning(
            running = false,
            runMode = AiPipelineRunMode.IDLE,
            paused = false,
            activeStage = null,
            statusMessage = ""
        )
        val jobStopped = if (active == null) true else {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { active.join(); true } ?: false
        }
        val storeClosed = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            closeCountsStore()
            true
        } ?: false
        return jobStopped && storeClosed
    }

    fun pauseAutoForeground(userInitiated: Boolean) {
        if (userInitiated) userPausedAutoSession = true
        autoSeq.incrementAndGet()
        val active = synchronized(autoJobLock) {
            autoJob.also { autoJob = null }
        }
        active?.cancel()
        if (mutable.value.runMode == AiPipelineRunMode.AUTO_FOREGROUND) {
            updateRunning(
                running = false,
                runMode = AiPipelineRunMode.IDLE,
                paused = userInitiated,
                activeStage = null,
                statusMessage = if (userInitiated) "已手动暂停离线处理" else ""
            )
        }
        if (mutable.value.runMode != AiPipelineRunMode.MANUAL_BACKGROUND) {
            closeCountsStoreIfUnchangedAsync()
        }
    }

    fun startAutoForeground(context: Context, force: Boolean = false) {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
        val app = context.applicationContext
        val current = mutable.value
        if (current.runMode == AiPipelineRunMode.MANUAL_BACKGROUND && current.running) return
        if (!force && userPausedAutoSession) return
        if (force) clearBlockedAutoStages()
        val launchInfo: Pair<Long, Job>? = synchronized(autoJobLock) {
            val prev = autoJob
            if (prev?.isActive == true) {
                null
            } else {
                val mySeq = autoSeq.incrementAndGet()
                val job = autoScope.launch(start = CoroutineStart.LAZY) {
                    var thisJob: Job? = null
                    try {
                        thisJob = currentCoroutineContext()[Job]
                        val storage = StorageTierManager.create(app)
                        if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return@launch
                        refresh(app)
                        val settings = TranscriptionPrefs.load(app)
                        if (!settings.autoTranscribeOnOpen) return@launch
                        if (!AiBatchPolicy.foregroundAsrEligible(app, settings)) return@launch
                        if (!hasUnblockedAutoWork()) return@launch
                        OfflineAiPipelineLock.mutex.withLock {
                            if (autoSeq.get() != mySeq) return@withLock
                            val snap = mutable.value
                            if (snap.runMode == AiPipelineRunMode.MANUAL_BACKGROUND && snap.running) return@withLock
                            if (!AiBatchPolicy.foregroundAsrEligible(app, TranscriptionPrefs.load(app))) return@withLock
                            refresh(app)
                            if (!hasUnblockedAutoWork()) return@withLock
                            clearStageNotes()
                            updateRunning(
                                running = true,
                                runMode = AiPipelineRunMode.AUTO_FOREGROUND,
                                paused = false,
                                activeStage = null,
                                statusMessage = "正在准备离线处理…"
                            )
                            val outcome = executeOfflinePipeline(
                                app = app,
                                stageFilter = null,
                                manualBackground = false,
                                shouldContinue = {
                                    isActive &&
                                        autoSeq.get() == mySeq &&
                                        mutable.value.runMode != AiPipelineRunMode.MANUAL_BACKGROUND
                                },
                                onStageUpdate = { stage, message ->
                                    if (autoSeq.get() == mySeq &&
                                        mutable.value.runMode != AiPipelineRunMode.MANUAL_BACKGROUND
                                    ) {
                                        updateRunning(
                                            running = true,
                                            runMode = AiPipelineRunMode.AUTO_FOREGROUND,
                                            paused = false,
                                            activeStage = stage,
                                            statusMessage = message
                                        )
                                        refresh(app, stage)
                                    }
                                }
                            )
                            if (autoSeq.get() == mySeq && mutable.value.runMode == AiPipelineRunMode.AUTO_FOREGROUND) {
                                updateRunning(
                                    running = false,
                                    runMode = AiPipelineRunMode.IDLE,
                                    paused = outcome.stoppedByGuard,
                                    activeStage = null,
                                    statusMessage = outcome.message
                                )
                                refresh(app, null)
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (autoSeq.get() == mySeq && mutable.value.runMode == AiPipelineRunMode.AUTO_FOREGROUND) {
                            updateRunning(
                                running = false,
                                runMode = AiPipelineRunMode.IDLE,
                                paused = false,
                                activeStage = null,
                                statusMessage = ""
                            )
                            try {
                                refresh(app, null)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                            }
                        }
                    } finally {
                        synchronized(autoJobLock) {
                            if (thisJob != null && autoJob === thisJob) {
                                autoJob = null
                            }
                        }
                    }
                }
                autoJob = job
                mySeq to job
            }
        }
        launchInfo?.second?.start()
    }

    suspend fun closeCountsStore() {
        countsStoreLock.withLock {
            closeCountsStoreLocked()
        }
    }

    private fun closeCountsStoreIfUnchangedAsync() {
        val expectedSeq = countsStoreUseSeq.get()
        autoScope.launch {
            countsStoreLock.withLock {
                if (countsStoreUseSeq.get() == expectedSeq) {
                    closeCountsStoreLocked()
                }
            }
        }
    }

    private fun closeCountsStoreLocked() {
        val prev = countsStore
        countsStore = null
        countsStoreDbDir = null
        if (prev != null) {
            runCatching { prev.close() }
        }
    }

    private suspend fun readCountsWithCachedStore(
        app: Context,
        storage: StorageTierManager
    ): SqlcipherSegmentStore.AiPipelineCounts? {
        countsStoreUseSeq.incrementAndGet()
        return countsStoreLock.withLock {
            if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped() ||
                storage.currentTier() != StorageTier.CE_HOT_VAULT
            ) {
                closeCountsStoreLocked()
                return@withLock null
            }
            val dbDirPath = runCatching { storage.ceDatabaseDir().canonicalPath }.getOrNull()
            val cached = countsStore
            val active = if (cached != null && dbDirPath != null && countsStoreDbDir == dbDirPath) {
                cached
            } else {
                closeCountsStoreLocked()
                SqlcipherSegmentStore(app, storage).also {
                    countsStore = it
                    countsStoreDbDir = dbDirPath
                }
            }
            try {
                active.aiPipelineCounts()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                closeCountsStoreLocked()
                throw error
            }
        }
    }

    suspend fun refresh(
        context: Context,
        activeStage: AiTaskStage? = null,
        store: SqlcipherSegmentStore? = null
    ): SqlcipherSegmentStore.AiPipelineCounts? =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val storage = StorageTierManager.create(app)
            if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return@withContext null
            val models = ModelManager(storage)
            val asrInstalled = models.installed(ModelManager.sense) && models.installed(ModelManager.tokens)
            val campInstalled = models.installed(ModelManager.camp)
            val cedInstalled = models.installed(ModelManager.ced) && models.installed(ModelManager.labels)
            val bgeInstalled = models.installed(ModelManager.bge) && models.installed(ModelManager.vocab)
            val qwenInstalled = models.installed(ModelManager.qwen)

            val counts = try {
                if (store != null) {
                    store.aiPipelineCounts()
                } else {
                    readCountsWithCachedStore(app, storage)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return@withContext null
            } ?: return@withContext null

            mutable.update { current ->
                val runningStage = activeStage ?: if (current.running) current.activeStage else null
                val digestOverride = stageNoteOverrides[AiTaskStage.DIGEST]
                val stages = listOf(
                    AiStageProgress(
                        stage = AiTaskStage.ASR,
                        installed = asrInstalled,
                        done = counts.asrDone,
                        total = counts.asrTotal,
                        running = runningStage == AiTaskStage.ASR,
                        note = stageNoteOverrides[AiTaskStage.ASR] ?: when {
                            !asrInstalled -> "未安装模型"
                            counts.asrTotal == 0 -> "暂无录音"
                            counts.asrDone >= counts.asrTotal -> "已全部转写"
                            else -> "剩余 ${counts.asrTotal - counts.asrDone} 条"
                        }
                    ),
                    AiStageProgress(
                        stage = AiTaskStage.SPEAKER,
                        installed = campInstalled,
                        done = counts.speakerEnrolled,
                        total = counts.speakerEnrolled + counts.speakerPending,
                        running = runningStage == AiTaskStage.SPEAKER,
                        note = stageNoteOverrides[AiTaskStage.SPEAKER] ?: when {
                            !campInstalled -> "未安装模型"
                            counts.speakerPending > 0 -> "待登记 ${counts.speakerPending} 条"
                            counts.speakerEnrolled > 0 -> "已登记 ${counts.speakerEnrolled} 个声纹"
                            else -> "暂无待登记队列"
                        }
                    ),
                    AiStageProgress(
                        stage = AiTaskStage.HEALTH,
                        installed = cedInstalled,
                        done = counts.healthDone,
                        total = counts.healthTotal,
                        running = runningStage == AiTaskStage.HEALTH,
                        note = stageNoteOverrides[AiTaskStage.HEALTH] ?: when {
                            !cedInstalled -> "未安装模型"
                            counts.healthTotal == 0 -> "暂无录音"
                            counts.healthDone >= counts.healthTotal -> "已全部标注"
                            else -> "剩余 ${counts.healthTotal - counts.healthDone} 条"
                        }
                    ),
                    AiStageProgress(
                        stage = AiTaskStage.VECTOR,
                        installed = bgeInstalled,
                        done = counts.vectorDone,
                        total = counts.vectorTotal,
                        running = runningStage == AiTaskStage.VECTOR,
                        note = stageNoteOverrides[AiTaskStage.VECTOR] ?: when {
                            !bgeInstalled -> "未安装模型"
                            counts.vectorTotal == 0 -> "暂无转写文本"
                            counts.vectorDone >= counts.vectorTotal -> "索引已同步"
                            else -> "剩余 ${counts.vectorTotal - counts.vectorDone} 条"
                        }
                    ),
                    AiStageProgress(
                        stage = AiTaskStage.DIGEST,
                        installed = qwenInstalled,
                        done = counts.digestDoneCount,
                        total = counts.digestTotalCount,
                        running = runningStage == AiTaskStage.DIGEST,
                        note = digestOverride ?: when {
                            !qwenInstalled -> "未安装模型"
                            counts.digestTotalCount == 0 -> "暂无可汇总转写"
                            counts.digestDoneCount >= counts.digestTotalCount -> "近 ${counts.digestTotalCount} 日简报已生成"
                            else -> "待生成 ${counts.digestTotalCount - counts.digestDoneCount} 日简报"
                        }
                    )
                )
                val prevDigestDone = current.stages.firstOrNull { it.stage == AiTaskStage.DIGEST }?.done ?: 0
                current.copy(
                    stages = stages,
                    latestSegmentId = counts.latestSegmentId,
                    digestRevision = if (counts.digestDoneCount > prevDigestDone) current.digestRevision + 1 else current.digestRevision
                )
            }
            counts
        }

    internal fun bumpDigestRevision() {
        mutable.update { it.copy(digestRevision = it.digestRevision + 1) }
    }

    internal fun updateRunning(
        running: Boolean,
        runMode: AiPipelineRunMode,
        paused: Boolean,
        activeStage: AiTaskStage?,
        statusMessage: String = ""
    ) {
        mutable.update { current ->
            current.copy(
                running = running,
                manualBackground = runMode == AiPipelineRunMode.MANUAL_BACKGROUND && running,
                runMode = if (running) runMode else AiPipelineRunMode.IDLE,
                paused = paused,
                activeStage = activeStage,
                stages = current.stages.map { it.copy(running = running && it.stage == activeStage) },
                statusMessage = statusMessage
            )
        }
    }
}

internal data class PipelineRunOutcome(
    val stoppedByGuard: Boolean,
    val message: String
)

/**
 * Shared sequential offline AI pipeline executor used by both:
 * - Auto foreground runs (all installed models in order; pauses when backgrounded)
 * - Manual foreground-service runs ([ManualAiBatchService]; continues in background)
 */
internal suspend fun executeOfflinePipeline(
    app: Context,
    stageFilter: AiTaskStage?,
    manualBackground: Boolean,
    shouldContinue: () -> Boolean,
    onStageUpdate: suspend (AiTaskStage, String) -> Unit
): PipelineRunOutcome {
    val storage = StorageTierManager.create(app)
    if (storage.currentTier() != StorageTier.CE_HOT_VAULT) {
        return PipelineRunOutcome(stoppedByGuard = false, message = "设备尚未解锁，无法访问加密存储")
    }
    fun stageDenyReason(): String? = if (manualBackground) {
        AiBatchPolicy.manualBackgroundDenyReason(app)
    } else {
        AiBatchPolicy.foregroundAsrDenyReason(app)
    }
    fun stagePolicyAllowed(): Boolean = if (manualBackground) {
        AiBatchPolicy.manualBackgroundEligible(app)
    } else {
        AiBatchPolicy.foregroundAsrEligible(app)
    }
    stageDenyReason()?.let { reason ->
        return PipelineRunOutcome(stoppedByGuard = true, message = reason)
    }
    val models = ModelManager(storage)
    val engine = SenseVoiceAsrEngine(app, storage)
    val targets = if (stageFilter != null) {
        listOf(stageFilter)
    } else {
        listOf(
            AiTaskStage.SPEAKER,
            AiTaskStage.ASR,
            AiTaskStage.HEALTH,
            AiTaskStage.VECTOR,
            AiTaskStage.DIGEST
        )
    }
    var stoppedByGuard = false
    var asrInterrupted = false
    var healthInterrupted = false
    var customFailureMessage: String? = null
    val maxPasses = if (stageFilter != null) 1 else 6

    fun formatThroughputNote(prefix: String, audioMs: Long, wallMs: Long): String {
        if (audioMs <= 0L || wallMs <= 200L) return prefix
        val fps = ((audioMs * 50.0) / wallMs).toLong().coerceAtLeast(1L)
        val rtf = String.format(java.util.Locale.US, "%.1f", audioMs.toDouble() / wallMs)
        return "$prefix · ${fps} 帧/秒 (${rtf}x)"
    }

    SqlcipherSegmentStore(app, storage).use { store ->
        engine.withBatchSession {
        for (pass in 0 until maxPasses) {
            var didWorkThisPass = false
            for (stage in targets) {
                if (!shouldContinue()) break
                if (stageFilter == null && !manualBackground && ManualAiCoordinator.isAutoStageBlocked(stage)) continue
                if (!stagePolicyAllowed()) {
                    stoppedByGuard = true
                    break
                }
                when (stage) {
                    AiTaskStage.SPEAKER -> if (models.installed(ModelManager.camp)) {
                        val pending = store.speakers.pending()
                        if (pending.isNotEmpty()) {
                            didWorkThisPass = true
                            onStageUpdate(AiTaskStage.SPEAKER, "正在登记待处理声纹…")
                            val windowPrefs = app.getSharedPreferences("enroll_windows", 0)
                            var speakerFailures = 0
                            for ((uuid, relative) in pending) {
                                if (!shouldContinue()) break
                                if (!stagePolicyAllowed()) {
                                    stoppedByGuard = true
                                    break
                                }
                                val file = File(storage.ceAudioRoot(), relative)
                                if (!file.isFile) {
                                    speakerFailures++
                                    continue
                                }
                                val parts = windowPrefs.getString(uuid, null)?.split(':')
                                val startMs = parts?.getOrNull(0)?.toLongOrNull() ?: 0L
                                val endMs = parts?.getOrNull(1)?.toLongOrNull() ?: 0L
                                val sample = try {
                                    engine.enroll(
                                        file, startMs, endMs,
                                        foreground = !manualBackground,
                                        manual = manualBackground,
                                        requestId = ManualAiCoordinator.nextRequestId()
                                    )
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    speakerFailures++
                                    continue
                                }
                                try {
                                    store.speakers.complete(uuid, sample)
                                    windowPrefs.edit().remove(uuid).apply()
                                    speakerFailures = 0
                                } catch (_: IllegalArgumentException) {
                                    store.speakers.dropQueued(uuid)
                                    windowPrefs.edit().remove(uuid).apply()
                                } finally {
                                    sample.fill(0f)
                                }
                                ManualAiCoordinator.refresh(app, AiTaskStage.SPEAKER, store)
                            }
                            if (!manualBackground && speakerFailures >= pending.size) {
                                ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.SPEAKER, 5 * 60_000L)
                            }
                        }
                    }

                    AiTaskStage.ASR -> if (models.installed(ModelManager.sense) && models.installed(ModelManager.tokens)) {
                        val failedIds = mutableSetOf<Long>()
                        var consecutiveFailures = 0
                        var batchAudioMs = 0L
                        val batchStartMs = android.os.SystemClock.elapsedRealtime()
                        while (shouldContinue()) {
                            if (!stagePolicyAllowed()) {
                                stoppedByGuard = true
                                break
                            }
                            val batch = store.pendingAsr(newestFirst = true).filterNot { it.id in failedIds }
                            if (batch.isEmpty()) break
                            didWorkThisPass = true
                            onStageUpdate(AiTaskStage.ASR, "正在离线语音转写…")
                            for (row in batch) {
                                if (!shouldContinue()) break
                                if (!stagePolicyAllowed()) {
                                    stoppedByGuard = true
                                    break
                                }
                                val file = File(storage.ceAudioRoot(), row.relativePath)
                                if (!file.isFile || file.length() != row.sizeBytes || !file.canRead()) {
                                    store.skipAsr(row.id)
                                    consecutiveFailures = 0
                                } else {
                                    val res = engine.transcribeSegment(
                                        opusFilePath = file.path,
                                        foreground = !manualBackground,
                                        requestId = ManualAiCoordinator.nextRequestId(),
                                        manual = manualBackground
                                    )
                                    if (res.isSuccess) {
                                        consecutiveFailures = 0
                                        batchAudioMs += row.durationMs
                                        val wallMs = android.os.SystemClock.elapsedRealtime() - batchStartMs
                                        val remaining = store.pendingAsrCount()
                                        if (remaining > 0) {
                                            ManualAiCoordinator.setStageNote(
                                                AiTaskStage.ASR,
                                                formatThroughputNote("剩余 $remaining 条", batchAudioMs, wallMs)
                                            )
                                        } else {
                                            ManualAiCoordinator.setStageNote(
                                                AiTaskStage.ASR,
                                                formatThroughputNote("已全部转写", batchAudioMs, wallMs)
                                            )
                                        }
                                    } else if (res.exceptionOrNull() is CorruptAudioException) {
                                        store.skipAsr(row.id)
                                        consecutiveFailures = 0
                                    } else if (!stagePolicyAllowed()) {
                                        stoppedByGuard = true
                                        break
                                    } else {
                                        failedIds.add(row.id)
                                        consecutiveFailures++
                                        if (consecutiveFailures >= 3) break
                                        delay(350)
                                        continue
                                    }
                                }
                                ManualAiCoordinator.refresh(app, AiTaskStage.ASR, store)
                            }
                            if (stoppedByGuard || consecutiveFailures >= 3) {
                                if (!stoppedByGuard && consecutiveFailures >= 3) {
                                    asrInterrupted = true
                                    val remaining = store.pendingAsrCount()
                                    val note = if (remaining > 0) "转写中断（剩余 $remaining 条待重试）" else "转写异常中断"
                                    ManualAiCoordinator.setStageNote(AiTaskStage.ASR, note)
                                    if (stageFilter == AiTaskStage.ASR) {
                                        customFailureMessage = note
                                    }
                                    if (!manualBackground) {
                                        ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.ASR, 5 * 60_000L)
                                    }
                                }
                                break
                            }
                        }
                    }

                    AiTaskStage.HEALTH -> if (models.installed(ModelManager.ced) && models.installed(ModelManager.labels)) {
                        val phrase = app.getSharedPreferences("kws", 0).getString("phrase", "").orEmpty()
                        val blocked = mutableSetOf<String>()
                        var passes = 0
                        var healthAudioMs = 0L
                        val healthStartMs = android.os.SystemClock.elapsedRealtime()
                        while (shouldContinue() && passes < 16) {
                            if (!stagePolicyAllowed()) {
                                stoppedByGuard = true
                                break
                            }
                            val batch = store.pendingHealth().filterNot { it.segmentUuid in blocked }
                            if (batch.isEmpty()) break
                            didWorkThisPass = true
                            passes++
                            onStageUpdate(AiTaskStage.HEALTH, "正在分析声音健康事件…")
                            var healthSuccesses = 0
                            for (row in batch) {
                                if (!shouldContinue()) break
                                if (!stagePolicyAllowed()) {
                                    stoppedByGuard = true
                                    break
                                }
                                val file = File(storage.ceAudioRoot(), row.relativePath)
                                if (!file.isFile || file.length() != row.sizeBytes) {
                                    store.health.skipCorrupt(row.segmentUuid)
                                    continue
                                }
                                try {
                                    val hour = Instant.ofEpochMilli(row.startEpochMs)
                                        .atZone(ZoneId.systemDefault()).hour
                                    val sleep = (row.flags and SegmentRecord.FLAG_SLEEP != 0) || hour >= 22 || hour < 7
                                    val result = engine.health(
                                        file, sleep, phrase,
                                        foreground = !manualBackground,
                                        manual = manualBackground,
                                        requestId = ManualAiCoordinator.nextRequestId()
                                    )
                                    store.health.commit(row.segmentUuid, result)
                                    healthSuccesses++
                                    healthAudioMs += row.durationMs
                                    val wallMs = android.os.SystemClock.elapsedRealtime() - healthStartMs
                                    val snap = ManualAiCoordinator.refresh(app, AiTaskStage.HEALTH, store)
                                    val rem = snap?.let { (it.healthTotal - it.healthDone).coerceAtLeast(0) } ?: 0
                                    ManualAiCoordinator.setStageNote(
                                        AiTaskStage.HEALTH,
                                        formatThroughputNote(if (rem > 0) "剩余 $rem 条" else "已全部标注", healthAudioMs, wallMs)
                                    )
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: CorruptAudioException) {
                                    store.health.skipCorrupt(row.segmentUuid)
                                    ManualAiCoordinator.refresh(app, AiTaskStage.HEALTH, store)
                                } catch (_: Exception) {
                                    if (!stagePolicyAllowed()) {
                                        stoppedByGuard = true
                                        break
                                    }
                                    blocked.add(row.segmentUuid)
                                    ManualAiCoordinator.refresh(app, AiTaskStage.HEALTH, store)
                                }
                            }
                            if (!manualBackground && !stoppedByGuard && healthSuccesses == 0 && blocked.size >= batch.size) {
                                healthInterrupted = true
                                ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.HEALTH, 5 * 60_000L)
                            }
                            if (stoppedByGuard) break
                        }
                    }

                    AiTaskStage.VECTOR -> if (models.installed(ModelManager.bge) && models.installed(ModelManager.vocab)) {
                        while (shouldContinue()) {
                            if (!stagePolicyAllowed()) {
                                stoppedByGuard = true
                                break
                            }
                            val pending = store.vectors.pending()
                            if (pending.isEmpty()) break
                            didWorkThisPass = true
                            onStageUpdate(AiTaskStage.VECTOR, "正在建立语义向量索引…")
                            val vectors = try {
                                engine.embed(
                                    pending.map { it.text },
                                    foreground = !manualBackground,
                                    manual = manualBackground,
                                    requestId = ManualAiCoordinator.nextRequestId()
                                )
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                if (!manualBackground) {
                                    ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.VECTOR, 5 * 60_000L)
                                }
                                break
                            }
                            store.vectors.insert(pending, vectors)
                            ManualAiCoordinator.refresh(app, AiTaskStage.VECTOR, store)
                        }
                    }

                    AiTaskStage.DIGEST -> if (models.installed(ModelManager.qwen)) {
                        val pendingDays = store.digests.pendingDigestDays(lookbackDays = 7)
                        val targetDays = when {
                            pendingDays.isNotEmpty() -> pendingDays
                            stageFilter == AiTaskStage.DIGEST ->
                                store.digests.recentDigestStatus(lookbackDays = 7).firstOrNull()?.first?.let { listOf(it) }.orEmpty()
                            else -> emptyList()
                        }
                        if (targetDays.isEmpty()) {
                            if (stageFilter == AiTaskStage.DIGEST) {
                                ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, "近 7 日暂无可汇总的转写文本")
                                customFailureMessage = "近 7 日暂无可汇总的转写文本"
                            }
                        } else {
                            val fgAuto = !manualBackground
                            val settings = TranscriptionPrefs.load(app)
                            val denyReason = LlmPolicy.ineligibleReason(
                                app,
                                requireInteractive = fgAuto,
                                settings = if (fgAuto) settings else null
                            )
                            if (denyReason != null) {
                                ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, denyReason)
                                if (fgAuto) {
                                    val permanent = !LlmPolicy.hasSufficientRam(app)
                                    ManualAiCoordinator.markAutoStageBlocked(
                                        AiTaskStage.DIGEST,
                                        if (permanent) Long.MAX_VALUE else 60_000L
                                    )
                                }
                                if (stageFilter == AiTaskStage.DIGEST) {
                                    stoppedByGuard = true
                                    customFailureMessage = denyReason
                                }
                            } else {
                                didWorkThisPass = true
                                val worker = DailyDigestWorker(app, engine, store.digests)
                                for (dayIso in targetDays) {
                                    if (!shouldContinue()) break
                                    val loopSettings = TranscriptionPrefs.load(app)
                                    val loopDeny = LlmPolicy.ineligibleReason(
                                        app,
                                        requireInteractive = fgAuto,
                                        settings = if (fgAuto) loopSettings else null
                                    )
                                    if (loopDeny != null) {
                                        ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, loopDeny)
                                        if (fgAuto) {
                                            val permanent = !LlmPolicy.hasSufficientRam(app)
                                            ManualAiCoordinator.markAutoStageBlocked(
                                                AiTaskStage.DIGEST,
                                                if (permanent) Long.MAX_VALUE else 60_000L
                                            )
                                        }
                                        if (stageFilter == AiTaskStage.DIGEST) {
                                            stoppedByGuard = true
                                            customFailureMessage = loopDeny
                                        }
                                        break
                                    }
                                    ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, "正在汇总 $dayIso…")
                                    onStageUpdate(AiTaskStage.DIGEST, "正在使用 Qwen 3B 生成 $dayIso 简报…")
                                    val result = worker.summarizeDay(
                                        dateIso = dayIso,
                                        foreground = fgAuto,
                                        manual = manualBackground,
                                        nextRequestId = ManualAiCoordinator::nextRequestId,
                                        onChunkProgress = { done, total ->
                                            ManualAiCoordinator.setStageNote(
                                                AiTaskStage.DIGEST,
                                                "正在生成 $dayIso 简报（$done/$total 段）…"
                                            )
                                        }
                                    )
                                    if (result.isSuccess) {
                                        ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, null)
                                        ManualAiCoordinator.bumpDigestRevision()
                                    } else {
                                        val err = result.exceptionOrNull()?.message ?: "Qwen 3B 简报生成失败"
                                        ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, err)
                                        if (fgAuto) {
                                            ManualAiCoordinator.markAutoStageBlocked(AiTaskStage.DIGEST, 5 * 60_000L)
                                        }
                                        if (stageFilter == AiTaskStage.DIGEST) {
                                            stoppedByGuard = true
                                            customFailureMessage = err
                                        }
                                        break
                                    }
                                    ManualAiCoordinator.refresh(app, AiTaskStage.DIGEST, store)
                                }
                            }
                        }
                    }
                }
                if (stoppedByGuard || !shouldContinue()) break
            }
            if (stoppedByGuard || !shouldContinue() || !didWorkThisPass) break
            // Check whether newly recorded segments arrived while processing.
            val counts = ManualAiCoordinator.refresh(app, store = store)
            val morePending = counts != null && (
                (models.installed(ModelManager.sense) && models.installed(ModelManager.tokens) &&
                    counts.asrDone < counts.asrTotal && !asrInterrupted &&
                    (manualBackground || !ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.ASR))) ||
                    (models.installed(ModelManager.ced) && models.installed(ModelManager.labels) &&
                        counts.healthDone < counts.healthTotal && !healthInterrupted &&
                        (manualBackground || !ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.HEALTH))) ||
                    (models.installed(ModelManager.bge) && models.installed(ModelManager.vocab) &&
                        counts.vectorDone < counts.vectorTotal &&
                        (manualBackground || !ManualAiCoordinator.isAutoStageBlocked(AiTaskStage.VECTOR)))
                )
            if (!morePending) break
        }
        }
    }

    val finalMsg = customFailureMessage ?: when {
        stoppedByGuard -> stageDenyReason() ?: "因设备温控或内存保护已暂停"
        asrInterrupted -> {
            val left = runCatching {
                SqlcipherSegmentStore(app, storage).use { it.pendingAsrCount() }
            }.getOrDefault(0)
            if (left > 0) "语音转写部分中断（剩余 $left 条），其余已安装阶段已处理" else "离线处理部分中断，请重试"
        }
        healthInterrupted -> "声音健康分析部分中断，请重试"
        else -> "离线处理已完成"
    }
    return PipelineRunOutcome(stoppedByGuard = stoppedByGuard, message = finalMsg)
}

/**
 * Non-exported main-process foreground service (dataSync) for user-initiated manual offline AI runs.
 * Continues cleanly when the app moves to background, while enforcing thermal & memory safeguards.
 */
internal class ManualAiBatchService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobLock = Any()
    private val startSeq = AtomicLong(0L)
    @Volatile private var activeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            startSeq.incrementAndGet()
            val prev = synchronized(jobLock) { activeJob.also { activeJob = null } }
            prev?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PAUSE -> {
                val gen = startSeq.incrementAndGet()
                val prev = synchronized(jobLock) { activeJob.also { activeJob = null } }
                prev?.cancel()
                ManualAiCoordinator.pauseAutoForeground(userInitiated = true)
                ManualAiCoordinator.updateRunning(
                    running = false,
                    runMode = AiPipelineRunMode.IDLE,
                    paused = true,
                    activeStage = null,
                    statusMessage = "已手动暂停离线处理"
                )
                serviceScope.launch {
                    runCatching { prev?.join() }
                    if (startSeq.get() == gen) {
                        runCatching { ManualAiCoordinator.refresh(applicationContext) }
                        if (startSeq.get() == gen) {
                            runCatching { ManualAiCoordinator.closeCountsStore() }
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val filterName = intent.getStringExtra(EXTRA_STAGE)
                val filter = filterName?.let { name -> AiTaskStage.entries.firstOrNull { it.name == name } }
                ManualAiCoordinator.resetAutoSessionPause()
                ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
                ManualAiCoordinator.clearStageNotes()
                val startedFg = runCatching { startForegroundWithNotification("正在准备离线处理…") }.isSuccess
                if (!startedFg) {
                    ManualAiCoordinator.updateRunning(
                        running = false,
                        runMode = AiPipelineRunMode.IDLE,
                        paused = true,
                        activeStage = null,
                        statusMessage = "系统限制后台启动，请保持应用在前台完成处理"
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                ManualAiCoordinator.updateRunning(
                    running = true,
                    runMode = AiPipelineRunMode.MANUAL_BACKGROUND,
                    paused = false,
                    activeStage = filter,
                    statusMessage = "正在准备离线处理…"
                )
                synchronized(jobLock) {
                    val gen = startSeq.incrementAndGet()
                    val prev = activeJob
                    prev?.cancel()
                    val job = serviceScope.launch(start = CoroutineStart.LAZY) {
                        val selfJob = currentCoroutineContext()[Job]
                        prev?.join()
                        if (startSeq.get() != gen) return@launch
                        runPipeline(filter, gen, selfJob)
                    }
                    activeJob = job
                    job
                }.start()
                return START_NOT_STICKY
            }
            else -> {
                val idle = synchronized(jobLock) { activeJob?.isActive != true }
                if (idle) stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        startSeq.incrementAndGet()
        synchronized(jobLock) { activeJob.also { activeJob = null } }?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun cancelAndAwait(timeoutMs: Long): Boolean {
        startSeq.incrementAndGet()
        val job = synchronized(jobLock) { activeJob.also { activeJob = null } }
        job?.cancel()
        val done = if (job == null) true else kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { job.join(); true } ?: false
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return done
    }

    private fun startForegroundWithNotification(text: String) {
        EchoVaultApp.ensureNotificationChannels(applicationContext)
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ManualAiBatchService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, EchoVaultApp.CHANNEL_AI_PROGRESS)
            .setSmallIcon(R.drawable.ic_qs_echostone)
            .setContentTitle("离线模型处理中")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "暂停", pauseIntent)
            .build()
    }

    private suspend fun runPipeline(stageFilter: AiTaskStage?, gen: Long, selfJob: Job?) {
        try {
            val outcome = OfflineAiPipelineLock.mutex.withLock {
                if (startSeq.get() != gen) return@runPipeline
                executeOfflinePipeline(
                    app = applicationContext,
                    stageFilter = stageFilter,
                    manualBackground = true,
                    shouldContinue = { serviceScope.isActive && startSeq.get() == gen && selfJob?.isActive != false },
                    onStageUpdate = { stage, text ->
                        if (startSeq.get() == gen) {
                            ManualAiCoordinator.updateRunning(
                                running = true,
                                runMode = AiPipelineRunMode.MANUAL_BACKGROUND,
                                paused = false,
                                activeStage = stage,
                                statusMessage = text
                            )
                            ManualAiCoordinator.refresh(applicationContext, stage)
                            updateNotification(text)
                        }
                    }
                )
            }
            finishRun(gen = gen, selfJob = selfJob, paused = outcome.stoppedByGuard, message = outcome.message)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            finishRun(gen = gen, selfJob = selfJob, paused = true, message = "离线处理遇到异常，可稍后继续")
        }
    }

    private suspend fun finishRun(gen: Long, selfJob: Job?, paused: Boolean, message: String) {
        val isCurrent = synchronized(jobLock) {
            val cur = startSeq.get() == gen && (selfJob == null || activeJob === selfJob)
            if (cur) activeJob = null
            cur
        }
        if (!isCurrent) return
        ManualAiCoordinator.updateRunning(
            running = false,
            runMode = AiPipelineRunMode.IDLE,
            paused = paused,
            activeStage = null,
            statusMessage = message
        )
        ManualAiCoordinator.refresh(applicationContext, null)
        runCatching { ManualAiCoordinator.closeCountsStore() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val NOTIFICATION_ID = 2041
        private const val ACTION_START = "com.melonhu.echovault.ai.MANUAL_START"
        private const val ACTION_PAUSE = "com.melonhu.echovault.ai.MANUAL_PAUSE"
        private const val EXTRA_STAGE = "stage"
        @Volatile private var activeInstance: ManualAiBatchService? = null

        fun start(context: Context, stage: AiTaskStage? = null) {
            if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
            val intent = Intent(context, ManualAiBatchService::class.java)
                .setAction(ACTION_START)
                .apply { if (stage != null) putExtra(EXTRA_STAGE, stage.name) }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: IllegalStateException) {
                ManualAiCoordinator.updateRunning(
                    running = false,
                    runMode = AiPipelineRunMode.IDLE,
                    paused = true,
                    activeStage = null,
                    statusMessage = "系统限制后台启动，请保持应用在前台完成处理"
                )
            } catch (_: SecurityException) {
                ManualAiCoordinator.updateRunning(
                    running = false,
                    runMode = AiPipelineRunMode.IDLE,
                    paused = true,
                    activeStage = null,
                    statusMessage = "缺少后台服务权限，无法启动后台批处理"
                )
            }
        }

        fun pause(context: Context) {
            val intent = Intent(context, ManualAiBatchService::class.java).setAction(ACTION_PAUSE)
            runCatching { context.startService(intent) }
        }

        suspend fun stopAndAwaitForDuress(context: Context, timeoutMs: Long = 3_000L): Boolean {
            val autoOk = ManualAiCoordinator.stopForDuress(timeoutMs)
            val svcOk = activeInstance?.cancelAndAwait(timeoutMs) ?: true
            pause(context)
            runCatching { context.stopService(Intent(context, ManualAiBatchService::class.java)) }
            return autoOk && svcOk
        }
    }
}
