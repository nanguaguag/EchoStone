package com.melonhu.echovault.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import com.melonhu.echovault.core.ai.RagFormat
import com.melonhu.echovault.core.ai.RagQueryEngine
import com.melonhu.echovault.core.ai.RagTurn
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ExobrainRagChip(onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text("问回响") },
        leadingIcon = { Icon(Icons.Outlined.Memory, null, Modifier.size(16.dp)) }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ExobrainRagSubpage(
    filters: SearchFilters,
    vm: TimelineViewModel,
    onBack: () -> Unit
) {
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
        onBack()
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { job?.cancel() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { job?.cancel() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { job?.cancel() }
    LaunchedEffect(Unit) {
        ready = try { engine.available() } catch (_: IllegalStateException) { false }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("问回响 · 离线问答") },
                navigationIcon = {
                    IconButton(onClick = ::dismiss) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            InlineStatusBanner(
                message = when (ready) {
                    true -> "本地模型与设备状态正常，随时可以提问。"
                    false -> RagFormat.unavailable
                    null -> "正在检查本地模型与设备状态…"
                },
                icon = if (ready == true) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = when (ready) {
                    true -> BadgeTone.Success
                    false -> BadgeTone.Warning
                    null -> BadgeTone.Neutral
                }
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusBadge("说话人：${filters.speaker ?: "全部"}", tone = BadgeTone.Secondary)
                StatusBadge("来源：${filters.source?.let(::sourceDisplayLabel) ?: "全部"}", tone = BadgeTone.Secondary)
                if (filters.cell != null) {
                    StatusBadge("限定声音地图所选地点", tone = BadgeTone.Primary)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = week,
                    onClick = { week = !week },
                    label = { Text("仅近 7 天") },
                    enabled = job == null
                )
                for (q in listOf("会议有哪些待办？", "上次讨论的截止日期是哪天？")) {
                    AssistChip(onClick = { input = q }, label = { Text(q) })
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(180) },
                label = { Text("向本地声学记忆提问") },
                supportingText = { Text("${input.length} / 180", style = MaterialTheme.typography.labelSmall.tabular()) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 4
            )
            if (job != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) {
                    Text("停止生成")
                }
            } else {
                Button(
                    onClick = {
                        val question = input.trim()
                        job = scope.launch {
                            try {
                                val since = if (week) System.currentTimeMillis() - 604800000L else 0L
                                val turn = engine.ask(
                                    question, history, filters.speaker, filters.source,
                                    since, place = filters.cell
                                )
                                history = history.takeLast(5) + turn
                                if (turn.answer != RagFormat.unavailable) {
                                    input = ""
                                }
                            } finally {
                                job = null
                            }
                        }
                    },
                    enabled = input.isNotBlank() && ready == true,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("开始本地检索与问答") }
            }
            for (turn in history.asReversed()) {
                TonalSectionCard(
                    title = turn.question,
                    tone = VaultSurfaceTone.Default
                ) {
                    Text(turn.answer, style = MaterialTheme.typography.bodyMedium)
                    if (turn.sources.isNotEmpty()) {
                        VaultDivider()
                        for (ref in turn.sources) {
                            val date = DateFormat.getDateTimeInstance().format(Date(ref.timestampEpochMs))
                            val speakerSuffix = ref.speaker?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            AssistChip(
                                onClick = {
                                    dismiss()
                                    vm.jump(ref.segmentUuid, ref.startOffsetMs)
                                },
                                label = {
                                    Text(
                                        "[原文 #${ref.index}] $date$speakerSuffix",
                                        style = MaterialTheme.typography.labelMedium.tabular()
                                    )
                                },
                                leadingIcon = { Icon(Icons.Outlined.PlayCircle, null, Modifier.size(16.dp)) }
                            )
                            Text(
                                ref.excerpt,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
