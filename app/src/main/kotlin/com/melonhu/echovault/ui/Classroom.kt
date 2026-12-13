package com.melonhu.echovault.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
internal fun Classroom() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var noteJob by remember { mutableStateOf<Job?>(null) }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var outline by remember { mutableStateOf("") }
    var quiz by remember { mutableStateOf("") }
    var savedNotes by remember { mutableStateOf(emptyList<ClassroomNote>()) }

    fun loadNotes() {
        scope.launch {
            savedNotes = withContext(Dispatchers.IO) {
                runCatching {
                    SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                        it.digests.recentClassroomNotes(5)
                    }
                }.getOrDefault(emptyList())
            }
        }
    }

    LaunchedEffect(Unit) { loadNotes() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        job?.cancel()
        noteJob?.cancel()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "课堂实时字幕 · 仅前台主动开启，自动协调麦克风退避；下课后可按需本地生成提纲与自测题。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (job != null) {
                        job?.cancel()
                    } else {
                        transcript = ""
                        outline = ""
                        quiz = ""
                        status = "正在准备课堂实时字幕…"
                        job = scope.launch {
                            try {
                                capture(context) { line ->
                                    withContext(Dispatchers.Main) {
                                        status = "实时识别中…"
                                        transcript = (if (transcript.isEmpty()) line else "$transcript\n$line").takeLast(32000)
                                    }
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                status = "无法开启，请检查录音权限、麦克风及 SenseVoice 模型。"
                            } finally {
                                job = null
                                if (status == "实时识别中…" || status == "正在准备课堂实时字幕…") {
                                    status = if (transcript.isNotEmpty()) "字幕已暂停，可保存或生成笔记" else ""
                                }
                            }
                        }
                    }
                }
            ) { Text(if (job == null) "开始课堂字幕" else "停止字幕") }

            FilledTonalButton(
                onClick = {
                    val body = transcript.trim()
                    if (body.isEmpty() || noteJob != null) return@FilledTonalButton
                    status = "正在使用本地 3B LLM 生成提纲与自测…"
                    noteJob = scope.launch(Dispatchers.IO) {
                        try {
                            val storage = StorageTierManager.create(context)
                            val models = ModelManager(storage)
                            check(LlmPolicy.foregroundEligible(context) && models.installed(ModelManager.qwen))
                            val engine = SenseVoiceAsrEngine(context, storage)
                            val answer = engine.bound { remote ->
                                try {
                                    remote.generateForeground(DigestFormat.classroomPrompt(body), 0L)
                                } finally {
                                    runCatching { remote.finishGenerate() }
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
                                status = "已生成并加密保存课程笔记"
                            }
                            loadNotes()
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) {
                                status = "生成失败：需 >=8GB 内存、正常温控且已导入 3B LLM 模型"
                            }
                        } finally {
                            noteJob = null
                        }
                    }
                },
                enabled = job == null && noteJob == null && transcript.isNotBlank()
            ) { Text("生成提纲与自测") }
        }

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
                            status = if (ok) "已加密保存课堂文字记录" else "保存失败"
                        }
                        if (ok) loadNotes()
                    }
                }
            ) { Text("仅保存文字笔记") }
        }

        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        if (transcript.isNotEmpty()) Text(transcript.takeLast(800), style = MaterialTheme.typography.bodyMedium)
        if (outline.isNotEmpty()) {
            HorizontalDivider()
            Text(outline, style = MaterialTheme.typography.bodyMedium)
        }
        if (quiz.isNotEmpty()) {
            HorizontalDivider()
            Text(quiz, style = MaterialTheme.typography.bodyMedium)
        }
        if (savedNotes.isNotEmpty()) {
            HorizontalDivider()
            Text("历史课堂笔记", style = MaterialTheme.typography.titleSmall)
            savedNotes.forEach { saved ->
                Text(saved.title, style = MaterialTheme.typography.labelLarge)
                if (saved.outlineMarkdown.isNotBlank()) {
                    Text(saved.outlineMarkdown.take(240), style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(saved.transcript.take(160), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private suspend fun capture(context: Context, emit: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    val guardian = GuardianControlClient(context)
    runCatching { guardian.call { it.setClassroomMicActive(true) } }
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
                reader.cancel()
                runCatching { remote.finishCaptions() }
            }
        }
    } finally {
        runCatching { guardian.call { it.setClassroomMicActive(false) } }
    }
}
