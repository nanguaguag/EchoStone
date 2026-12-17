package com.melonhu.echovault.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.core.ai.DigestFormat
import com.melonhu.echovault.core.ai.LlmPolicy
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.SenseVoiceAsrEngine
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.storage.ClassroomNote
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Classroom() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var noteJob by remember { mutableStateOf<Job?>(null) }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var outline by remember { mutableStateOf("") }
    var quiz by remember { mutableStateOf("") }
    var savedNotes by remember { mutableStateOf(emptyList<ClassroomNote>()) }
    var viewingNote by remember { mutableStateOf<ClassroomNote?>(null) }

    fun loadNotes() {
        scope.launch {
            savedNotes = withContext(Dispatchers.IO) {
                runCatching {
                    SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                        it.digests.recentClassroomNotes(10)
                    }
                }.getOrDefault(emptyList())
            }
        }
    }

    LaunchedEffect(Unit) { loadNotes() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (job != null) {
            job?.cancel()
            job = null
        }
        if (noteJob != null) {
            noteJob?.cancel()
            noteJob = null
        }
        val currentMsg = status?.first
        if (currentMsg == "正在使用本地 3B LLM 生成提纲与自测…" ||
            currentMsg == "实时识别中…" ||
            currentMsg == "正在准备课堂实时字幕…"
        ) {
            status = if (transcript.isNotEmpty()) {
                "切到后台已暂停生成，保留已转写文字" to BadgeTone.Neutral
            } else {
                null
            }
        }
    }

    viewingNote?.let { active ->
        AlertDialog(
            onDismissRequest = { viewingNote = null },
            title = { Text(active.title) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (active.outlineMarkdown.isNotBlank()) {
                        Text("课程提纲", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(active.outlineMarkdown, style = MaterialTheme.typography.bodySmall)
                    }
                    if (active.quizMarkdown.isNotBlank()) {
                        VaultDivider()
                        Text("课后自测", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(active.quizMarkdown, style = MaterialTheme.typography.bodySmall)
                    }
                    if (active.transcript.isNotBlank()) {
                        VaultDivider()
                        Text("课堂字幕原文", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(active.transcript, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingNote = null }) { Text("关闭") }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusBadge(
                label = when {
                    job != null -> "实时转写采集中"
                    noteJob != null -> "3B 本地生成中"
                    else -> "待机就绪"
                },
                tone = when {
                    job != null -> BadgeTone.Error
                    noteJob != null -> BadgeTone.Primary
                    else -> BadgeTone.Neutral
                }
            )
            if (transcript.isNotEmpty()) {
                Text(
                    "已记录 ${transcript.length} 字",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = {
                    if (job != null) {
                        job?.cancel()
                    } else {
                        transcript = ""
                        outline = ""
                        quiz = ""
                        status = "正在准备课堂实时字幕…" to BadgeTone.Neutral
                        job = scope.launch {
                            try {
                                capture(context) { line ->
                                    withContext(Dispatchers.Main) {
                                        status = "实时识别中…" to BadgeTone.Primary
                                        transcript = (if (transcript.isEmpty()) line else "$transcript\n$line").takeLast(32000)
                                    }
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                status = "无法开启：请检查录音权限、麦克风及 SenseVoice 模型" to BadgeTone.Error
                            } finally {
                                job = null
                                if (status?.first == "实时识别中…" || status?.first == "正在准备课堂实时字幕…") {
                                    status = if (transcript.isNotEmpty()) "字幕已暂停，可保存或生成提纲与自测" to BadgeTone.Success
                                    else null
                                }
                            }
                        }
                    }
                },
                colors = if (job != null) ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ) else ButtonDefaults.buttonColors()
            ) { Text(if (job == null) "开始课堂字幕" else "停止字幕") }

            FilledTonalButton(
                onClick = {
                    val body = transcript.trim()
                    if (body.isEmpty() || noteJob != null) return@FilledTonalButton
                    status = "正在使用本地 3B LLM 生成提纲与自测…" to BadgeTone.Primary
                    noteJob = scope.launch(Dispatchers.IO) {
                        try {
                            val storage = StorageTierManager.create(context)
                            val models = ModelManager(storage)
                            check(LlmPolicy.foregroundEligible(context) && models.installed(ModelManager.qwen))
                            val engine = SenseVoiceAsrEngine(context, storage)
                            val answer = engine.bound { remote ->
                                kotlinx.coroutines.coroutineScope {
                                    val reqId = classroomReqSeq.incrementAndGet()
                                    val gen = async(Dispatchers.IO) {
                                        remote.generateForeground(DigestFormat.classroomPrompt(body), reqId)
                                    }
                                    try {
                                        while (!gen.isCompleted) {
                                            delay(300)
                                            check(LlmPolicy.foregroundEligible(context))
                                        }
                                        gen.await()
                                    } finally {
                                        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                                            if (!gen.isCompleted) runCatching { remote.cancelForeground(reqId) }
                                            runCatching { remote.finishGenerate() }
                                        }
                                    }
                                }
                            }
                            check(answer.isNotBlank())
                            val (parsedOutline, parsedQuiz) = DigestFormat.parseClassroomNotes(answer)
                            val title = "课堂笔记 ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}"
                            SqlcipherSegmentStore(context, storage).use {
                                it.digests.saveClassroomNote(
                                    ClassroomNote(
                                        createdEpochMs = System.currentTimeMillis(),
                                        title = title,
                                        transcript = body,
                                        outlineMarkdown = parsedOutline,
                                        quizMarkdown = parsedQuiz
                                    )
                                )
                            }
                            withContext(Dispatchers.Main) {
                                outline = parsedOutline
                                quiz = parsedQuiz
                                status = "已生成并加密保存课程笔记" to BadgeTone.Success
                            }
                            loadNotes()
                        } catch (cancel: CancellationException) {
                            withContext(Dispatchers.Main + NonCancellable) {
                                if (status?.first == "正在使用本地 3B LLM 生成提纲与自测…") {
                                    status = "已暂停生成，保留当前字幕" to BadgeTone.Neutral
                                }
                            }
                            throw cancel
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) {
                                status = "生成失败：需 >= 8 GB 内存、正常温控且已安装 3B LLM 模型" to BadgeTone.Error
                            }
                        } finally {
                            noteJob = null
                        }
                    }
                },
                enabled = job == null && noteJob == null && transcript.isNotBlank()
            ) { Text("生成提纲与自测") }

            if (transcript.isNotBlank() && job == null) {
                OutlinedButton(
                    onClick = {
                        val body = transcript.trim()
                        scope.launch(Dispatchers.IO) {
                            val title = "课堂字幕 ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}"
                            val ok = runCatching {
                                SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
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
                            }.isSuccess
                            withContext(Dispatchers.Main) {
                                status = if (ok) "已加密保存课堂文字记录" to BadgeTone.Success
                                else "保存失败" to BadgeTone.Error
                            }
                            if (ok) loadNotes()
                        }
                    }
                ) { Text("仅保存文字笔记") }
            }
        }

        if (noteJob != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        status?.let { (msg, tone) ->
            InlineStatusBanner(
                message = msg,
                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = tone
            )
        }

        if (transcript.isNotEmpty()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = transcript.takeLast(1200),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                )
            }
        }

        if (outline.isNotEmpty()) {
            VaultDivider()
            Text("课程提纲", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(outline, style = MaterialTheme.typography.bodyMedium)
        }
        if (quiz.isNotEmpty()) {
            VaultDivider()
            Text("课后自测", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(quiz, style = MaterialTheme.typography.bodyMedium)
        }
        if (savedNotes.isNotEmpty()) {
            VaultDivider()
            Text("历史课堂笔记 (${savedNotes.size})", style = MaterialTheme.typography.titleSmall.tabular())
            savedNotes.forEach { saved ->
                Surface(
                    onClick = { viewingNote = saved },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                saved.title,
                                style = MaterialTheme.typography.labelLarge.tabular(),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val deleted = runCatching {
                                            SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                                                it.digests.deleteClassroomNote(saved.id)
                                            }
                                        }.getOrDefault(false)
                                        if (deleted) {
                                            loadNotes()
                                        } else {
                                            withContext(Dispatchers.Main) {
                                                status = "删除笔记失败" to BadgeTone.Error
                                            }
                                        }
                                    }
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                        Text(
                            text = if (saved.outlineMarkdown.isNotBlank()) saved.outlineMarkdown.take(240)
                            else saved.transcript.take(160),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private val classroomReqSeq = java.util.concurrent.atomic.AtomicLong(1_000_000L)

private suspend fun capture(context: Context, emit: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    val guardian = GuardianControlClient(context)
    val lease = android.os.Binder()
    val acquired = runCatching { guardian.call { it.acquireClassroomMic(lease) } }.getOrNull() == true
    check(acquired) { "无法暂停守护录音，请检查守护服务连接" }
    try {
        delay(150) // Allow :guardian ambient capture to yield microphone cleanly.
        val engine = SenseVoiceAsrEngine(context, StorageTierManager.create(context))
        engine.bound { remote ->
            val blocks = Channel<FloatArray>(2)
            val reader = launch {
                val recorder = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(16000)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                    .setBufferSizeInBytes(192000).build()
                try {
                    check(recorder.state == AudioRecord.STATE_INITIALIZED) { "课堂麦克风初始化失败" }
                    ensureActive()
                    recorder.startRecording()
                    while (isActive) {
                        val samples = FloatArray(48000)
                        var used = 0
                        while (used < samples.size) {
                            ensureActive()
                            val n = recorder.read(samples, used, samples.size - used, AudioRecord.READ_NON_BLOCKING)
                            check(n >= 0)
                            if (n == 0) delay(20)
                            used += n
                        }
                        blocks.trySend(samples)
                    }
                } finally {
                    recorder.release()
                    blocks.close()
                }
            }
            try {
                for (samples in blocks) {
                    currentCoroutineContext().ensureActive()
                    val line = remote.caption(samples)
                    samples.fill(0f)
                    if (line.isNotBlank()) emit(line)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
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
