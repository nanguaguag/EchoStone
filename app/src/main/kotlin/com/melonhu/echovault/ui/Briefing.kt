package com.melonhu.echovault.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.R
import com.melonhu.echovault.core.ai.DigestFormat
import com.melonhu.echovault.core.ai.LlmPolicy
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.storage.AcousticHistory
import com.melonhu.echovault.storage.ActionItem
import com.melonhu.echovault.storage.CoachMetric
import com.melonhu.echovault.storage.DailyHealthMetric
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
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
    TonalSectionCard(title = title, content = content)
}

private val sourceLink = Regex("""^- \[ ] (.+) \[回听]\(echo://segment/([a-fA-F0-9-]+)/(\d+)\)$""")

private data class BriefingSnapshot(
    val digest: String,
    val digestDay: String,
    val actionItems: List<ActionItem>,
    val coachMetrics: List<CoachMetric>,
    val metrics: List<DailyHealthMetric>,
    val history: AcousticHistory,
    val qwenInstalled: Boolean,
    val cedInstalled: Boolean,
    val computeReady: Boolean
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun Briefing(vm: TimelineViewModel) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    var digest by remember { mutableStateOf("") }
    var digestDay by remember { mutableStateOf(LocalDate.now().minusDays(1).toString()) }
    var actionItems by remember { mutableStateOf(emptyList<ActionItem>()) }
    var coachMetrics by remember { mutableStateOf(emptyList<CoachMetric>()) }
    var history by remember { mutableStateOf<AcousticHistory?>(null) }
    var metrics by remember { mutableStateOf(emptyList<DailyHealthMetric>()) }
    var qwenInstalled by remember { mutableStateOf(false) }
    var cedInstalled by remember { mutableStateOf(false) }
    var computeReady by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var digestExpanded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    val scope = rememberCoroutineScope()
    val lines = remember(digest) { digest.lines().filter { it.isNotBlank() && !sourceLink.matches(it) } }

    fun reload() {
        scope.launch {
            refreshing = true
            try {
                val snap = withContext(Dispatchers.IO) {
                    val storage = StorageTierManager.create(context)
                    val models = ModelManager(storage)
                    val qwenOk = models.installed(ModelManager.qwen)
                    val cedOk = models.installed(ModelManager.ced) && models.installed(ModelManager.labels)
                    val llmEligible = runCatching { LlmPolicy.foregroundEligible(context) }.getOrDefault(false)
                    SqlcipherSegmentStore(context, storage).use { store ->
                        val latest = store.digests.latest()
                        val day = store.digests.latestDay() ?: LocalDate.now().minusDays(1).toString()
                        val items = store.digests.actionItems(day)
                        val coach = store.digests.recentCoachMetrics(5)
                        val health = store.health.recent()
                        val hist = store.health.analytics(LocalDate.now())
                        BriefingSnapshot(latest, day, items, coach, health, hist, qwenOk, cedOk, llmEligible)
                    }
                }
                digest = snap.digest
                digestDay = snap.digestDay
                actionItems = snap.actionItems
                coachMetrics = snap.coachMetrics
                metrics = snap.metrics
                history = snap.history
                qwenInstalled = snap.qwenInstalled
                cedInstalled = snap.cedInstalled
                computeReady = snap.computeReady
            } catch (_: Exception) {
                message = "无法读取加密回顾记录" to BadgeTone.Error
            } finally {
                refreshing = false
            }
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
                    "已导出明文 Markdown 日报" to BadgeTone.Success
                }.getOrDefault("导出 Markdown 失败" to BadgeTone.Error)
            }
        }
    }

    val exportIcs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        val ics = DigestFormat.toIcsCalendar(digestDay, actionItems)
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(ics.toByteArray()) }
                    "已导出日历待办 (.ics)" to BadgeTone.Success
                }.getOrDefault("日历导出失败" to BadgeTone.Error)
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.briefing_title), style = MaterialTheme.typography.headlineMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusBadge(
                        label = if (qwenInstalled) "3B 模型已就绪" else "3B 模型未安装",
                        tone = if (qwenInstalled) BadgeTone.Success else BadgeTone.Neutral
                    )
                    StatusBadge(
                        label = if (cedInstalled) "健康标签已就绪" else "健康标签未安装",
                        tone = if (cedInstalled) BadgeTone.Success else BadgeTone.Neutral
                    )
                    StatusBadge(
                        label = if (computeReady) "内存/温控正常" else "算力或温控受限",
                        tone = if (computeReady) BadgeTone.Secondary else BadgeTone.Warning
                    )
                }
            }
            IconButton(onClick = { reload() }, enabled = !refreshing) {
                Icon(Icons.Outlined.Refresh, contentDescription = "刷新回顾与健康数据")
            }
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { reload() },
            modifier = Modifier.weight(1f)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = VaultDimens.ScreenHorizontal,
                    end = VaultDimens.ScreenHorizontal,
                    top = 6.dp,
                    bottom = VaultDimens.BottomNavClearance
                ),
                verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
            ) {
                item {
                    TonalSectionCard(
                        title = "课堂模式 · 实时字幕与笔记",
                        subtitle = "前台按需开启并自动协调 :guardian 麦克风退避。",
                        icon = Icons.Outlined.GraphicEq
                    ) {
                        Classroom()
                    }
                }

                item {
                    TonalSectionCard(
                        title = "每日 AI 简报（外挂海马体）",
                        icon = Icons.AutoMirrored.Outlined.Article,
                        badge = {
                            StatusBadge(digestDay, tone = BadgeTone.Secondary)
                        }
                    ) {
                        if (digest.isEmpty()) {
                            InlineStatusBanner(
                                message = "尚无每日简报。需安装 3B 大模型，并在充电 + 熄屏 + 非计费 Wi-Fi 且 >= 8 GB 内存的夜间自动生成。",
                                icon = Icons.Outlined.Info,
                                tone = BadgeTone.Neutral
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                StatusBadge("口头待办：${actionItems.size} 条", tone = BadgeTone.Neutral)
                                StatusBadge("沟通复盘：${coachMetrics.size} 场", tone = BadgeTone.Neutral)
                            }
                        } else {
                            val visibleLines = if (digestExpanded || lines.size <= 6) lines else lines.take(6)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (line in visibleLines) {
                                    Text(
                                        text = line.removePrefix("# "),
                                        style = if (line.startsWith("#")) MaterialTheme.typography.titleSmall
                                        else MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                            if (lines.size > 6) {
                                TextButton(
                                    onClick = { digestExpanded = !digestExpanded },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(if (digestExpanded) "收起完整简报" else "展开全部 ${lines.size} 行")
                                }
                            }
                            VaultDivider()
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        gate?.suppressNextStopLock()
                                        exportMd.launch("digest-$digestDay.md")
                                    }
                                ) {
                                    Icon(Icons.Outlined.Share, null, Modifier.size(16.dp))
                                    Text(" 导出 Markdown")
                                }
                                if (actionItems.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = {
                                            gate?.suppressNextStopLock()
                                            exportIcs.launch("todos-$digestDay.ics")
                                        }
                                    ) { Text("导出日历 (.ics)") }
                                }
                            }
                        }
                        message?.let { (msg, tone) ->
                            InlineStatusBanner(
                                message = msg,
                                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                                tone = tone
                            )
                        }
                    }
                }

                if (actionItems.isNotEmpty()) {
                    item {
                        val doneCount = actionItems.count { it.completed }
                        TonalSectionCard(
                            title = "口头待办清单（持久化）",
                            badge = {
                                StatusBadge(
                                    label = "$doneCount / ${actionItems.size} 已完成",
                                    tone = if (doneCount == actionItems.size) BadgeTone.Success else BadgeTone.Primary
                                )
                            }
                        ) {
                            actionItems.forEachIndexed { idx, item ->
                                if (idx > 0) VaultDivider()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Checkbox(
                                        checked = item.completed,
                                        onCheckedChange = { checked ->
                                            actionItems = actionItems.map {
                                                if (it.id == item.id) it.copy(completed = checked) else it
                                            }
                                            scope.launch(Dispatchers.IO) {
                                                runCatching {
                                                    SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                                                        it.digests.setActionCompleted(item.id, checked)
                                                    }
                                                }
                                            }
                                        }
                                    )
                                    Text(
                                        text = item.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None,
                                        color = if (item.completed) MaterialTheme.colorScheme.onSurfaceVariant
                                        else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { vm.jump(item.segmentUuid, item.startOffsetMs) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Outlined.PlayCircle, null, Modifier.size(16.dp))
                                        Text(" 回听")
                                    }
                                }
                            }
                        }
                    }
                }

                item { BriefingSync(actionItems) { gate?.suppressNextStopLock() } }

                if (coachMetrics.isNotEmpty()) {
                    item {
                        TonalSectionCard(
                            title = "沟通教练 · 会议与通话复盘",
                            subtitle = "自动统计语速、口头禅与插话频次，点击回听定位原声。"
                        ) {
                            coachMetrics.forEachIndexed { idx, coach ->
                                if (idx > 0) VaultDivider()
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(coach.day, style = MaterialTheme.typography.titleSmall.tabular())
                                        TextButton(
                                            onClick = { vm.jump(coach.segmentUuid, 0L) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(Icons.Outlined.PlayCircle, null, Modifier.size(16.dp))
                                            Text(" 回听")
                                        }
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        StatusBadge("${coach.speechRateCpm} 字/分", tone = BadgeTone.Primary)
                                        StatusBadge("口头禅 ${coach.fillerCount}", tone = BadgeTone.Secondary)
                                        StatusBadge("插话 ${coach.interruptions}", tone = BadgeTone.Tertiary)
                                    }
                                    Text(
                                        coach.coachingNote,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                item { history?.let { HealthAnalyticsCharts(metrics, it) } }

                item {
                    TonalSectionCard(
                        title = "声学健康雷达 · 睡眠与 >85 dB 噪声剂量",
                        subtitle = "基于标准 94 dB 参考偏移估算高声压暴露时长与夜间声音事件，仅作趋势参考，不构成临床诊断。"
                    ) {
                        if (metrics.isEmpty()) {
                            InlineStatusBanner(
                                message = "暂无声学健康数据。安装 CED 声学标签模型后将在夜间自动分析睡眠段。",
                                icon = Icons.Outlined.Info,
                                tone = BadgeTone.Neutral
                            )
                        }
                        metrics.forEachIndexed { idx, metric ->
                            if (idx > 0) VaultDivider()
                            val exposureMin = metric.exposureMs / 60000L
                            val fraction = dosimeterFraction(metric.exposureMs)
                            val pct = (fraction * 100).toInt()
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(metric.day, style = MaterialTheme.typography.titleSmall.tabular())
                                    StatusBadge(
                                        label = ">85 dB ${exposureMin} 分钟 ($pct%)",
                                        tone = if (fraction >= 0.8f) BadgeTone.Error else BadgeTone.Primary
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    StatusBadge("鼾声 ${metric.snore}", tone = BadgeTone.Neutral)
                                    StatusBadge("磨牙 ${metric.bruxism}", tone = BadgeTone.Neutral)
                                    StatusBadge("咳嗽 ${metric.cough}", tone = BadgeTone.Neutral)
                                    StatusBadge("喷嚏 ${metric.sneeze}", tone = BadgeTone.Neutral)
                                    StatusBadge("呼吸间隔 ${metric.gaps}", tone = BadgeTone.Neutral)
                                }
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (fraction >= 0.8f) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary,
                                    strokeCap = StrokeCap.Round
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
