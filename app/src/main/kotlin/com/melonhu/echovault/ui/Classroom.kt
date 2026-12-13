package com.melonhu.echovault.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.core.ai.SenseVoiceAsrEngine
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

@Composable
internal fun Classroom() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var text by remember { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { job?.cancel() }
    Text("课堂字幕 · 请先取得现场同意。仅前台使用麦克风，不保存本次音频或字幕。")
    TextButton({
        if (job != null) {
            job?.cancel()
        } else {
            text = "正在准备字幕…"
            job = scope.launch {
                try {
                    capture(context) { line -> withContext(Dispatchers.Main) { text = (text + "\n" + line).takeLast(600) } }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    text = "无法开启，请检查录音权限、麦克风及语音识别模型。"
                } finally {
                    job = null
                }
            }
        }
    }) { Text(if (job == null) "开始课堂字幕" else "停止字幕") }
    if (text.isNotEmpty()) Text(text)
}

private suspend fun capture(context: Context, emit: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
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
}
