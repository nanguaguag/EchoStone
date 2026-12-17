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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private val reqSeq = AtomicLong(4_000_000L)
    private val autoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var autoJob: Job? = null
    @Volatile private var userPausedAutoSession: Boolean = false

    fun nextRequestId(): Long = reqSeq.incrementAndGet()

    fun setStageNote(stage: AiTaskStage, note: String?) {
        if (note.isNullOrBlank()) stageNoteOverrides.remove(stage) else stageNoteOverrides[stage] = note
    }

    fun clearStageNotes() = stageNoteOverrides.clear()

    fun resetAutoSessionPause() {
        userPausedAutoSession = false
    }

    fun isUserPausedThisSession(): Boolean = userPausedAutoSession

    suspend fun stopForDuress(timeoutMs: Long = 3_000L): Boolean {
        val active = autoJob
        autoJob = null
        active?.cancel()
        updateRunning(
            running = false,
            runMode = AiPipelineRunMode.IDLE,
            paused = false,
            activeStage = null,
            statusMessage = ""
        )
        if (active == null) return true
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { active.join(); true } ?: false
    }

    fun pauseAutoForeground(userInitiated: Boolean) {
        if (userInitiated) userPausedAutoSession = true
        val active = autoJob
        autoJob = null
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
    }

    fun startAutoForeground(context: Context, force: Boolean = false) {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
        val app = context.applicationContext
        val current = mutable.value
        if (current.runMode == AiPipelineRunMode.MANUAL_BACKGROUND && current.running) return
        if (!force && userPausedAutoSession) return
        if (autoJob?.isActive == true) return
        autoJob = autoScope.launch {
            try {
                val storage = StorageTierManager.create(app)
                if (storage.currentTier() != StorageTier.CE_HOT_VAULT) return@launch
                refresh(app)
                val settings = TranscriptionPrefs.load(app)
                if (!settings.autoTranscribeOnOpen) return@launch
                if (!AiBatchPolicy.foregroundAsrEligible(app)) return@launch
                if (mutable.value.totalPendingInstalled <= 0) return@launch
                clearStageNotes()
                val outcome = executeOfflinePipeline(
                    app = app,
                    stageFilter = null,
                    manualBackground = false,
                    shouldContinue = { isActive && mutable.value.runMode != AiPipelineRunMode.MANUAL_BACKGROUND },
                    onStageUpdate = { stage, message ->
                        updateRunning(
                            running = true,
                            runMode = AiPipelineRunMode.AUTO_FOREGROUND,
                            paused = false,
                            activeStage = stage,
                            statusMessage = message
                        )
                        refresh(app, stage)
                    }
                )
                if (mutable.value.runMode == AiPipelineRunMode.AUTO_FOREGROUND) {
                    updateRunning(
                        running = false,
                        runMode = AiPipelineRunMode.IDLE,
                        paused = outcome.stoppedByGuard,
                        activeStage = null,
                        statusMessage = outcome.message
                    )
                    refresh(app, null)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (mutable.value.runMode == AiPipelineRunMode.AUTO_FOREGROUND) {
                    updateRunning(
                        running = false,
                        runMode = AiPipelineRunMode.IDLE,
                        paused = false,
                        activeStage = null,
                        statusMessage = ""
                    )
                    runCatching { refresh(app, null) }
                }
            } finally {
                autoJob = null
            }
        }
    }

    suspend fun refresh(context: Context, activeStage: AiTaskStage? = null): SqlcipherSegmentStore.AiPipelineCounts? =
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

            val counts = runCatching {
                SqlcipherSegmentStore(app, storage).use { it.aiPipelineCounts() }
            }.getOrNull() ?: return@withContext null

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
    fun stagePolicyAllowed(): Boolean = if (manualBackground) {
        AiBatchPolicy.manualBackgroundEligible(app)
    } else {
        AiBatchPolicy.foregroundAsrEligible(app)
    }
    if (!stagePolicyAllowed()) {
        return PipelineRunOutcome(stoppedByGuard = true, message = "设备电量、温度或内存受限，已暂停")
    }
    val models = ModelManager(storage)
    val engine = SenseVoiceAsrEngine(app, storage)
    val targets = if (stageFilter != null) listOf(stageFilter) else listOf(
        AiTaskStage.SPEAKER,
        AiTaskStage.ASR,
        AiTaskStage.HEALTH,
        AiTaskStage.VECTOR,
        AiTaskStage.DIGEST
    )
    var stoppedByGuard = false
    var customFailureMessage: String? = null
    val maxPasses = if (stageFilter != null) 1 else 6

    SqlcipherSegmentStore(app, storage).use { store ->
        for (pass in 0 until maxPasses) {
            var didWorkThisPass = false
            for (stage in targets) {
                if (!shouldContinue()) break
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
                            for ((uuid, relative) in pending) {
                                if (!shouldContinue()) break
                                if (!stagePolicyAllowed()) {
                                    stoppedByGuard = true
                                    break
                                }
                                val file = File(storage.ceAudioRoot(), relative)
                                if (!file.isFile) continue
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
                                    continue
                                }
                                try {
                                    store.speakers.complete(uuid, sample)
                                    windowPrefs.edit().remove(uuid).apply()
                                } catch (_: IllegalArgumentException) {
                                    store.speakers.dropQueued(uuid)
                                    windowPrefs.edit().remove(uuid).apply()
                                } finally {
                                    sample.fill(0f)
                                }
                                ManualAiCoordinator.refresh(app, AiTaskStage.SPEAKER)
                            }
                        }
                    }

                    AiTaskStage.ASR -> if (models.installed(ModelManager.sense) && models.installed(ModelManager.tokens)) {
                        val failedIds = mutableSetOf<Long>()
                        var consecutiveFailures = 0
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
                                    } else if (res.exceptionOrNull() is CorruptAudioException) {
                                        store.skipAsr(row.id)
                                        consecutiveFailures = 0
                                    } else {
                                        failedIds.add(row.id)
                                        consecutiveFailures++
                                        if (consecutiveFailures >= 3) break
                                        delay(350)
                                        continue
                                    }
                                }
                                ManualAiCoordinator.refresh(app, AiTaskStage.ASR)
                            }
                            if (stoppedByGuard || consecutiveFailures >= 3) break
                        }
                    }

                    AiTaskStage.HEALTH -> if (models.installed(ModelManager.ced) && models.installed(ModelManager.labels)) {
                        val phrase = app.getSharedPreferences("kws", 0).getString("phrase", "").orEmpty()
                        val blocked = mutableSetOf<String>()
                        var passes = 0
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
                                        manual = true,
                                        requestId = ManualAiCoordinator.nextRequestId()
                                    )
                                    store.health.commit(row.segmentUuid, result)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: CorruptAudioException) {
                                    store.health.skipCorrupt(row.segmentUuid)
                                } catch (_: Exception) {
                                    blocked.add(row.segmentUuid)
                                }
                                ManualAiCoordinator.refresh(app, AiTaskStage.HEALTH)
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
                                    manual = true,
                                    requestId = ManualAiCoordinator.nextRequestId()
                                )
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                break
                            }
                            store.vectors.insert(pending, vectors)
                            ManualAiCoordinator.refresh(app, AiTaskStage.VECTOR)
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
                            val denyReason = LlmPolicy.ineligibleReason(app, requireInteractive = !manualBackground)
                            if (denyReason != null) {
                                ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, denyReason)
                                if (stageFilter == AiTaskStage.DIGEST) {
                                    stoppedByGuard = true
                                    customFailureMessage = denyReason
                                }
                            } else {
                                didWorkThisPass = true
                                val worker = DailyDigestWorker(app, engine, store.digests)
                                for (dayIso in targetDays) {
                                    if (!shouldContinue()) break
                                    val loopDeny = LlmPolicy.ineligibleReason(app, requireInteractive = !manualBackground)
                                    if (loopDeny != null) {
                                        ManualAiCoordinator.setStageNote(AiTaskStage.DIGEST, loopDeny)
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
                                        manual = true,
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
                                        if (stageFilter == AiTaskStage.DIGEST) {
                                            stoppedByGuard = true
                                            customFailureMessage = err
                                        }
                                        break
                                    }
                                    ManualAiCoordinator.refresh(app, AiTaskStage.DIGEST)
                                }
                            }
                        }
                    }
                }
                if (stoppedByGuard || !shouldContinue()) break
            }
            if (stoppedByGuard || !shouldContinue() || !didWorkThisPass) break
            // Check whether newly recorded segments arrived while processing.
            val counts = ManualAiCoordinator.refresh(app)
            val morePending = counts != null && (
                (models.installed(ModelManager.sense) && models.installed(ModelManager.tokens) && counts.asrDone < counts.asrTotal) ||
                    (models.installed(ModelManager.ced) && models.installed(ModelManager.labels) && counts.healthDone < counts.healthTotal) ||
                    (models.installed(ModelManager.bge) && models.installed(ModelManager.vocab) && counts.vectorDone < counts.vectorTotal)
                )
            if (!morePending) break
        }
    }

    val finalMsg = customFailureMessage ?: if (stoppedByGuard) "因设备温度或内存限制已暂停" else "离线处理已完成"
    return PipelineRunOutcome(stoppedByGuard = stoppedByGuard, message = finalMsg)
}

/**
 * Non-exported main-process foreground service (dataSync) for user-initiated manual offline AI runs.
 * Continues cleanly when the app moves to background, while enforcing thermal & memory safeguards.
 */
internal class ManualAiBatchService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var activeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            activeJob?.cancel()
            activeJob = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PAUSE -> {
                activeJob?.cancel()
                activeJob = null
                ManualAiCoordinator.pauseAutoForeground(userInitiated = true)
                ManualAiCoordinator.updateRunning(
                    running = false,
                    runMode = AiPipelineRunMode.IDLE,
                    paused = true,
                    activeStage = null,
                    statusMessage = "已手动暂停离线处理"
                )
                serviceScope.launch { ManualAiCoordinator.refresh(applicationContext) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val filterName = intent.getStringExtra(EXTRA_STAGE)
                val filter = filterName?.let { name -> AiTaskStage.entries.firstOrNull { it.name == name } }
                ManualAiCoordinator.resetAutoSessionPause()
                ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
                ManualAiCoordinator.clearStageNotes()
                startForegroundWithNotification("正在准备离线处理…")
                activeJob?.cancel()
                activeJob = serviceScope.launch { runPipeline(filter) }
                return START_NOT_STICKY
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        activeJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun cancelAndAwait(timeoutMs: Long): Boolean {
        val job = activeJob
        activeJob = null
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

    private suspend fun runPipeline(stageFilter: AiTaskStage?) {
        try {
            val outcome = executeOfflinePipeline(
                app = applicationContext,
                stageFilter = stageFilter,
                manualBackground = true,
                shouldContinue = { serviceScope.isActive && activeJob?.isActive != false },
                onStageUpdate = { stage, text ->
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
            )
            finishRun(paused = outcome.stoppedByGuard, message = outcome.message)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            finishRun(paused = true, message = "离线处理遇到异常，可稍后继续")
        }
    }

    private suspend fun finishRun(paused: Boolean, message: String) {
        ManualAiCoordinator.updateRunning(
            running = false,
            runMode = AiPipelineRunMode.IDLE,
            paused = paused,
            activeStage = null,
            statusMessage = message
        )
        ManualAiCoordinator.refresh(applicationContext, null)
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
            ContextCompat.startForegroundService(context, intent)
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
