package com.melonhu.echovault.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.core.ai.DigestFormat
import com.melonhu.echovault.core.ai.IAiStreamCallback
import com.melonhu.echovault.core.ai.LlmPolicy
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.SenseVoiceAsrEngine
import com.melonhu.echovault.core.ai.SpeechChunker
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.storage.ClassroomNote
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.HelpInfoButton
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

internal data class CaptionSegmentLine(
    val elapsedSec: Long,
    val text: String
)

private fun formatElapsedMmSs(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    return "%02d:%02d".format(safe / 60L, safe % 60L)
}

private fun formatEpochMmDdHm(epochMs: Long): String = runCatching {
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}.getOrDefault("")

private fun noteToMarkdown(note: ClassroomNote): String = buildString {
    appendLine("# ${note.title}")
    appendLine()
    if (note.outlineMarkdown.isNotBlank()) {
        appendLine("## 课程提纲")
        appendLine()
        appendLine(note.outlineMarkdown.trim())
        appendLine()
    }
    if (note.quizMarkdown.isNotBlank()) {
        appendLine("## 课后自测")
        appendLine()
        appendLine(note.quizMarkdown.trim())
        appendLine()
    }
    if (note.transcript.isNotBlank()) {
        appendLine("## 课堂字幕原文")
        appendLine()
        appendLine(note.transcript.trim())
    }
}

private suspend fun <T> withResilientStore(
    context: Context,
    block: (SqlcipherSegmentStore) -> T
): T {
    val storage = StorageTierManager.create(context)
    var lastError: Exception? = null
    repeat(3) { attempt ->
        try {
            return SqlcipherSegmentStore(context, storage).use(block)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            lastError = e
            if (attempt < 2) delay(180L * (attempt + 1))
        }
    }
    throw checkNotNull(lastError)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ClassroomScreen(
    onBack: () -> Unit = {},
    onNotesChanged: () -> Unit = {}
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val scope = rememberCoroutineScope()

    var captureJob by remember { mutableStateOf<Job?>(null) }
    var noteJob by remember { mutableStateOf<Job?>(null) }

    var captionLines by remember { mutableStateOf<List<CaptionSegmentLine>>(emptyList()) }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var droppedChunks by remember { mutableIntStateOf(0) }
    var capturePhase by remember { mutableStateOf("") }

    var outline by remember { mutableStateOf("") }
    var quiz by remember { mutableStateOf("") }
    var streamingPreview by remember { mutableStateOf("") }
    var generationProgressText by remember { mutableStateOf("") }

    var status by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var notesLoading by remember { mutableStateOf(true) }
    var savedNotes by remember { mutableStateOf<List<ClassroomNote>>(emptyList()) }
    var viewingNote by remember { mutableStateOf<ClassroomNote?>(null) }
    var viewingTab by remember { mutableIntStateOf(0) }
    var confirmDeleteNote by remember { mutableStateOf<ClassroomNote?>(null) }
    var deletingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var exportCandidate by remember { mutableStateOf<ClassroomNote?>(null) }

    val fullTranscript = remember(captionLines) {
        captionLines.joinToString("\n") { it.text }.takeLast(32000)
    }

    val exportMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        gate?.markSafCallback()
        val target = exportCandidate
        exportCandidate = null
        if (uri != null && target != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                            it.write(noteToMarkdown(target).toByteArray())
                        }
                        true
                    }.getOrDefault(false)
                }
                status = if (ok) "已导出 Markdown 课堂笔记" to BadgeTone.Success
                else "导出课堂笔记失败，请检查存储位置" to BadgeTone.Error
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        if (text.isBlank()) return
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        status = "已复制「$label」到剪贴板" to BadgeTone.Success
    }

    fun loadNotes() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    withResilientStore(context) { it.digests.recentClassroomNotes(20) }
                }.getOrNull()
            }
            if (loaded != null) {
                savedNotes = loaded
                viewingNote?.let { current ->
                    viewingNote = loaded.firstOrNull { it.id == current.id } ?: current
                }
            } else {
                status = "读取历史课堂笔记失败，请检查加密库解锁状态" to BadgeTone.Error
            }
            notesLoading = false
        }
    }

    fun launchStreamingOutlineAndQuiz(
        sourceTranscript: String,
        targetExistingNote: ClassroomNote? = null
    ) {
        val body = sourceTranscript.trim()
        if (body.isEmpty() || noteJob != null) return
        streamingPreview = ""
        generationProgressText = "正在检查本地 3B 模型与算力条件…"
        status = "正在使用本地 Qwen 3B 流式生成提纲与自测…" to BadgeTone.Primary
        noteJob = scope.launch(Dispatchers.IO) {
            try {
                val storage = StorageTierManager.create(context)
                val models = ModelManager(storage)
                check(LlmPolicy.foregroundEligible(context) && models.installed(ModelManager.qwen))
                val engine = SenseVoiceAsrEngine(context, storage)
                val answer = engine.bound { remote ->
                    val chunks = DigestFormat.splitClassroomTranscript(body, maxChunkChars = 1500, maxChunks = 4)
                    val finalPrompt = if (chunks.size <= 1) {
                        DigestFormat.classroomPrompt(body)
                    } else {
                        val merged = StringBuilder()
                        for ((idx, chunk) in chunks.withIndex()) {
                            ensureActive()
                            check(LlmPolicy.foregroundEligible(context))
                            withContext(Dispatchers.Main) {
                                generationProgressText = "全堂课汇总：提炼第 ${idx + 1}/${chunks.size} 段核心要点…"
                                streamingPreview = ""
                            }
                            val partSummary = streamLlmForeground(
                                context = context,
                                remote = remote,
                                prompt = DigestFormat.classroomChunkSummaryPrompt(chunk, idx + 1, chunks.size),
                                onText = { partial ->
                                    withContext(Dispatchers.Main) {
                                        streamingPreview = partial
                                    }
                                }
                            )
                            merged.appendLine("第${idx + 1}段：${partSummary.trim()}")
                        }
                        withContext(Dispatchers.Main) {
                            generationProgressText = "正在流式合成完整课程提纲与课后自测…"
                            streamingPreview = ""
                        }
                        DigestFormat.classroomPrompt(merged.toString())
                    }
                    withContext(Dispatchers.Main) {
                        if (chunks.size <= 1) {
                            generationProgressText = "正在实时流式输出课程提纲与自测…"
                        }
                    }
                    streamLlmForeground(
                        context = context,
                        remote = remote,
                        prompt = finalPrompt,
                        onText = { partial ->
                            val (liveOutline, liveQuiz) = runCatching {
                                DigestFormat.parseClassroomNotes(partial)
                            }.getOrElse { partial to "" }
                            withContext(Dispatchers.Main) {
                                streamingPreview = partial
                                if (targetExistingNote == null) {
                                    outline = liveOutline
                                    quiz = liveQuiz
                                }
                            }
                        }
                    )
                }
                check(answer.isNotBlank())
                val (parsedOutline, parsedQuiz) = DigestFormat.parseClassroomNotes(answer)
                val nowTitle = targetExistingNote?.title ?: "课堂笔记 ${
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                }"
                val noteToSave = ClassroomNote(
                    id = targetExistingNote?.id ?: 0L,
                    createdEpochMs = targetExistingNote?.createdEpochMs ?: System.currentTimeMillis(),
                    title = nowTitle,
                    transcript = body,
                    outlineMarkdown = parsedOutline,
                    quizMarkdown = parsedQuiz
                )
                val savedId = withResilientStore(context) { it.digests.saveClassroomNote(noteToSave) }
                val updatedNote = noteToSave.copy(id = if (noteToSave.id > 0) noteToSave.id else savedId)
                withContext(Dispatchers.Main) {
                    if (targetExistingNote == null) {
                        outline = parsedOutline
                        quiz = parsedQuiz
                    } else {
                        viewingNote = updatedNote
                        viewingTab = 0
                    }
                    streamingPreview = ""
                    generationProgressText = ""
                    status = "已完成流式提炼并加密保存" to BadgeTone.Success
                }
                loadNotes()
                withContext(Dispatchers.Main) { onNotesChanged() }
            } catch (cancel: CancellationException) {
                withContext(Dispatchers.Main + NonCancellable) {
                    streamingPreview = ""
                    generationProgressText = ""
                    if (status?.first?.startsWith("正在使用本地") == true) {
                        status = "已停止 3B 生成，保留当前内容" to BadgeTone.Neutral
                    }
                }
                throw cancel
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    streamingPreview = ""
                    generationProgressText = ""
                    status = "生成失败：需 >= 7.5 GB 内存、温控正常且已安装 Qwen 3B 模型" to BadgeTone.Error
                }
            } finally {
                noteJob = null
            }
        }
    }

    LaunchedEffect(Unit) { loadNotes() }
    LaunchedEffect(captureJob != null) {
        if (captureJob != null) {
            val started = System.currentTimeMillis()
            while (captureJob != null) {
                elapsedSec = (System.currentTimeMillis() - started) / 1000L
                delay(500)
            }
        } else {
            micLevel = 0f
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        captureJob?.cancel()
        captureJob = null
        noteJob?.cancel()
        noteJob = null
        val currentMsg = status?.first
        if (currentMsg?.startsWith("正在使用本地") == true ||
            currentMsg == "实时识别中…" ||
            currentMsg == "正在准备课堂实时字幕…"
        ) {
            status = if (captionLines.isNotEmpty()) {
                "切到后台已暂停实时任务，保留已转写内容" to BadgeTone.Neutral
            } else {
                null
            }
        }
    }

    confirmDeleteNote?.let { victim ->
        AlertDialog(
            onDismissRequest = { confirmDeleteNote = null },
            icon = {
                Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text("删除这条课堂笔记？") },
            text = {
                Text(
                    "将永久删除「${victim.title}」，操作不可恢复。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteNote = null
                        if (victim.id in deletingIds) return@Button
                        deletingIds = deletingIds + victim.id
                        scope.launch(Dispatchers.IO) {
                            val deleted = runCatching {
                                withResilientStore(context) { it.digests.deleteClassroomNote(victim.id) }
                            }.getOrDefault(false)
                            withContext(Dispatchers.Main) {
                                deletingIds = deletingIds - victim.id
                                if (deleted) {
                                    savedNotes = savedNotes.filterNot { it.id == victim.id }
                                    if (viewingNote?.id == victim.id) viewingNote = null
                                    status = "已删除「${victim.title}」" to BadgeTone.Success
                                    onNotesChanged()
                                } else {
                                    status = "删除失败：数据库正忙或记录已移除，请稍后重试" to BadgeTone.Error
                                    loadNotes()
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("确认删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteNote = null }) { Text("取消") }
            }
        )
    }

    viewingNote?.let { active ->
        val hasOutline = active.outlineMarkdown.isNotBlank()
        val hasQuiz = active.quizMarkdown.isNotBlank()
        val tabLabels = listOf("提纲", "自测", "字幕原文")
        val selectedTab = viewingTab.coerceIn(0, tabLabels.lastIndex)
        AlertDialog(
            onDismissRequest = { viewingNote = null },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(active.title, style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(
                            label = if (hasOutline || hasQuiz) "含提纲·自测" else "纯文本记录",
                            tone = if (hasOutline || hasQuiz) BadgeTone.Success else BadgeTone.Secondary
                        )
                        StatusBadge(
                            label = "${active.transcript.length} 字",
                            tone = BadgeTone.Neutral
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        tabLabels.forEachIndexed { idx, label ->
                            SegmentedButton(
                                selected = selectedTab == idx,
                                onClick = { viewingTab = idx },
                                shape = SegmentedButtonDefaults.itemShape(idx, tabLabels.size)
                            ) { Text(label, maxLines = 1) }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 340.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when (selectedTab) {
                            0 -> {
                                if (hasOutline) {
                                    Text(
                                        active.outlineMarkdown,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                } else {
                                    Text(
                                        "尚未提炼提纲，可点击下方补生成。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            1 -> {
                                if (hasQuiz) {
                                    Text(
                                        active.quizMarkdown,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                } else {
                                    Text(
                                        "暂无课后自测题。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    active.transcript.ifBlank { "无字幕文本" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { copyToClipboard(active.title, noteToMarkdown(active)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("复制全文")
                        }
                        OutlinedButton(
                            onClick = {
                                exportCandidate = active
                                gate?.suppressNextStopLockForSaf()
                                runCatching {
                                    exportMarkdownLauncher.launch("${active.title.replace(' ', '_')}.md")
                                }.onFailure {
                                    exportCandidate = null
                                    gate?.clearSuppressedStopLock()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Outlined.Share, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导出 .md")
                        }
                        if (!hasOutline && active.transcript.isNotBlank()) {
                            FilledTonalButton(
                                onClick = {
                                    viewingNote = null
                                    launchStreamingOutlineAndQuiz(active.transcript, targetExistingNote = active)
                                },
                                enabled = noteJob == null && captureJob == null,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("补生成提纲与自测")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingNote = null }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewingNote = null
                        confirmDeleteNote = active
                    }
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            TopAppBar(
                title = { Text("课堂实时笔记") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回洞察")
                    }
                },
                actions = {
                    HelpInfoButton(
                        title = "课堂字幕说明",
                        body = "1. 按停顿谷底断句并补全尾帧。\n2. 字幕与提纲加密存放在「历史课堂笔记」。"
                    )
                }
            )
        }
    ) { padding ->
        val streamListState = rememberLazyListState()
        LaunchedEffect(captionLines.size) {
            if (captionLines.isNotEmpty()) {
                streamListState.animateScrollToItem(captionLines.lastIndex)
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .padding(horizontal = VaultDimens.ScreenHorizontal),
            contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            // 1. Live Acoustic Capture & Control Hero Card
            item {
                val activeCapture = captureJob != null
                val activeGen = noteJob != null
                TonalSectionCard(
                    title = when {
                        activeCapture -> "正在实时转写"
                        activeGen -> "Qwen 3B 流式提炼中"
                        else -> "课堂记录控制台"
                    },
                    subtitle = when {
                        activeCapture && capturePhase.isNotBlank() -> capturePhase
                        activeCapture -> "停顿谷底智能断句"
                        activeGen && generationProgressText.isNotBlank() -> generationProgressText
                        else -> "实时字幕与全堂课提炼"
                    },
                    icon = Icons.Outlined.GraphicEq,
                    tone = if (activeCapture) VaultSurfaceTone.Primary else VaultSurfaceTone.Low,
                    badge = {
                        StatusBadge(
                            label = when {
                                activeCapture -> formatElapsedMmSs(elapsedSec)
                                activeGen -> "流式生成中"
                                else -> "待机就绪"
                            },
                            tone = when {
                                activeCapture -> BadgeTone.Error
                                activeGen -> BadgeTone.Primary
                                else -> BadgeTone.Neutral
                            }
                        )
                    }
                ) {
                    if (activeCapture) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        "实时输入电平",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Text(
                                    "已记录 ${fullTranscript.length} 字 · ${captionLines.size} 段",
                                    style = MaterialTheme.typography.labelSmall.tabular(),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            LinearProgressIndicator(
                                progress = { micLevel },
                                modifier = Modifier.fillMaxWidth(),
                                strokeCap = StrokeCap.Round
                            )
                            if (droppedChunks > 0) {
                                Text(
                                    "推理积压：已跳过 $droppedChunks 段旧音频以保持实时性",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    } else if (activeGen) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), strokeCap = StrokeCap.Round)
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (captureJob != null) {
                                    captureJob?.cancel()
                                } else {
                                    captionLines = emptyList()
                                    outline = ""
                                    quiz = ""
                                    elapsedSec = 0L
                                    droppedChunks = 0
                                    capturePhase = "正在预热本地 SenseVoice 模型…"
                                    status = "正在准备课堂实时字幕…" to BadgeTone.Neutral
                                    val startedMs = System.currentTimeMillis()
                                    captureJob = scope.launch {
                                        try {
                                            capture(
                                                context = context,
                                                onStatus = { msg ->
                                                    withContext(Dispatchers.Main) {
                                                        capturePhase = msg
                                                        if (msg == "实时识别中…") {
                                                            status = "实时识别中…" to BadgeTone.Primary
                                                        }
                                                    }
                                                },
                                                onLevel = { level ->
                                                    withContext(Dispatchers.Main) { micLevel = level }
                                                },
                                                onDrop = {
                                                    withContext(Dispatchers.Main) { droppedChunks++ }
                                                }
                                            ) { line ->
                                                val sec = ((System.currentTimeMillis() - startedMs) / 1000L).coerceAtLeast(0L)
                                                withContext(Dispatchers.Main) {
                                                    status = "实时识别中…" to BadgeTone.Primary
                                                    captionLines = (captionLines + CaptionSegmentLine(sec, line))
                                                        .takeLast(600)
                                                }
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (_: Exception) {
                                            status = "无法开启：请检查录音权限、麦克风及 SenseVoice 模型" to BadgeTone.Error
                                        } finally {
                                            captureJob = null
                                            capturePhase = ""
                                            micLevel = 0f
                                            if (status?.first == "实时识别中…" || status?.first == "正在准备课堂实时字幕…") {
                                                status = if (captionLines.isNotEmpty()) {
                                                    "字幕已暂停，可保存或生成提纲" to BadgeTone.Success
                                                } else null
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = noteJob == null,
                            colors = if (activeCapture) ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ) else ButtonDefaults.buttonColors()
                        ) {
                            Icon(
                                if (activeCapture) Icons.Outlined.Stop else Icons.Outlined.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (activeCapture) "停止字幕" else "开始课堂字幕")
                        }

                        if (activeGen) {
                            OutlinedButton(
                                onClick = { noteJob?.cancel() }
                            ) {
                                Icon(Icons.Outlined.Stop, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("停止生成")
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { launchStreamingOutlineAndQuiz(fullTranscript) },
                                enabled = !activeCapture && fullTranscript.isNotBlank()
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("3B 流式提纲与自测")
                            }
                        }

                        if (!activeCapture && !activeGen && fullTranscript.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val body = fullTranscript.trim()
                                    scope.launch(Dispatchers.IO) {
                                        val title = "课堂字幕 ${
                                            LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                                        }"
                                        val savedOk = runCatching {
                                            withResilientStore(context) {
                                                it.digests.saveClassroomNote(
                                                    ClassroomNote(
                                                        createdEpochMs = System.currentTimeMillis(),
                                                        title = title,
                                                        transcript = body,
                                                        outlineMarkdown = outline,
                                                        quizMarkdown = quiz
                                                    )
                                                )
                                            }
                                            true
                                        }.getOrDefault(false)
                                        withContext(Dispatchers.Main) {
                                            status = if (savedOk) {
                                                "已保存至「历史课堂笔记」" to BadgeTone.Success
                                            } else {
                                                "保存失败，请检查存储状态" to BadgeTone.Error
                                            }
                                            if (savedOk) onNotesChanged()
                                        }
                                        if (savedOk) loadNotes()
                                    }
                                }
                            ) {
                                Icon(Icons.Outlined.Save, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("仅保存文字笔记")
                            }
                        }
                    }
                }
            }

            // 2. Status Banner
            status?.let { (msg, tone) ->
                item {
                    InlineStatusBanner(
                        message = msg,
                        icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                        tone = tone,
                        onDismiss = { status = null }
                    )
                }
            }

            // 3. Real-Time Captions Stream Card
            if (captionLines.isNotEmpty()) {
                item {
                    TonalSectionCard(
                        title = "实时字幕流",
                        subtitle = "共 ${captionLines.size} 句 · ${fullTranscript.length} 字",
                        icon = Icons.AutoMirrored.Outlined.Article,
                        tone = VaultSurfaceTone.Lowest,
                        action = {
                            IconButton(
                                onClick = { copyToClipboard("课堂字幕", fullTranscript) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.ContentCopy,
                                    contentDescription = "复制全部字幕",
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    ) {
                        LazyColumn(
                            state = streamListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(captionLines) { line ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    StatusBadge(
                                        label = formatElapsedMmSs(line.elapsedSec),
                                        tone = BadgeTone.Neutral
                                    )
                                    Text(
                                        text = line.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Streaming Intermediate Stage Preview (for long >1650 char multi-chunk summary)
            if (noteJob != null && streamingPreview.isNotBlank() && outline.isBlank()) {
                item {
                    TonalSectionCard(
                        title = "分段提炼流式预览",
                        subtitle = generationProgressText,
                        icon = Icons.Outlined.AutoAwesome,
                        tone = VaultSurfaceTone.Default
                    ) {
                        Text(
                            text = streamingPreview,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // 5. Structured Outline Card
            if (outline.isNotBlank()) {
                item {
                    TonalSectionCard(
                        title = "课程提纲",
                        icon = Icons.AutoMirrored.Outlined.Article,
                        tone = VaultSurfaceTone.Default,
                        action = {
                            IconButton(
                                onClick = { copyToClipboard("课程提纲", outline) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, "复制提纲", Modifier.size(17.dp))
                            }
                        }
                    ) {
                        Text(
                            text = outline,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // 6. Quiz Card
            if (quiz.isNotBlank()) {
                item {
                    TonalSectionCard(
                        title = "课后自测",
                        icon = Icons.Outlined.Quiz,
                        tone = VaultSurfaceTone.Default,
                        action = {
                            IconButton(
                                onClick = { copyToClipboard("课后自测", quiz) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, "复制自测", Modifier.size(17.dp))
                            }
                        }
                    ) {
                        Text(
                            text = quiz,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // 7. Saved Classroom Notes History
            item {
                TonalSectionCard(
                    title = "历史课堂笔记",
                    subtitle = when {
                        notesLoading && savedNotes.isEmpty() -> "正在读取笔记列表…"
                        savedNotes.isEmpty() -> "暂无历史记录"
                        else -> "已加密保存 ${savedNotes.size} 份"
                    },
                    icon = Icons.Outlined.History,
                    tone = VaultSurfaceTone.Low
                ) {
                    if (notesLoading && savedNotes.isEmpty()) {
                        com.melonhu.echovault.ui.components.VaultAcousticLoader("正在加载课堂笔记…")
                        com.melonhu.echovault.ui.components.VaultSkeletonLines(lines = 2)
                    } else if (savedNotes.isEmpty()) {
                        Text(
                            text = "暂无记录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        savedNotes.forEachIndexed { idx, saved ->
                            if (idx > 0) VaultDivider()
                            val hasSummary = saved.outlineMarkdown.isNotBlank() || saved.quizMarkdown.isNotBlank()
                            val isDeleting = saved.id in deletingIds
                            Surface(
                                onClick = {
                                    viewingTab = if (hasSummary) 0 else 2
                                    viewingNote = saved
                                },
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = saved.title,
                                                style = MaterialTheme.typography.titleSmall.tabular(),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                StatusBadge(
                                                    label = if (hasSummary) "含提纲·自测" else "纯文本记录",
                                                    tone = if (hasSummary) BadgeTone.Success else BadgeTone.Secondary
                                                )
                                                StatusBadge(
                                                    label = "${saved.transcript.length} 字",
                                                    tone = BadgeTone.Neutral
                                                )
                                                val dateStr = formatEpochMmDdHm(saved.createdEpochMs)
                                                if (dateStr.isNotEmpty()) {
                                                    StatusBadge(label = dateStr, tone = BadgeTone.Neutral)
                                                }
                                            }
                                        }
                                        IconButton(
                                            onClick = { confirmDeleteNote = saved },
                                            enabled = !isDeleting
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Delete,
                                                contentDescription = "删除课堂笔记",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (saved.outlineMarkdown.isNotBlank()) saved.outlineMarkdown.take(220)
                                        else saved.transcript.take(180),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Classroom() {
    ClassroomScreen()
}

private val classroomReqSeq = AtomicLong(1_000_000L)

private suspend fun streamLlmForeground(
    context: Context,
    remote: com.melonhu.echovault.core.ai.IAiInference,
    prompt: String,
    onText: suspend (String) -> Unit
): String = coroutineScope {
    val reqId = classroomReqSeq.incrementAndGet()
    val buf = StringBuilder()
    val tokenChannel = Channel<String>(Channel.UNLIMITED)
    val callback = object : IAiStreamCallback.Stub() {
        override fun onToken(chunk: String?) {
            if (!chunk.isNullOrEmpty()) {
                tokenChannel.trySend(chunk)
            }
        }
    }
    val collector = launch(Dispatchers.Default) {
        var lastEmitMs = 0L
        for (chunk in tokenChannel) {
            buf.append(chunk)
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastEmitMs >= 80L || chunk.contains('\n')) {
                lastEmitMs = now
                onText(buf.toString())
            }
        }
    }
    val gen = async(Dispatchers.IO) {
        remote.generateForegroundStreaming(prompt, reqId, callback)
    }
    try {
        while (!gen.isCompleted) {
            delay(300)
            check(LlmPolicy.foregroundEligible(context))
        }
        val finalAnswer = gen.await()
        tokenChannel.close()
        collector.join()
        if (finalAnswer.isNotBlank()) onText(finalAnswer)
        finalAnswer
    } finally {
        tokenChannel.close()
        withContext(NonCancellable + Dispatchers.IO) {
            if (!gen.isCompleted) runCatching { remote.cancelForeground(reqId) }
            runCatching { remote.finishGenerate() }
            runCatching { collector.cancelAndJoin() }
        }
    }
}

private fun frameRms(samples: FloatArray, offset: Int, count: Int): Float {
    if (count <= 0) return 0f
    var sum = 0.0
    for (i in offset until offset + count) {
        val v = samples[i].toDouble()
        sum += v * v
    }
    return sqrt(sum / count).toFloat()
}

private suspend fun capture(
    context: Context,
    onStatus: suspend (String) -> Unit,
    onLevel: suspend (Float) -> Unit,
    onDrop: suspend () -> Unit,
    emit: suspend (String) -> Unit
) = withContext(Dispatchers.IO) {
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    val guardian = GuardianControlClient(context)
    val lease = android.os.Binder()
    val acquired = runCatching { guardian.call { it.acquireClassroomMic(lease) } }.getOrNull() == true
    check(acquired) { "无法暂停守护录音，请检查守护服务连接" }
    try {
        delay(150) // Allow :guardian ambient capture to yield microphone cleanly.
        val engine = SenseVoiceAsrEngine(context, StorageTierManager.create(context))
        engine.bound { remote ->
            // Pre-warm SenseVoice in :ai concurrently so the first speech chunk isn't delayed.
            val warmup = launch(Dispatchers.IO) {
                runCatching { remote.prepareCaptions() }
            }
            val blocks = Channel<FloatArray>(16)
            val reader = launch {
                val recorder = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(16000)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build()
                    )
                    .setBufferSizeInBytes(192000).build()
                val frame = FloatArray(320) // 20 ms frame @ 16 kHz
                val minChunkSamples = 40_000 // 2.5 s
                val maxChunkSamples = 96_000 // 6.0 s
                val buffer = FloatArray(maxChunkSamples + 1600)
                var used = 0
                var quietFrames = 0
                var hasVoice = false
                var levelEmitTick = 0
                try {
                    check(recorder.state == AudioRecord.STATE_INITIALIZED) { "课堂麦克风初始化失败" }
                    ensureActive()
                    recorder.startRecording()
                    onStatus("实时识别中…")
                    while (isActive) {
                        var frameUsed = 0
                        while (frameUsed < frame.size) {
                            ensureActive()
                            val n = recorder.read(frame, frameUsed, frame.size - frameUsed, AudioRecord.READ_NON_BLOCKING)
                            check(n >= 0)
                            if (n == 0) delay(15)
                            frameUsed += n
                        }
                        val rms = frameRms(frame, 0, frame.size)
                        levelEmitTick++
                        if (levelEmitTick >= 4) {
                            levelEmitTick = 0
                            onLevel((rms * 4.5f).coerceIn(0f, 1f))
                        }
                        if (rms > 0.015f) {
                            hasVoice = true
                            quietFrames = 0
                        } else {
                            quietFrames++
                        }
                        frame.copyInto(buffer, used)
                        used += frame.size

                        val pauseTriggered = used >= minChunkSamples && hasVoice && quietFrames >= 9 // ~180 ms pause
                        val maxReached = used >= maxChunkSamples
                        if (pauseTriggered || maxReached) {
                            val cut = if (pauseTriggered) {
                                used
                            } else {
                                SpeechChunker.findSplit(buffer, used, minChunkSamples, maxChunkSamples)
                            }
                            if (cut >= 1600 && hasVoice) {
                                val chunk = buffer.copyOf(cut)
                                if (blocks.trySend(chunk).isFailure) {
                                    chunk.fill(0f)
                                    onDrop()
                                }
                            }
                            val remain = used - cut
                            if (remain > 0) buffer.copyInto(buffer, 0, cut, used)
                            buffer.fill(0f, remain, used)
                            used = remain
                            quietFrames = 0
                            hasVoice = remain > 0 && frameRms(buffer, 0, remain) > 0.012f
                        }
                    }
                } finally {
                    if (used >= 1600 && hasVoice) {
                        val tail = buffer.copyOf(used)
                        if (blocks.trySend(tail).isFailure) tail.fill(0f)
                    }
                    frame.fill(0f)
                    buffer.fill(0f)
                    recorder.release()
                    blocks.close()
                }
            }
            try {
                warmup.join()
                for (samples in blocks) {
                    currentCoroutineContext().ensureActive()
                    val line = remote.caption(samples)
                    samples.fill(0f)
                    if (line.isNotBlank()) emit(line)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { warmup.cancel() }
                    runCatching { reader.cancelAndJoin() }
                    runCatching { remote.finishCaptions() }
                }
            }
        }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { guardian.call { it.releaseClassroomMic(lease) } }
        }
    }
}
