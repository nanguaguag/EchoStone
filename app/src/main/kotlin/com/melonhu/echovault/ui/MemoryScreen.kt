package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.theme.tabular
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Timeline(state: TimelineState, vm: TimelineViewModel, review: () -> Unit) {
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val f = state.filters
    LaunchedEffect(Unit) { vm.refresh() }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_name), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.timeline_title), style = MaterialTheme.typography.headlineMedium)
            }
            SceneSettings()
            if (gate != null) {
                IconButton({ gate.authenticate(true) }) {
                    Icon(
                        if (gate.enabled) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                        if (gate.enabled) "关闭应用锁" else "开启应用锁"
                    )
                }
            }
            IconButton({ vm.refresh() }) { Icon(Icons.Outlined.Refresh, "刷新") }
            FilledTonalButton(review) { Text("SOS") }
        }
        if (gate != null && gate.message.isNotEmpty()) Text(gate.message, color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            value = f.term,
            onValueChange = { vm.filters(f.copy(term = it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_placeholder)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            shape = MaterialTheme.shapes.large,
            trailingIcon = {
                if (f.term.isNotBlank()) {
                    IconButton({ vm.filters(f.copy(term = "")) }) { Icon(Icons.Outlined.Close, "清空") }
                }
            }
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExobrainRagSheet(f, vm)
            SoundMapScreen(state.cells, vm, f)
            if (f.cell != null) InputChip(true, { vm.filters(f.atPlace(null)) }, { Text("清除地点") })
            FilterChip(f == SearchFilters(), { vm.filters(SearchFilters()) }, { Text("全部") })
            FilterChip(f.hybrid, { vm.filters(f.copy(hybrid = !f.hybrid)) }, { Text("语义关联") })
            FilterChip(
                selected = f.inspirationOnly,
                onClick = { vm.filters(f.copy(inspirationOnly = !f.inspirationOnly)) },
                label = { Text("灵感") },
                leadingIcon = { Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp)) }
            )
            for (tag in listOf("amb", "call", "voip", "bt", "sos")) {
                FilterChip(
                    selected = f.source == tag,
                    onClick = { vm.filters(f.copy(source = tag.takeUnless { it == f.source })) },
                    label = { Text(sourceDisplayLabel(tag)) }
                )
            }
            for ((tag, label) in listOf("ANGRY" to "冲突", "HAPPY" to "开心", "SAD" to "悲伤", "NEUTRAL" to "平静")) {
                FilterChip(
                    selected = f.emotion == tag,
                    onClick = { vm.filters(f.copy(emotion = tag.takeUnless { it == f.emotion })) },
                    label = { Text(label) },
                    leadingIcon = if (tag == "ANGRY") {
                        { Icon(Icons.Outlined.Whatshot, null, Modifier.size(16.dp)) }
                    } else null
                )
            }
            for (name in state.speakers) {
                FilterChip(
                    selected = f.speaker == name,
                    onClick = { vm.filters(f.copy(speaker = name.takeUnless { it == f.speaker })) },
                    label = { Text(name) }
                )
            }
            for (anchor in state.anchors) {
                FilterChip(
                    selected = f.anchor == anchor,
                    onClick = { vm.filters(f.copy(anchor = anchor.takeUnless { it == f.anchor })) },
                    label = { Text(anchor) }
                )
            }
        }
        if (state.status.startsWith("暂时")) {
            Text(state.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(state.refreshing, vm::refresh) {
            if (state.hits.isEmpty()) {
                Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.GraphicEq, null, Modifier.size(58.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text(if (f == SearchFilters()) "还没有录音" else "没有匹配的片段", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (f == SearchFilters()) "可在控制台查看采集状态和权限" else "试试更短的词，或清除筛选条件",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(
                    state.hits,
                    key = { index, (row, _, offset) -> "${row.segmentUuid}:$offset:$index" }
                ) { _, (row, text, offset) ->
                    val hasConflict = row.segmentUuid in state.conflicts
                    val isInspiration = row.flags and SegmentRecord.FLAG_INSPIRATION != 0
                    Card(onClick = { vm.open(row, offset) }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        date.format(Instant.ofEpochMilli(row.startEpochMs)) + "  ·  " + sourceDisplayLabel(row.sourceType),
                                        style = MaterialTheme.typography.labelLarge.tabular(),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (hasConflict) {
                                        StatusBadge("冲突", icon = Icons.Outlined.Whatshot, tone = BadgeTone.Error)
                                    }
                                    if (isInspiration) {
                                        StatusBadge("灵感", icon = Icons.Outlined.Lightbulb, tone = BadgeTone.Highlight)
                                    }
                                }
                                Text(
                                    text.ifBlank { if (row.asrStatus == 0) "等待离线转写" else "暂无文字" },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(time(offset) + " / " + time(row.durationMs), style = MaterialTheme.typography.bodySmall)
                            }
                            if (row.coldArchiveKey != null) Icon(Icons.Outlined.CloudDone, "有冷备索引")
                            if (row.flags and SegmentRecord.FLAG_PINNED != 0) Icon(Icons.Outlined.Star, "已收藏")
                            Icon(Icons.Outlined.PlayCircle, "播放", Modifier.size(36.dp))
                        }
                    }
                }
            }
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

@Composable
private fun Conversation(state: TimelineState, row: SegmentRecord, vm: TimelineViewModel, shred: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val position = dragging?.toLong() ?: state.positionMs
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.systemBarsPadding().padding(16.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(vm::back) { Text("返回") }
                Text(sourceDisplayLabel(row.sourceType), Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.titleLarge)
                TextButton(vm::pin) { Text(if (row.flags and SegmentRecord.FLAG_PINNED != 0) "取消收藏" else "收藏") }
                TextButton(shred) { Text("删除近 15 分钟") }
            }
            Text(date.format(Instant.ofEpochMilli(row.startEpochMs)), style = MaterialTheme.typography.labelLarge)
            if (row.flags and SegmentRecord.FLAG_PINNED != 0) {
                var show by remember(row.id) { mutableStateOf(false) }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ show = true }) { Text("登记授权声纹") }
                    EvidenceActions(row.id)
                }
                if (show) {
                    var name by remember { mutableStateOf("") }
                    var self by remember { mutableStateOf(false) }
                    AlertDialog(
                        onDismissRequest = { show = false },
                        title = { Text("确认已获得本人授权") },
                        text = {
                            Column {
                                Text("请确保开头 4 秒只有该人说话。夜间使用 CAM++ 处理，同名声纹将合并。")
                                OutlinedTextField(name, { name = it.take(32) }, label = { Text("称呼") })
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(self, { self = it })
                                    Text("这是我的声音")
                                }
                            }
                        },
                        confirmButton = {
                            TextButton({ vm.enroll(name, self); show = false }, enabled = name.isNotBlank()) {
                                Text("已获授权，登记")
                            }
                        },
                        dismissButton = { TextButton({ show = false }) { Text("取消") } }
                    )
                }
            }
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 18.dp)
            ) {
                if (state.turns.isEmpty()) item { Text("暂无转写，可以直接收听。") }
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
                            }
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${time(turn.startMs)} · $speakerLabel", style = MaterialTheme.typography.labelMedium)
                                    val mood = emotionDisplayLabel(turn.emotion)
                                    if (mood.isNotEmpty()) {
                                        StatusBadge(
                                            label = mood,
                                            icon = if (turn.emotion == "ANGRY") Icons.Outlined.Whatshot else null,
                                            tone = if (turn.emotion == "ANGRY") BadgeTone.Error else BadgeTone.Neutral
                                        )
                                    }
                                    if (!turn.events.isNullOrBlank()) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.tertiaryContainer
                                        ) {
                                            Text(
                                                turn.events,
                                                Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                                Text(turn.text)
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
            if (state.selectedNeedsColdUnlock && !state.playing) RecoveryButton(vm)
            if (state.status.isNotBlank()) Text(state.status, style = MaterialTheme.typography.bodySmall)
            val maxDuration = row.durationMs.coerceAtLeast(1L)
            WaveformBar(state.bins, position.toFloat() / maxDuration, row.durationMs > 0L,
                { dragging = it?.times(maxDuration) },
                { vm.seekTo((it * maxDuration).toLong()); dragging = null })
            Slider(
                value = position.coerceIn(0L, maxDuration).toFloat(),
                onValueChange = { dragging = it },
                valueRange = 0f..maxDuration.toFloat(),
                enabled = row.durationMs > 0L,
                onValueChangeFinished = { vm.seekTo(position); dragging = null }
            )
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(time(position))
                Button({ if (state.playing) vm.pause() else vm.seekTo(position) }) {
                    Text(if (state.playing) "暂停" else "播放")
                }
                Text(time(row.durationMs))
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
