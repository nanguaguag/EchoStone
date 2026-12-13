package com.melonhu.echovault.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.core.ai.RagFormat
import com.melonhu.echovault.core.ai.RagQueryEngine
import com.melonhu.echovault.core.ai.RagTurn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExobrainRagSheet(filters: SearchFilters, vm: TimelineViewModel) {
    var show by remember { mutableStateOf(false) }
    AssistChip({ show = true }, { Text("外挂大脑问答") })
    if (!show) return
    val context = LocalContext.current.applicationContext
    val engine = remember { RagQueryEngine(context) }
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf<Boolean?>(null) }
    var history by remember { mutableStateOf(emptyList<RagTurn>()) }
    var input by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var week by remember { mutableStateOf(false) }
    fun dismiss() {
        job?.cancel()
        show = false
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { dismiss() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { dismiss() }
    LaunchedEffect(Unit) {
        ready = try { engine.available() } catch (_: IllegalStateException) { false }
    }
    ModalBottomSheet(::dismiss) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("外挂大脑问答", style = MaterialTheme.typography.titleLarge)
            Text(when (ready) {
                true -> "离线问答 · 内存及温度正常，模型文件已就绪。推理时校验完整性。"
                false -> RagFormat.unavailable
                null -> "检查模型和设备状态…"
            })
            if (filters.cell != null) Text("仅检索声音地图所选地点")
            Text("说话人：${filters.speaker ?: "全部"} · 来源：${filters.source ?: "全部"}")
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                FilterChip(week, { week = !week }, { Text("仅近七天") }, enabled = job == null)
                for (q in listOf("会议有哪些待办？", "上次讨论的截止日期是哪天？")) {
                    AssistChip({ input = q }, { Text(q) })
                }
            }
            OutlinedTextField(input, { input = it.take(180) }, label = { Text("向本地记忆提问") },
                modifier = Modifier.fillMaxWidth(), maxLines = 4)
            if (job != null) {
                TextButton({ job?.cancel() }) { Text("停止生成") }
            } else {
                Button({
                    val question = input.trim()
                    input = ""
                    job = scope.launch {
                        try {
                            val since = if (week) System.currentTimeMillis() - 604800000L else 0L
                            val turn = engine.ask(question, history, filters.speaker, filters.source,
                                since, place = filters.cell)
                            history = history.takeLast(5) + turn
                        } finally {
                            job = null
                        }
                    }
                }, enabled = input.isNotBlank() && ready == true) { Text("提问") }
            }
            for (turn in history.asReversed()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(turn.question, style = MaterialTheme.typography.titleMedium)
                        Text(turn.answer)
                        for (ref in turn.sources) {
                            AssistChip({
                                dismiss()
                                vm.jump(ref.segmentUuid, ref.startOffsetMs)
                            }, {
                                val date = DateFormat.getDateTimeInstance().format(Date(ref.timestampEpochMs))
                                val speakerSuffix = ref.speaker?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                                Text("[原文#${ref.index}] $date$speakerSuffix")
                            })
                            Text(ref.excerpt, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
