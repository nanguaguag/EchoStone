package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.SceneAutomationEngine
import com.melonhu.echovault.audio.SceneRules
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput

private val date = DateTimeFormatter.ofPattern("MM 月 dd 日  HH:mm").withZone(ZoneId.systemDefault())
private fun time(ms: Long) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)
internal fun sourceDisplayLabel(tag: String) = when (tag) {
    "bt" -> "蓝牙"
    "amb" -> "环境音"
    "call" -> "蜂窝通话"
    "voip" -> "网络通话"
    "sos" -> "求助"
    else -> tag
}

internal fun emotionDisplayLabel(tag: String?) = when (tag?.uppercase()) {
    "HAPPY" -> "开心"
    "SAD" -> "悲伤"
    "ANGRY" -> "冲突/生气"
    "NEUTRAL" -> "平静"
    else -> tag.orEmpty()
}

@Composable
internal fun MemoryScreen(
    vm: TimelineViewModel, review: () -> Unit, diagnostics: @Composable (() -> Unit, (Int) -> Unit) -> Unit
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val row = state.selected
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            icon = {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("删除最近 15 分钟？") },
            text = { Text("与这段时间重叠的整条录音、收藏和转写会被永久删除，全部内存回溯也会清空。该操作无法撤销。") },
            confirmButton = {
                Button(
                    onClick = { confirm = false; vm.shred() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("永久删除") }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("取消") } }
        )
    }
    if (row != null) {
        BackHandler { vm.back() }
        Conversation(state, row, vm) { confirm = true }
        return
    }
    val navItems = listOf(
        stringResource(R.string.timeline) to Icons.Outlined.GraphicEq,
        stringResource(R.string.briefing) to Icons.AutoMirrored.Outlined.Article,
        stringResource(R.string.vault) to Icons.Outlined.Lock,
        stringResource(R.string.models) to Icons.Outlined.Memory,
        stringResource(R.string.console) to Icons.Outlined.Tune
    )
    val navDividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!wide) {
                    NavigationBar(
                        modifier = Modifier.drawBehind {
                            drawLine(
                                color = navDividerColor,
                                start = Offset(0f, 0f),
                                end = Offset(size.width, 0f),
                                strokeWidth = 1.dp.toPx()
                            )
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 0.dp
                    ) {
                        navItems.forEachIndexed { i, item ->
                            NavigationBarItem(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = { Icon(item.second, contentDescription = null) },
                                label = { Text(item.first, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (wide) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Spacer(Modifier.height(12.dp))
                        navItems.forEachIndexed { i, item ->
                            NavigationRailItem(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = { Icon(item.second, contentDescription = null) },
                                label = { Text(item.first, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    VerticalDivider(thickness = 1.dp, color = navDividerColor)
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Crossfade(
                        targetState = tab,
                        animationSpec = tween(160),
                        label = "页面切换"
                    ) { page ->
                        when (page) {
                            0 -> Timeline(state, vm, review)
                            1 -> Briefing(vm)
                            2 -> VaultSettings()
                            3 -> Models(state, vm)
                            else -> diagnostics({ confirm = true }, { tab = it })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Timeline(state: TimelineState, vm: TimelineViewModel, review: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val f = state.filters
    var showFilterSheet by remember { mutableStateOf(false) }
    var sceneTick by remember { mutableIntStateOf(0) }
    var sceneRules by remember { mutableStateOf<SceneRules?>(null) }

    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(sceneTick) {
        sceneRules = withContext(Dispatchers.IO) {
            runCatching { SceneAutomationEngine(context).load() }.getOrNull()
        }
    }

    val extraFilterCount = listOfNotNull(f.source, f.emotion, f.speaker, f.anchor, f.cell).size +
        (if (f.inspirationOnly) 1 else 0) + (if (!f.hybrid) 1 else 0)
    val sceneSummary = remember(sceneRules) { sceneRulesSummary(sceneRules) }

    if (showFilterSheet) {
        TimelineFilterSheet(
            filters = f,
            speakers = state.speakers,
            anchors = state.anchors,
            onUpdate = vm::filters,
            onDismiss = { showFilterSheet = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = VaultDimens.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = stringResource(R.string.timeline_title),
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            SceneSettings(onSaved = { sceneTick++ })
            if (gate != null) {
                IconButton({ gate.authenticate(true) }) {
                    Icon(
                        if (gate.enabled) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                        if (gate.enabled) "关闭应用锁" else "开启应用锁"
                    )
                }
            }
            IconButton({ vm.refresh() }) { Icon(Icons.Outlined.Refresh, "刷新") }
            FilledTonalButton(
                onClick = review,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) { Text("SOS") }
        }

        if (sceneSummary.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusBadge(
                    label = "场景：$sceneSummary",
                    icon = Icons.Outlined.Settings,
                    tone = BadgeTone.Secondary
                )
            }
        }

        if (gate != null && gate.message.isNotEmpty()) {
            InlineStatusBanner(gate.message, icon = Icons.Outlined.Info, tone = BadgeTone.Error)
        }

        OutlinedTextField(
            value = f.term,
            onValueChange = { vm.filters(f.copy(term = it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_placeholder)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            shape = MaterialTheme.shapes.large,
            trailingIcon = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(end = 6.dp)
                ) {
                    Surface(
                        onClick = { vm.filters(f.copy(hybrid = !f.hybrid)) },
                        shape = MaterialTheme.shapes.small,
                        color = if (f.hybrid) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (f.hybrid) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (f.hybrid) "语义" else "字面",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    if (f.term.isNotBlank()) {
                        IconButton({ vm.filters(f.copy(term = "")) }) { Icon(Icons.Outlined.Close, "清空") }
                    }
                }
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExobrainRagSheet(f, vm)
                SoundMapScreen(state.cells, vm, f)
                if (f.cell != null) {
                    InputChip(
                        selected = true,
                        onClick = { vm.filters(f.atPlace(null)) },
                        label = { Text("清除地点") },
                        trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)) }
                    )
                }
                FilterChip(
                    selected = f == SearchFilters(),
                    onClick = { vm.filters(SearchFilters()) },
                    label = { Text("全部") }
                )
                FilterChip(
                    selected = f.inspirationOnly,
                    onClick = { vm.filters(f.copy(inspirationOnly = !f.inspirationOnly)) },
                    label = { Text("灵感") },
                    leadingIcon = { Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = f.emotion == "ANGRY",
                    onClick = { vm.filters(f.copy(emotion = "ANGRY".takeUnless { it == f.emotion })) },
                    label = { Text("冲突") },
                    leadingIcon = { Icon(Icons.Outlined.Whatshot, null, Modifier.size(16.dp)) }
                )
            }
            FilterChip(
                selected = extraFilterCount > 0,
                onClick = { showFilterSheet = true },
                label = {
                    Text(
                        if (extraFilterCount > 0) "筛选($extraFilterCount)" else "筛选",
                        style = MaterialTheme.typography.labelLarge.tabular()
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(16.dp)) }
            )
        }

        if (state.status.startsWith("暂时")) {
            InlineStatusBanner(state.status, icon = Icons.Outlined.Info, tone = BadgeTone.Error)
        }

        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.weight(1f)
        ) {
            if (state.hits.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyStateCard(
                        icon = Icons.Outlined.GraphicEq,
                        title = if (f == SearchFilters()) "还没有录音记忆" else "没有匹配的片段",
                        subtitle = if (f == SearchFilters()) "可在控制台开启录音守护并核查权限就绪状态"
                        else "试试更短的关键词，或清除当前筛选条件",
                        action = if (f != SearchFilters()) {
                            { FilledTonalButton({ vm.filters(SearchFilters()) }) { Text("清除筛选") } }
                        } else null
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 2.dp, bottom = VaultDimens.BottomNavClearance)
                ) {
                    itemsIndexed(
                        state.hits,
                        key = { index, (row, _, offset) -> "${row.segmentUuid}:$offset:$index" }
                    ) { _, (row, text, offset) ->
                        SegmentTimelineCard(
                            row = row,
                            excerpt = text,
                            offsetMs = offset,
                            hasConflict = row.segmentUuid in state.conflicts,
                            onClick = { vm.open(row, offset) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentTimelineCard(
    row: SegmentRecord,
    excerpt: String,
    offsetMs: Long,
    hasConflict: Boolean,
    onClick: () -> Unit
) {
    val isPinned = row.flags and SegmentRecord.FLAG_PINNED != 0
    val isInspiration = row.flags and SegmentRecord.FLAG_INSPIRATION != 0
    val isSleep = row.flags and SegmentRecord.FLAG_SLEEP != 0
    val isFlashback = row.flags and SegmentRecord.FLAG_RAM_FLASHBACK != 0
    val isRedacted = row.flags and SegmentRecord.FLAG_REDACTED != 0

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(VaultDimens.CardPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = date.format(Instant.ofEpochMilli(row.startEpochMs)),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (offsetMs > 0L) "${time(offsetMs)} / ${time(row.durationMs)}" else time(row.durationMs),
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = excerpt.ifBlank {
                        when (row.asrStatus) {
                            0 -> "等待离线转写"
                            2 -> "已跳过转写（可直接回听）"
                            else -> "暂无文字摘要"
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (excerpt.isNotBlank()) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusBadge(sourceDisplayLabel(row.sourceType), tone = BadgeTone.Secondary)
                    if (isPinned) StatusBadge("收藏", icon = Icons.Outlined.Star, tone = BadgeTone.Primary)
                    if (isInspiration) StatusBadge("灵感", icon = Icons.Outlined.Lightbulb, tone = BadgeTone.Highlight)
                    if (hasConflict) StatusBadge("冲突", icon = Icons.Outlined.Whatshot, tone = BadgeTone.Error)
                    if (isSleep) StatusBadge("睡眠", tone = BadgeTone.Tertiary)
                    if (isFlashback) StatusBadge("内存转存", tone = BadgeTone.Secondary)
                    if (isRedacted) StatusBadge("已声纹抹除", tone = BadgeTone.Success)
                    if (row.coldArchiveKey != null) {
                        StatusBadge("已冷归档", icon = Icons.Outlined.CloudDone, tone = BadgeTone.Neutral)
                    }
                    if (!row.btDeviceName.isNullOrBlank()) {
                        StatusBadge(row.btDeviceName, tone = BadgeTone.Neutral)
                    }
                    if (!row.peerDisplayRedacted.isNullOrBlank()) {
                        StatusBadge(row.peerDisplayRedacted, tone = BadgeTone.Neutral)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayCircle,
                    contentDescription = "播放",
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimelineFilterSheet(
    filters: SearchFilters,
    speakers: List<String>,
    anchors: List<String>,
    onUpdate: (SearchFilters) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高级筛选", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = { onUpdate(SearchFilters(term = filters.term)); onDismiss() }) {
                    Text("重置条件")
                }
            }

            Text("检索引擎与特殊标记", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = filters.hybrid,
                    onClick = { onUpdate(filters.copy(hybrid = !filters.hybrid)) },
                    label = { Text("语义关联（BGE + FTS5）") }
                )
                FilterChip(
                    selected = filters.inspirationOnly,
                    onClick = { onUpdate(filters.copy(inspirationOnly = !filters.inspirationOnly)) },
                    label = { Text("仅看灵感胶囊") },
                    leadingIcon = { Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp)) }
                )
            }

            Text("采集来源", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tag in listOf("amb", "call", "voip", "bt", "sos")) {
                    FilterChip(
                        selected = filters.source == tag,
                        onClick = { onUpdate(filters.copy(source = tag.takeUnless { it == filters.source })) },
                        label = { Text(sourceDisplayLabel(tag)) }
                    )
                }
            }

            Text("情绪雷达", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((tag, label) in listOf("ANGRY" to "冲突/生气", "HAPPY" to "开心", "SAD" to "悲伤", "NEUTRAL" to "平静")) {
                    FilterChip(
                        selected = filters.emotion == tag,
                        onClick = { onUpdate(filters.copy(emotion = tag.takeUnless { it == filters.emotion })) },
                        label = { Text(label) },
                        leadingIcon = if (tag == "ANGRY") {
                            { Icon(Icons.Outlined.Whatshot, null, Modifier.size(16.dp)) }
                        } else null
                    )
                }
            }

            if (speakers.isNotEmpty()) {
                Text("已识别说话人", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (name in speakers) {
                        FilterChip(
                            selected = filters.speaker == name,
                            onClick = { onUpdate(filters.copy(speaker = name.takeUnless { it == filters.speaker })) },
                            label = { Text(name) }
                        )
                    }
                }
            }

            if (anchors.isNotEmpty()) {
                Text("应用 / 蓝牙上下文锚点", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (anchor in anchors) {
                        FilterChip(
                            selected = filters.anchor == anchor,
                            onClick = { onUpdate(filters.copy(anchor = anchor.takeUnless { it == filters.anchor })) },
                            label = { Text(anchor) }
                        )
                    }
                }
            }

            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("应用并查看结果") }
        }
    }
}

internal fun waveformBars(bins: FloatArray?) = bins ?: FloatArray(64) { .12f }

@Composable
private fun WaveformBar(
    bins: FloatArray?, progress: Float, enabled: Boolean, preview: (Float?) -> Unit, seek: (Float) -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val bars = remember(bins) { waveformBars(bins) }
    val onSeek by rememberUpdatedState(seek)
    val onPreview by rememberUpdatedState(preview)
    val gestureModifier = if (enabled) {
        Modifier.pointerInput(Unit) {
            detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) }
        }.pointerInput(Unit) {
            var fraction = 0f
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    fraction = (offset.x / size.width).coerceIn(0f, 1f)
                    onPreview(fraction)
                },
                onDragEnd = { onSeek(fraction) },
                onDragCancel = { onPreview(null) }
            ) { change, _ ->
                fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                onPreview(fraction)
            }
        }
    } else Modifier
    Canvas(Modifier.fillMaxWidth().height(44.dp).then(gestureModifier)) {
        val step = size.width / bars.size
        val barWidth = (step * 0.58f).coerceAtLeast(2f)
        val clamped = progress.coerceIn(0f, 1f)
        for (i in bars.indices) {
            val h = size.height * bars[i]
            val top = (size.height - h) / 2f
            val x = i * step + (step - barWidth) / 2f
            val color = if (i.toFloat() / bars.size <= clamped) activeColor else inactiveColor
            drawRoundRect(
                color = color,
                topLeft = Offset(x, top),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Conversation(state: TimelineState, row: SegmentRecord, vm: TimelineViewModel, shred: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val position = dragging?.toLong() ?: state.positionMs
    val isPinned = row.flags and SegmentRecord.FLAG_PINNED != 0
    val isInspiration = row.flags and SegmentRecord.FLAG_INSPIRATION != 0
    val isSleep = row.flags and SegmentRecord.FLAG_SLEEP != 0
    val isFlashback = row.flags and SegmentRecord.FLAG_RAM_FLASHBACK != 0
    val isRedacted = row.flags and SegmentRecord.FLAG_REDACTED != 0
    var showEnroll by remember(row.id) { mutableStateOf(false) }

    if (showEnroll) {
        var name by remember { mutableStateOf("") }
        var self by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showEnroll = false },
            title = { Text("确认已获得本人授权") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "请确保片段开头 4 秒仅有该人清晰发言。夜间由 CAM++ 提取声纹向量，同名声纹将自动合并。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(32) },
                        label = { Text("称呼") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(self, { self = it })
                        Text("这是我的声音（聊天记录显示在右侧）", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                Button({ vm.enroll(name, self); showEnroll = false }, enabled = name.isNotBlank()) {
                    Text("已获授权，登记")
                }
            },
            dismissButton = { TextButton({ showEnroll = false }) { Text("取消") } }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = vm::back) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(sourceDisplayLabel(row.sourceType), style = MaterialTheme.typography.titleLarge)
                        Text(
                            date.format(Instant.ofEpochMilli(row.startEpochMs)),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = vm::pin) {
                        Icon(
                            imageVector = Icons.Outlined.Star,
                            contentDescription = if (isPinned) "取消收藏" else "收藏",
                            tint = if (isPinned) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = shred) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "删除近 15 分钟",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.selectedNeedsColdUnlock && !state.playing) {
                        RecoveryButton(vm)
                    }
                    if (state.status.isNotBlank()) {
                        InlineStatusBanner(
                            message = state.status,
                            icon = Icons.Outlined.Info,
                            tone = if (state.status.contains("无法") || state.status.contains("请先")) BadgeTone.Warning
                            else BadgeTone.Primary
                        )
                    }
                    val maxDuration = row.durationMs.coerceAtLeast(1L)
                    WaveformBar(
                        bins = state.bins,
                        progress = position.toFloat() / maxDuration,
                        enabled = row.durationMs > 0L,
                        preview = { dragging = it?.times(maxDuration) },
                        seek = { vm.seekTo((it * maxDuration).toLong()); dragging = null }
                    )
                    Slider(
                        value = position.coerceIn(0L, maxDuration).toFloat(),
                        onValueChange = { dragging = it },
                        valueRange = 0f..maxDuration.toFloat(),
                        enabled = row.durationMs > 0L,
                        onValueChangeFinished = { vm.seekTo(position); dragging = null }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = time(position),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { if (state.playing) vm.pause() else vm.seekTo(position) },
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)
                        ) {
                            Text(if (state.playing) "暂停播放" else "开始播放")
                        }
                        Text(
                            text = time(row.durationMs),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = VaultDimens.ScreenHorizontal),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TonalSectionCard(
                tone = VaultSurfaceTone.Low,
                contentPadding = 12.dp,
                contentSpacing = 8.dp
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusBadge(
                        label = "${row.sampleRateHz / 1000} kHz · ${if (row.channels == 2) "双声道" else "单声道"}",
                        tone = BadgeTone.Neutral
                    )
                    StatusBadge(
                        label = when (row.asrStatus) {
                            1 -> "已完成转写"
                            2 -> "已跳过转写"
                            else -> "待离线转写"
                        },
                        tone = if (row.asrStatus == 1) BadgeTone.Success else BadgeTone.Neutral
                    )
                    if (isPinned) StatusBadge("已收藏", icon = Icons.Outlined.Star, tone = BadgeTone.Primary)
                    if (isInspiration) StatusBadge("灵感", icon = Icons.Outlined.Lightbulb, tone = BadgeTone.Highlight)
                    if (isSleep) StatusBadge("睡眠时段", tone = BadgeTone.Tertiary)
                    if (isFlashback) StatusBadge("内存转存", tone = BadgeTone.Secondary)
                    if (isRedacted) StatusBadge("已声纹抹除", tone = BadgeTone.Success)
                    if (row.coldArchiveKey != null) {
                        StatusBadge("已冷归档", icon = Icons.Outlined.CloudDone, tone = BadgeTone.Neutral)
                    }
                    if (!row.btDeviceName.isNullOrBlank()) {
                        StatusBadge("蓝牙：${row.btDeviceName}", tone = BadgeTone.Secondary)
                    }
                    if (!row.peerDisplayRedacted.isNullOrBlank()) {
                        StatusBadge("通话：${row.peerDisplayRedacted}", tone = BadgeTone.Secondary)
                    }
                    if (!row.foregroundAppPkg.isNullOrBlank()) {
                        StatusBadge("应用：${row.foregroundAppPkg}", tone = BadgeTone.Neutral)
                    }
                    if (!row.wifiSsid.isNullOrBlank()) {
                        StatusBadge("隐私网络分组", icon = Icons.Outlined.LocationOn, tone = BadgeTone.Neutral)
                    }
                    if (!row.cellId.isNullOrBlank()) {
                        StatusBadge("基站区域分组", icon = Icons.Outlined.LocationOn, tone = BadgeTone.Neutral)
                    }
                }
                if (isPinned) {
                    VaultDivider()
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AssistChip(
                            onClick = { showEnroll = true },
                            label = { Text("登记授权声纹") },
                            leadingIcon = { Icon(Icons.Outlined.GraphicEq, null, Modifier.size(16.dp)) }
                        )
                        EvidenceActions(row.id)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
            ) {
                if (state.turns.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Outlined.GraphicEq,
                            title = "暂无离线转写",
                            subtitle = "您可以直接拖动下方波形或进度条收听原始加密录音。"
                        )
                    }
                }
                items(state.turns, key = { it.index }) { turn ->
                    val active = position in turn.startMs until turn.endMs
                    val right = selfBubble(turn.speaker)
                    val speakerLabel = turn.speaker?.takeIf { it.isNotBlank() } ?: "未识别"
                    val avatarChar = speakerLabel.removePrefix("本人 · ").firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (right) Arrangement.End else Arrangement.Start,
                        verticalAlignment = Alignment.Top
                    ) {
                        if (!right) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(avatarChar, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Surface(
                            onClick = { vm.seekTo(turn.startMs) },
                            modifier = Modifier.fillMaxWidth(.82f),
                            shape = MaterialTheme.shapes.large,
                            color = when {
                                active -> MaterialTheme.colorScheme.primaryContainer
                                right -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = if (active) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        "${time(turn.startMs)} · $speakerLabel",
                                        style = MaterialTheme.typography.labelMedium.tabular(),
                                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val mood = emotionDisplayLabel(turn.emotion)
                                    if (mood.isNotEmpty()) {
                                        StatusBadge(
                                            label = mood,
                                            icon = if (turn.emotion == "ANGRY") Icons.Outlined.Whatshot else null,
                                            tone = if (turn.emotion == "ANGRY") BadgeTone.Error else BadgeTone.Neutral
                                        )
                                    }
                                    if (!turn.events.isNullOrBlank()) {
                                        StatusBadge(turn.events, tone = BadgeTone.Tertiary)
                                    }
                                }
                                Text(turn.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (right) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(avatarChar, style = MaterialTheme.typography.labelMedium)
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
private fun Models(state: TimelineState, vm: TimelineViewModel) {
    val context = LocalContext.current
    val gate = (LocalActivity.current as? MainActivity)?.gate
    var wifi by remember { mutableStateOf(true) }
    val busy = state.downloads.values.any { it.running }
    var customPhrase by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.models() }
    LazyColumn(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(stringResource(R.string.models_title), Modifier.padding(top = 18.dp), style = MaterialTheme.typography.headlineMedium)
            Text("只从官方来源下载，校验通过后安装。KWS 五个组件共用一个 32.7 MB 压缩包。")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("仅在非计费 Wi-Fi 下下载", Modifier.weight(1f))
                Switch(wifi, { wifi = it }, enabled = !busy)
            }
        }
        if (ModelManager.kws.all { state.models[it.name] == true }) item {
            Panel("灵感胶囊唤醒词（离线 KWS）") {
                Text("启用后在实时录音与夜间批处理中自动为命中片段打标「灵感」并收藏。")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    for (word in listOf("", "小爱同学", "你好问问", "小艺小艺", "小米小米")) {
                        TextButton({ vm.keyword(word) }) { Text(word.ifEmpty { "关闭" }) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customPhrase,
                        onValueChange = { customPhrase = it.take(24) },
                        label = { Text("自定义唤醒词") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton({ vm.keyword(customPhrase) }, enabled = customPhrase.isNotBlank()) { Text("保存") }
                }
            }
        }
        items(ModelManager.assets, key = { it.name }) { asset ->
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) vm.models(asset, uri)
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(asset.name, style = MaterialTheme.typography.titleMedium)
                    Text(if (state.models[asset.name] == true) "已验证" else "未安装或不匹配")
                    val transfer = state.downloads[asset.name]
                    if (transfer != null) {
                        val fraction = (transfer.bytes.toFloat() / transfer.total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { fraction })
                        Text("${transfer.label} · ${transfer.bytes} / ${transfer.total} B",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Row {
                        if (transfer?.running == true) {
                            TextButton(vm::pauseDownload) { Text("暂停") }
                        } else {
                            TextButton({ vm.download(asset, wifi) }, enabled = !busy) {
                                Text(if (transfer != null && transfer.bytes < transfer.total) "继续下载" else "下载")
                            }
                        }
                        if (transfer != null && transfer.label != "已验证") {
                            TextButton({ vm.cancelDownload(asset) }, enabled = transfer.running || !busy) { Text("取消") }
                        }
                    }
                    Row {
                        TextButton({
                            val url = if (asset == ModelManager.qwen) {
                                "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/tree/" +
                                    "7dabda4d13d513e3e842b20f0d435c732f172cbe"
                            } else if (asset == ModelManager.bge || asset == ModelManager.vocab) {
                                "https://huggingface.co/Xenova/bge-small-zh-v1.5/tree/" +
                                    "75c43b069aac4d136ba6bc1122f995fedcfd2781"
                            } else if (asset in ModelManager.kws) {
                                "https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models"
                            } else if (asset == ModelManager.ced || asset == ModelManager.labels) {
                                "https://github.com/k2-fsa/sherpa-onnx/releases/tag/audio-tagging-models"
                            } else if (asset == ModelManager.camp) {
                                "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
                                    "speaker-recongition-models/${asset.name}"
                            } else if (asset == ModelManager.silero) {
                                "https://raw.githubusercontent.com/snakers4/silero-vad/master/src/silero_vad/data/silero_vad.onnx"
                            } else {
                                "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/" +
                                    "resolve/main/${asset.name}"
                            }
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        }) { Text("官方源") }
                        TextButton({
                            gate?.suppressNextStopLock()
                            picker.launch(arrayOf("*/*"))
                        }, enabled = !busy) { Text("导入") }
                        TextButton({ vm.models(asset, delete = true) }, enabled = !busy) { Text("删除") }
                    }
                }
            }
        }
        item { Text(state.status) }
    }
}
