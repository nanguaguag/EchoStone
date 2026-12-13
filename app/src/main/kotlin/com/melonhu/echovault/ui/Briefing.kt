package com.melonhu.echovault.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.R
import com.melonhu.echovault.core.ai.DigestFormat
import com.melonhu.echovault.storage.ActionItem
import com.melonhu.echovault.storage.CoachMetric
import com.melonhu.echovault.storage.DailyHealthMetric
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal fun selfBubble(label: String?) = label?.startsWith("本人 · ") == true
internal fun recoveryWords(value: String) = value.trim().split(Regex("\\s+")).also { require(it.size == 24) }
internal fun dosimeterFraction(exposureMs: Long, dailyBudgetMs: Long = 3_600_000L): Float =
    (exposureMs.toFloat() / dailyBudgetMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)

@Composable
internal fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

private val sourceLink = Regex("""^- \[ ] (.+) \[回听]\(echo://segment/([a-fA-F0-9-]+)/(\d+)\)$""")

@Composable
internal fun Briefing(vm: TimelineViewModel) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    var digest by remember { mutableStateOf("") }
    var digestDay by remember { mutableStateOf(LocalDate.now().minusDays(1).toString()) }
    var actionItems by remember { mutableStateOf(emptyList<ActionItem>()) }
    var coachMetrics by remember { mutableStateOf(emptyList<CoachMetric>()) }
    var history by remember { mutableStateOf<com.melonhu.echovault.storage.AcousticHistory?>(null) }
    var metrics by remember { mutableStateOf(emptyList<DailyHealthMetric>()) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val lines = remember(digest) { digest.lines().filter { it.isNotBlank() && !sourceLink.matches(it) } }

    fun reload() {
        scope.launch {
            runCatching {
                val data = withContext(Dispatchers.IO) {
                    SqlcipherSegmentStore(context, StorageTierManager.create(context)).use { store ->
                        val latest = store.digests.latest()
                        val day = store.digests.latestDay() ?: LocalDate.now().minusDays(1).toString()
                        val items = store.digests.actionItems(day)
                        val coach = store.digests.recentCoachMetrics(5)
                        val health = store.health.recent()
                        listOf(latest, day, items, coach, health, store.health.analytics(LocalDate.now()))
                    }
                }
                digest = data[0] as String
                digestDay = data[1] as String
                @Suppress("UNCHECKED_CAST")
                actionItems = data[2] as List<ActionItem>
                @Suppress("UNCHECKED_CAST")
                coachMetrics = data[3] as List<CoachMetric>
                @Suppress("UNCHECKED_CAST")
                metrics = data[4] as List<DailyHealthMetric>
                history = data[5] as com.melonhu.echovault.storage.AcousticHistory
            }.onFailure { message = "无法读取加密记录" }
        }
    }

    val exportMd = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val content = buildString {
            appendLine(digest)
            if (actionItems.isNotEmpty()) {
                appendLine()
                for (item in actionItems) {
                    val mark = if (item.completed) "x" else " "
                    appendLine("- [$mark] ${item.description} [回听](echo://segment/${item.segmentUuid}/${item.startOffsetMs})")
                }
            }
        }
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(content.toByteArray()) }
                    "已导出明文 Markdown 日报"
                }.getOrDefault("导出失败")
            }
        }
    }

    val exportIcs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        val ics = DigestFormat.toIcsCalendar(digestDay, actionItems)
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(ics.toByteArray()) }
                    "已导出日历待办 (.ics)"
                }.getOrDefault("日历导出失败")
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.briefing_title), style = MaterialTheme.typography.headlineMedium) }
        item { Panel("课堂模式 · 实时字幕与笔记") { Classroom() } }
        item {
            Panel("每日 AI 简报与待办（外挂海马体）") {
                if (digest.isEmpty()) Text("尚无日报。需导入 3B 模型，并在充电熄屏且 >=8GB 内存的夜间自动生成。")
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({
                        gate?.suppressNextStopLock()
                        exportMd.launch("digest-$digestDay.md")
                    }) { Text("导出 Markdown") }
                    if (actionItems.isNotEmpty()) {
                        TextButton({
                            gate?.suppressNextStopLock()
                            exportIcs.launch("todos-$digestDay.ics")
                        }) { Text("导出日历 (.ics)") }
                    }
                }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
            }
        }
        item { BriefingSync(actionItems) { gate?.suppressNextStopLock() } }
        item { history?.let { HealthAnalyticsCharts(metrics, it) } }
        itemsIndexed(lines) { _, line ->
            Text(line.removePrefix("# "), style = MaterialTheme.typography.bodyMedium)
        }
        if (actionItems.isNotEmpty()) {
            item { Text("口头待办清单（持久化）", style = MaterialTheme.typography.titleMedium) }
            items(actionItems, key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = item.completed,
                        onCheckedChange = { checked ->
                            actionItems = actionItems.map { if (it.id == item.id) it.copy(completed = checked) else it }
                            scope.launch(Dispatchers.IO) {
                                runCatching {
                                    SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                                        it.digests.setActionCompleted(item.id, checked)
                                    }
                                }
                            }
                        }
                    )
                    Text(item.description, Modifier.weight(1f))
                    TextButton({ vm.jump(item.segmentUuid, item.startOffsetMs) }) { Text("回听") }
                }
            }
        }
        if (coachMetrics.isNotEmpty()) {
            item {
                Panel("沟通教练 · 会议与通话复盘") {
                    coachMetrics.forEach { coach ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${coach.day} · ${coach.speechRateCpm} 字/分 · 口头禅 ${coach.fillerCount} · 插话 ${coach.interruptions}",
                                    style = MaterialTheme.typography.labelLarge)
                                Text(coach.coachingNote, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton({ vm.jump(coach.segmentUuid, 0L) }) { Text("回听") }
                        }
                    }
                }
            }
        }
        item {
            Panel("声学健康雷达 · 睡眠与 >85 dB 噪声剂量") {
                Text("汇总模型识别次数与高声压暴露时长（基于标准 94 dB 参考偏移，不构成临床诊断）。",
                    style = MaterialTheme.typography.bodySmall)
                if (metrics.isEmpty()) Text("暂无数据，请检查声音分类模型。")
                metrics.forEach { metric ->
                    HorizontalDivider()
                    val exposureMin = metric.exposureMs / 60000L
                    val fraction = dosimeterFraction(metric.exposureMs)
                    Text(metric.day, style = MaterialTheme.typography.titleMedium)
                    Text("鼾声 ${metric.snore} · 磨牙 ${metric.bruxism} · 咳嗽 ${metric.cough} · 喷嚏 ${metric.sneeze} · 呼吸间隔 ${metric.gaps}")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(">85 dB 噪声剂量", style = MaterialTheme.typography.labelSmall)
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.weight(1f),
                            color = if (fraction >= 0.8f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Text("${exposureMin} 分钟", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
