package com.melonhu.echovault.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.components.HelpInfoButton
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.KeyValueRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultAcousticLoader
import com.melonhu.echovault.ui.components.VaultCompactPolygonLoader
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultExpressivePolygonLoader
import com.melonhu.echovault.ui.components.VaultSkeletonLines
import com.melonhu.echovault.ui.theme.AppearancePrefs
import com.melonhu.echovault.ui.theme.BriefingModule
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

private val sourceLink = Regex("""^- \[ ] (.+) \[回听]\(echo://segment/([a-fA-F0-9-]+)/(\d+)\)$""")

private data class BriefingSnapshot(
    val digest: String,
    val digestDay: String,
    val actionItems: List<ActionItem>,
    val coachMetrics: List<CoachMetric>,
    val metrics: List<DailyHealthMetric>,
    val history: AcousticHistory,
    val stats30d: SqlcipherSegmentStore.ThirtyDayAudioStats,
    val savedClassroomCount: Int,
    val qwenInstalled: Boolean,
    val cedInstalled: Boolean,
    val computeReady: Boolean
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun Briefing(
    vm: TimelineViewModel,
    activeRoute: BriefingRoute = BriefingRoute.HOME,
    onOpenSubroute: (BriefingRoute) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    onOpenAppearanceSettings: () -> Unit = {}
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val appearance by AppearancePrefs.observe(context).collectAsStateWithLifecycle()
    var digest by remember { mutableStateOf("") }
    var digestDay by remember { mutableStateOf(LocalDate.now().minusDays(1).toString()) }
    var actionItems by remember { mutableStateOf(emptyList<ActionItem>()) }
    var coachMetrics by remember { mutableStateOf(emptyList<CoachMetric>()) }
    var history by remember { mutableStateOf<AcousticHistory?>(null) }
    var metrics by remember { mutableStateOf(emptyList<DailyHealthMetric>()) }
    var stats30d by remember { mutableStateOf<SqlcipherSegmentStore.ThirtyDayAudioStats?>(null) }
    var classroomCount by remember { mutableStateOf(0) }
    var qwenInstalled by remember { mutableStateOf(false) }
    var cedInstalled by remember { mutableStateOf(false) }
    var computeReady by remember { mutableStateOf(false) }
    var initialLoading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

    var showConditionsSheet by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val lines = remember(digest) { digest.lines().filter { it.isNotBlank() && !sourceLink.matches(it) } }

    fun reload(userInitiated: Boolean = false) {
        scope.launch {
            if (userInitiated) refreshing = true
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
                        val stats = store.thirtyDayAudioStats(LocalDate.now())
                        val notes = store.digests.recentClassroomNotes(10).size
                        BriefingSnapshot(latest, day, items, coach, health, hist, stats, notes, qwenOk, cedOk, llmEligible)
                    }
                }
                digest = snap.digest
                digestDay = snap.digestDay
                actionItems = snap.actionItems
                coachMetrics = snap.coachMetrics
                metrics = snap.metrics
                history = snap.history
                stats30d = snap.stats30d
                classroomCount = snap.savedClassroomCount
                qwenInstalled = snap.qwenInstalled
                cedInstalled = snap.cedInstalled
                computeReady = snap.computeReady
                if (message?.second == BadgeTone.Error || message?.first == "暂时无法读取加密洞察记录") {
                    message = null
                }
            } catch (_: Exception) {
                message = "暂时无法读取加密洞察记录" to BadgeTone.Error
            } finally {
                initialLoading = false
                if (userInitiated) refreshing = false
            }
        }
    }

    val exportMd = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        gate?.markSafCallback()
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
                    "已导出 Markdown 日报" to BadgeTone.Success
                }.getOrDefault("导出 Markdown 失败" to BadgeTone.Error)
            }
        }
    }

    val exportIcs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        gate?.markSafCallback()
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

    val tlState by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(tlState.status) {
        if (tlState.status == "来源已不可用") message = tlState.status to BadgeTone.Warning
    }
    LaunchedEffect(activeRoute, tlState.aiPipeline.digestRevision) { reload(userInitiated = false) }

    fun toggleAction(item: ActionItem, checked: Boolean) {
        actionItems = actionItems.map {
            if (it.id == item.id) it.copy(completed = checked) else it
        }
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                    it.digests.setActionCompleted(item.id, checked)
                }
            }.getOrDefault(false)
            if (!ok) {
                withContext(Dispatchers.Main) {
                    actionItems = actionItems.map {
                        if (it.id == item.id) it.copy(completed = !checked) else it
                    }
                    message = "无法更新待办状态" to BadgeTone.Error
                }
            }
        }
    }

    // Compact modal: Digest generation preconditions (? sheet)
    if (showConditionsSheet) {
        ModalBottomSheet(onDismissRequest = { showConditionsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VaultDimens.ScreenHorizontal)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("每日简报自动生成条件", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "每日简报与待办仅在夜间休息时于本地运行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TonalSectionCard {
                    KeyValueRow("摘要模型 (Qwen 3B)", if (qwenInstalled) "已就绪" else "未安装")
                    KeyValueRow("声音健康模型 (CED)", if (cedInstalled) "已就绪" else "未安装")
                    KeyValueRow("内存与温控", if (computeReady) "满足" else "受限")
                    KeyValueRow("自动时机", "充电 + 熄屏（不限 Wi-Fi）")
                }
                if (!qwenInstalled || !cedInstalled) {
                    Button(
                        onClick = {
                            showConditionsSheet = false
                            onOpenModels()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("前往下载离线模型") }
                }
                if (qwenInstalled) {
                    FilledTonalButton(
                        onClick = {
                            showConditionsSheet = false
                            vm.startManualAi(com.melonhu.echovault.core.ai.AiTaskStage.DIGEST)
                        },
                        enabled = !tlState.aiPipeline.running && computeReady,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (tlState.aiPipeline.running) "后台任务运行中…" else "立即手动整理简报") }
                }
            }
        }
    }

    when (activeRoute) {
        BriefingRoute.HEALTH -> HealthAndCoachingSubpage(
            metrics = metrics,
            history = history,
            coachMetrics = coachMetrics,
            loading = initialLoading && history == null,
            onJump = { uuid, offset -> vm.jump(uuid, offset) },
            onBack = onBack
        )

        BriefingRoute.DIGEST -> DigestDetailSubpage(
            digestDay = digestDay,
            lines = lines,
            actionItems = actionItems,
            message = message,
            onToggleAction = ::toggleAction,
            onJump = { uuid, offset -> vm.jump(uuid, offset) },
            onExportMd = {
                gate?.suppressNextStopLockForSaf()
                runCatching { exportMd.launch("digest-$digestDay.md") }
                    .onFailure { gate?.clearSuppressedStopLock() }
            },
            onExportIcs = {
                gate?.suppressNextStopLockForSaf()
                runCatching { exportIcs.launch("todos-$digestDay.ics") }
                    .onFailure { gate?.clearSuppressedStopLock() }
            },
            onBack = onBack
        )

        BriefingRoute.STATS_30D -> ThirtyDayStatsSubpage(
            stats = stats30d,
            loading = initialLoading && stats30d == null,
            onBack = onBack
        )

        BriefingRoute.CLASSROOM -> androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            ClassroomScreen(
                onBack = onBack,
                onNotesChanged = { reload(userInitiated = false) }
            )
        }

        BriefingRoute.HOME -> PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { reload(userInitiated = true) },
        modifier = Modifier.fillMaxSize()
    ) {
        val enabledModules = appearance.enabledBriefingModules
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = VaultDimens.ScreenHorizontal,
                end = VaultDimens.ScreenHorizontal,
                top = 14.dp,
                bottom = VaultDimens.BottomNavClearance
            ),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            item(key = "briefing_header") {
                Text(
                    text = stringResource(R.string.briefing),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                )
            }

            if (message != null) {
                item(key = "briefing_message") {
                    val (msg, tone) = message!!
                    InlineStatusBanner(
                        message = msg,
                        icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                        tone = tone,
                        onDismiss = { message = null }
                    )
                }
            }

            if (enabledModules.isEmpty()) {
                item(key = "briefing_modules_empty") {
                    EmptyStateCard(
                        icon = Icons.AutoMirrored.Outlined.Article,
                        title = "已隐藏全部洞察模块",
                        subtitle = "可在「设置 → 主题与外观」中重新开启或调整显示顺序。",
                        action = {
                            FilledTonalButton(onClick = onOpenAppearanceSettings) {
                                Text("前往外观设置")
                            }
                        }
                    )
                }
            } else {
                enabledModules.forEach { module ->
                    item(key = "briefing_module_${module.id}") {
                        when (module) {
                            BriefingModule.DAILY_DIGEST -> {
                                val digestBusy = tlState.aiPipeline.running &&
                                    (tlState.aiPipeline.activeStage == com.melonhu.echovault.core.ai.AiTaskStage.DIGEST ||
                                        tlState.aiPipeline.manualBackground)
                                TonalSectionCard(
                                    title = "每日简报",
                                    subtitle = digestDay,
                                    icon = Icons.AutoMirrored.Outlined.Article,
                                    action = {
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (qwenInstalled) {
                                                TextButton(
                                                    onClick = { vm.startManualAi(com.melonhu.echovault.core.ai.AiTaskStage.DIGEST) },
                                                    enabled = !digestBusy && computeReady,
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                ) { Text(if (digestBusy) "整理中…" else "立即整理") }
                                            }
                                            if (digest.isNotEmpty()) {
                                                TextButton(
                                                    onClick = { onOpenSubroute(BriefingRoute.DIGEST) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                ) { Text("展开全文") }
                                            } else {
                                                TextButton(
                                                    onClick = { showConditionsSheet = true },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                ) { Text("查看条件") }
                                            }
                                        }
                                    }
                                ) {
                                    AnimatedContent(
                                        targetState = initialLoading && digest.isEmpty() && actionItems.isEmpty(),
                                        transitionSpec = {
                                            fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(140))
                                        },
                                        label = "digestLoading"
                                    ) { loadingDigest ->
                                        if (loadingDigest) {
                                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                VaultAcousticLoader("正在读取每日简报…")
                                                VaultSkeletonLines(lines = 2)
                                            }
                                        } else if (digest.isEmpty()) {
                                            Text(
                                                text = "暂无新摘要，充电休息时自动整理。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else {
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                for (line in lines.take(3)) {
                                                    Text(
                                                        text = line.removePrefix("# "),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (actionItems.isNotEmpty()) {
                                        VaultDivider()
                                        actionItems.take(5).forEach { item ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Checkbox(
                                                    checked = item.completed,
                                                    onCheckedChange = { checked -> toggleAction(item, checked) }
                                                )
                                                Text(
                                                    text = item.description,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None,
                                                    color = if (item.completed) MaterialTheme.colorScheme.onSurfaceVariant
                                                    else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                TextButton(
                                                    onClick = { vm.jump(item.segmentUuid, item.startOffsetMs) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                ) { Text("回听") }
                                            }
                                        }
                                        if (actionItems.size > 5) {
                                            TextButton(
                                                onClick = { onOpenSubroute(BriefingRoute.DIGEST) },
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                            ) { Text("查看全部 ${actionItems.size} 条待办 ›") }
                                        }
                                    }
                                }
                            }

                            BriefingModule.STATS_30D -> Stats30dOverviewCard(
                                stats = stats30d,
                                loading = initialLoading && stats30d == null,
                                onClick = { onOpenSubroute(BriefingRoute.STATS_30D) }
                            )

                            BriefingModule.CLASSROOM -> TonalSectionCard(
                                title = "课堂实时笔记",
                                subtitle = when {
                                    initialLoading -> "正在读取笔记列表…"
                                    classroomCount > 0 -> "$classroomCount 份历史笔记"
                                    else -> "实时字幕与提纲"
                                },
                                icon = Icons.Outlined.School,
                                onClick = { onOpenSubroute(BriefingRoute.CLASSROOM) },
                                action = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = "进入课堂实时笔记",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            ) { }

                            BriefingModule.HEALTH -> {
                                val latestMetric = metrics.firstOrNull()
                                val latestCoach = coachMetrics.firstOrNull()
                                val exposureMin = (latestMetric?.exposureMs ?: 0L) / 60000L
                                val fraction = dosimeterFraction(latestMetric?.exposureMs ?: 0L)
                                val pct = (fraction * 100).toInt()

                                TonalSectionCard(
                                    title = "声学与沟通健康",
                                    subtitle = "高噪声暴露与夜间声音趋势",
                                    icon = Icons.Outlined.MonitorHeart,
                                    onClick = { onOpenSubroute(BriefingRoute.HEALTH) },
                                    action = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            HelpInfoButton(
                                                title = "指标说明",
                                                body = "基于 94 dB 参考偏移估算 >85 dB 暴露时长；夜间事件由本地 CED 模型统计，仅供参考，不作医疗诊断。"
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                                contentDescription = "查看声学与沟通健康详情",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                ) {
                                    AnimatedContent(
                                        targetState = initialLoading && history == null,
                                        transitionSpec = {
                                            fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(140))
                                        },
                                        label = "healthOverviewLoading"
                                    ) { loadingHealth ->
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            when {
                                                loadingHealth -> {
                                                    VaultCompactPolygonLoader("正在加载声学与沟通趋势…")
                                                }
                                                latestMetric == null && latestCoach == null -> {
                                                    Text(
                                                        text = "暂无趋势数据。",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                else -> {
                                                    if (latestMetric != null) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text("近期高噪声暴露", style = MaterialTheme.typography.labelLarge)
                                                            Text(
                                                                "$exposureMin 分钟 ($pct%)",
                                                                style = MaterialTheme.typography.labelMedium.tabular(),
                                                                color = if (fraction >= 0.8f) MaterialTheme.colorScheme.error
                                                                else MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                        LinearProgressIndicator(
                                                            progress = { fraction },
                                                            modifier = Modifier.fillMaxWidth(),
                                                            color = if (fraction >= 0.8f) MaterialTheme.colorScheme.error
                                                            else MaterialTheme.colorScheme.primary,
                                                            strokeCap = StrokeCap.Round
                                                        )
                                                        Text(
                                                            text = "${latestMetric.day} · 鼾声 ${latestMetric.snore} · 咳嗽 ${latestMetric.cough} · 呼吸间隔 ${latestMetric.gaps}",
                                                            style = MaterialTheme.typography.bodySmall.tabular(),
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    if (latestCoach != null) {
                                                        VaultDivider()
                                                        Text(
                                                            text = "沟通复盘：${latestCoach.speechRateCpm} 字/分 · ${latestCoach.coachingNote}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 2,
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
                }
            }
        }
    }
    }
}

internal enum class BriefingRoute { HOME, DIGEST, STATS_30D, CLASSROOM, HEALTH }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DigestDetailSubpage(
    digestDay: String,
    lines: List<String>,
    actionItems: List<ActionItem>,
    message: Pair<String, BadgeTone>?,
    onToggleAction: (ActionItem, Boolean) -> Unit,
    onJump: (String, Long) -> Unit,
    onExportMd: () -> Unit,
    onExportIcs: () -> Unit,
    onBack: () -> Unit
) {
    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopAppBar(
            title = { Text("每日简报") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回洞察")
                }
            },
            actions = {
                StatusBadge(digestDay, tone = BadgeTone.Secondary)
                Spacer(Modifier.size(12.dp))
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(top = 8.dp, bottom = VaultDimens.BottomNavClearance),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            for (line in lines) {
                Text(
                    text = line.removePrefix("# "),
                    style = if (line.startsWith("#")) MaterialTheme.typography.titleSmall
                    else MaterialTheme.typography.bodyMedium
                )
            }
            if (actionItems.isNotEmpty()) {
                VaultDivider()
                Text("全部待办 (${actionItems.size})", style = MaterialTheme.typography.titleSmall.tabular())
                actionItems.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Checkbox(checked = item.completed, onCheckedChange = { onToggleAction(item, it) })
                        Text(
                            text = item.description,
                            style = MaterialTheme.typography.bodyMedium,
                            textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None,
                            color = if (item.completed) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { onJump(item.segmentUuid, item.startOffsetMs) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("回听") }
                    }
                }
            }
            VaultDivider()
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(onClick = onExportMd) {
                    Icon(Icons.Outlined.Share, null, Modifier.size(16.dp))
                    Text(" 导出 Markdown")
                }
                if (actionItems.isNotEmpty()) {
                    OutlinedButton(onClick = onExportIcs) { Text("导出日历 (.ics)") }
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
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HealthAndCoachingSubpage(
    metrics: List<DailyHealthMetric>,
    history: AcousticHistory?,
    coachMetrics: List<CoachMetric>,
    loading: Boolean,
    onJump: (String, Long) -> Unit,
    onBack: () -> Unit
) {
    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopAppBar(
            title = { Text("声学与沟通健康") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回洞察")
                }
            },
            actions = {
                HelpInfoButton(
                    title = "指标说明",
                    body = "基于 94 dB 参考偏移估算 >85 dB 暴露时长；夜间事件由本地 CED 模型统计，仅供参考，不作医疗诊断。"
                )
            }
        )
        AnimatedContent(
            targetState = loading,
            transitionSpec = {
                fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(150))
            },
            modifier = Modifier.weight(1f),
            label = "healthSubpageLoading"
        ) { isLoading ->
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = VaultDimens.ScreenHorizontal),
                    contentAlignment = Alignment.Center
                ) {
                    VaultExpressivePolygonLoader("正在加载声学与沟通健康…")
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = VaultDimens.ScreenHorizontal),
                    contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance),
                    verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
                ) {
                    item { history?.let { HealthAnalyticsCharts(metrics, it) } }

                    if (coachMetrics.isNotEmpty()) {
                        item {
                            TonalSectionCard(
                                title = "沟通教练",
                                subtitle = "语速、口头禅与插话统计"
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
                                                onClick = { onJump(coach.segmentUuid, 0L) },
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

                    item {
                        TonalSectionCard(
                            title = "每日明细与噪声剂量",
                            subtitle = "近 14 天声音事件与暴露占比"
                        ) {
                            if (metrics.isEmpty()) {
                                Text(
                                    "暂无记录，需安装声音健康模型。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    item { Spacer(Modifier.height(4.dp)) }
                }
            }
        }
    }
    }
}
