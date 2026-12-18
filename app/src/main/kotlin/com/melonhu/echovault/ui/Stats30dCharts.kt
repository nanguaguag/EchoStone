package com.melonhu.echovault.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.SqlcipherSegmentStore.HeatmapDayCell
import com.melonhu.echovault.storage.SqlcipherSegmentStore.ThirtyDayAudioStats
import com.melonhu.echovault.ui.components.HelpInfoButton
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultCompactPolygonLoader
import com.melonhu.echovault.ui.components.VaultExpressivePolygonLoader
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.VaultTheme
import com.melonhu.echovault.ui.theme.tabular
import java.util.Locale

private enum class StatsMetricMode(val label: String) {
    DURATION_MINUTES("时长 (分钟)"),
    SEGMENT_COUNT("片段数")
}

private data class StackedSlot(
    val label: String,
    val fullLabel: String,
    val totalValue: Long,
    val secondaryCount: Int,
    val words: Long,
    val segmentsBySource: Map<String, Long>,
    val sourceCounts: Map<String, Int>,
    val sourceDurationsMs: Map<String, Long>
)

@Composable
private fun sourceColor(sourceType: String): Color = when (sourceType) {
    "amb" -> MaterialTheme.colorScheme.primary
    "call" -> MaterialTheme.colorScheme.tertiary
    "voip" -> MaterialTheme.colorScheme.secondary
    "bt" -> VaultTheme.semanticColors.success
    "sos" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.outline
}

internal fun formatDurationShort(ms: Long): String {
    val totalMinutes = ms / 60_000L
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        ms <= 0L -> "0 分钟"
        totalMinutes == 0L -> "${(ms / 1000L).coerceAtLeast(1L)} 秒"
        hours == 0L -> "${mins} 分钟"
        mins == 0L -> "${hours} 小时"
        else -> "${hours} 时 ${mins} 分"
    }
}

internal fun formatCompactCount(num: Long): String = when {
    num >= 10_000L -> String.format(Locale.getDefault(), "%.1f万", num / 10_000.0).replace(".0万", "万")
    else -> String.format(Locale.getDefault(), "%,d", num)
}

@Composable
private fun animateStatNumber(
    targetValue: Long,
    hasAnimated: Boolean,
    onAnimationEnd: () -> Unit,
    durationMillis: Int = 720
): Long {
    val animatable = remember { Animatable(if (hasAnimated) targetValue.toFloat() else 0f) }
    LaunchedEffect(targetValue, hasAnimated) {
        if (!hasAnimated) {
            if (targetValue > 0L) {
                animatable.animateTo(
                    targetValue = targetValue.toFloat(),
                    animationSpec = tween(durationMillis = durationMillis, easing = FastOutSlowInEasing)
                )
                onAnimationEnd()
            } else {
                animatable.snapTo(0f)
            }
        } else if (animatable.value != targetValue.toFloat()) {
            animatable.snapTo(targetValue.toFloat())
        }
    }
    return animatable.value.toLong()
}

@Composable
internal fun Stats30dOverviewCard(
    stats: ThirtyDayAudioStats?,
    loading: Boolean,
    onClick: () -> Unit
) {
    val totalMins = (stats?.totalDurationMs ?: 0L) / 60_000L
    TonalSectionCard(
        title = "近 30 日数据统计",
        subtitle = when {
            loading -> "正在聚合近 30 日录音与转写…"
            stats == null || stats.totalSegments == 0 -> "近 30 日暂无录音数据"
            else -> "累计 ${formatDurationShort(stats.totalDurationMs)} · ${stats.totalSegments} 段 · 连续 ${stats.currentStreakDays} 天"
        },
        icon = Icons.Outlined.BarChart,
        onClick = onClick,
        action = {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = "查看近 30 日数据统计详情",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    ) {
        AnimatedContent(
            targetState = loading,
            transitionSpec = {
                fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(140))
            },
            label = "statsOverviewLoading"
        ) { isLoading ->
            if (isLoading) {
                VaultCompactPolygonLoader("正在统计近 30 日活跃趋势…")
            } else if (stats != null && stats.totalSegments > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "今日 ${formatDurationShort(stats.todayDurationMs)} (${stats.todaySegments} 段)",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "日均 ${totalMins / 30} 分钟",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    MiniThirtyDaySparkBars(stats = stats)
                }
            } else {
                Text(
                    text = "开启录音守护后，将展示 30 日趋势与 24 小时分布图表。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MiniThirtyDaySparkBars(stats: ThirtyDayAudioStats) {
    val activeColor = MaterialTheme.colorScheme.primary
    val todayColor = MaterialTheme.colorScheme.tertiary
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    val maxMs = stats.days.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
    ) {
        val n = stats.days.size.coerceAtLeast(1)
        val slotW = size.width / n
        val barW = (slotW * 0.62f).coerceAtLeast(2.dp.toPx())
        stats.days.forEachIndexed { idx, day ->
            val cx = (idx + 0.5f) * slotW
            val x = cx - barW / 2f
            if (day.totalDurationMs <= 0L) {
                drawRoundRect(
                    color = emptyColor,
                    topLeft = Offset(x, size.height - 2.dp.toPx()),
                    size = Size(barW, 2.dp.toPx()),
                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                )
            } else {
                val h = ((day.totalDurationMs.toFloat() / maxMs) * (size.height - 2.dp.toPx()))
                    .coerceAtLeast(4.dp.toPx())
                val c = if (idx == stats.days.lastIndex) todayColor else activeColor
                drawRoundRect(
                    color = c,
                    topLeft = Offset(x, size.height - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThirtyDayStatsSubpage(
    stats: ThirtyDayAudioStats?,
    loading: Boolean,
    onBack: () -> Unit
) {
    var metricMode by rememberSaveable { mutableStateOf(StatsMetricMode.DURATION_MINUTES) }
    var hasAnimated by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            TopAppBar(
                title = { Text("近 30 日数据统计") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回洞察")
                    }
                },
                actions = {
                    HelpInfoButton(
                        title = "统计口径说明",
                        body = "仅统计近 30 天内本机有效声学切片（不含已抹除片段），包含环境、蜂窝通话、网络通话、蓝牙与 SOS 来源。"
                    )
                }
            )

            AnimatedContent(
                targetState = loading && stats == null,
                transitionSpec = {
                    fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(150))
                },
                modifier = Modifier.weight(1f),
                label = "stats30dSubpageLoading"
            ) { isLoading ->
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = VaultDimens.ScreenHorizontal),
                        contentAlignment = Alignment.Center
                    ) {
                        VaultExpressivePolygonLoader("正在加载近 30 日数据统计…")
                    }
                } else {
                    val data = stats
                    if (data == null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = VaultDimens.ScreenHorizontal),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "暂时无法加载近 30 日统计数据。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = VaultDimens.ScreenHorizontal),
                            contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance),
                            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
                        ) {
                            item {
                                TodayStatsHeroCard(
                                    todayDurationMs = data.todayDurationMs,
                                    todaySegments = data.todaySegments,
                                    todayWords = data.todayWords,
                                    hasAnimated = hasAnimated,
                                    onAnimationEnd = { hasAnimated = true }
                                )
                            }
                            item {
                                ThirtyDayMetricsGrid(
                                    totalDurationMs = data.totalDurationMs,
                                    totalSegments = data.totalSegments,
                                    totalWords = data.totalWords,
                                    currentStreak = data.currentStreakDays,
                                    maxStreak = data.maxStreakDays,
                                    hasAnimated = hasAnimated,
                                    onAnimationEnd = { hasAnimated = true }
                                )
                            }
                            item {
                                ThirtyDayDistributionCard(
                                    stats = data,
                                    metricMode = metricMode,
                                    onMetricModeChange = { metricMode = it }
                                )
                            }
                            item {
                                HourlyStatsDistributionCard(
                                    stats = data,
                                    metricMode = metricMode
                                )
                            }
                            item {
                                MultiWeekHeatmapSection(
                                    stats = data,
                                    metricMode = metricMode
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayStatsHeroCard(
    todayDurationMs: Long,
    todaySegments: Int,
    todayWords: Long,
    hasAnimated: Boolean,
    onAnimationEnd: () -> Unit
) {
    val todayMinutes = (todayDurationMs / 60_000L).let {
        if (todayDurationMs in 1L..59_999L) 1L else it
    }
    val animMinutes = animateStatNumber(todayMinutes, hasAnimated, onAnimationEnd)
    val animSegments = animateStatNumber(todaySegments.toLong(), hasAnimated, onAnimationEnd)
    val animWords = animateStatNumber(todayWords, hasAnimated, onAnimationEnd)

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = "今日声学记忆",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                ) {
                    Text(
                        text = if (todaySegments > 0) "今日已记录" else "今日待记录",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (todaySegments > 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(
                        text = "录音时长",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = formatCompactCount(animMinutes),
                            style = MaterialTheme.typography.headlineLarge.tabular(),
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = " 分钟",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "片段",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "$animSegments",
                            style = MaterialTheme.typography.headlineMedium.tabular(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = " 段",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "转写字数",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = formatCompactCount(animWords),
                            style = MaterialTheme.typography.headlineMedium.tabular(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = " 字",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThirtyDayMetricsGrid(
    totalDurationMs: Long,
    totalSegments: Int,
    totalWords: Long,
    currentStreak: Int,
    maxStreak: Int,
    hasAnimated: Boolean,
    onAnimationEnd: () -> Unit
) {
    val totalMinutes = (totalDurationMs / 60_000L).let {
        if (totalDurationMs in 1L..59_999L) 1L else it
    }
    val animMins = animateStatNumber(totalMinutes, hasAnimated, onAnimationEnd)
    val animSegs = animateStatNumber(totalSegments.toLong(), hasAnimated, onAnimationEnd)
    val animWords = animateStatNumber(totalWords, hasAnimated, onAnimationEnd)
    val animCurStreak = animateStatNumber(currentStreak.toLong(), hasAnimated, onAnimationEnd)
    val animMaxStreak = animateStatNumber(maxStreak.toLong(), hasAnimated, onAnimationEnd)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CompactMetricTile(
                modifier = Modifier.weight(1f),
                title = "30 天录音时长",
                value = formatCompactCount(animMins),
                unit = "分钟"
            )
            CompactMetricTile(
                modifier = Modifier.weight(1f),
                title = "30 天片段与转写",
                value = formatCompactCount(animSegs),
                unit = "段 · ${formatCompactCount(animWords)}字"
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CompactMetricTile(
                modifier = Modifier.weight(1f),
                title = "当前连续活跃",
                value = "$animCurStreak",
                unit = "天"
            )
            CompactMetricTile(
                modifier = Modifier.weight(1f),
                title = "30 天最长连续",
                value = "$animMaxStreak",
                unit = "天"
            )
        }
    }
}

@Composable
private fun CompactMetricTile(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    unit: String
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge.tabular(),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun ThirtyDayDistributionCard(
    stats: ThirtyDayAudioStats,
    metricMode: StatsMetricMode,
    onMetricModeChange: (StatsMetricMode) -> Unit
) {
    val slots = remember(stats, metricMode) {
        stats.days.map { d ->
            val valueMap = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
                d.sourceDurationsMs.mapValues { (_, ms) -> (ms / 60_000L).coerceAtLeast(if (ms > 0L) 1L else 0L) }
            } else {
                d.sourceCounts.mapValues { (_, c) -> c.toLong() }
            }
            StackedSlot(
                label = d.label,
                fullLabel = d.fullLabel,
                totalValue = valueMap.values.sum(),
                secondaryCount = d.totalSegments,
                words = d.words,
                segmentsBySource = valueMap,
                sourceCounts = d.sourceCounts,
                sourceDurationsMs = d.sourceDurationsMs
            )
        }
    }
    var selectedIdx by remember(stats) {
        mutableStateOf<Int?>(slots.lastIndex.takeIf { it >= 0 })
    }
    val showLabelIndices = remember(slots.size) {
        setOf(0, 7, 14, 21, slots.lastIndex).filter { it in slots.indices }.toSet()
    }
    val totalTitle = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
        "共 ${formatDurationShort(stats.totalDurationMs)}"
    } else {
        "共 ${stats.totalSegments} 段"
    }

    TonalSectionCard(
        title = "每日趋势分布",
        subtitle = "${stats.days.firstOrNull()?.fullLabel.orEmpty()} 至 ${stats.today}",
        icon = Icons.Outlined.Timeline,
        action = {
            Text(
                text = totalTitle,
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = MaterialTheme.colorScheme.primary
            )
        }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatsMetricMode.entries.forEach { mode ->
                FilterChip(
                    selected = metricMode == mode,
                    onClick = { onMetricModeChange(mode) },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        StackedSourceBarChart(
            slots = slots,
            selectedIndex = selectedIdx,
            onSelectIndex = { selectedIdx = it },
            showLabelIndices = showLabelIndices,
            chartHeight = 175.dp
        )

        AnimatedVisibility(
            visible = selectedIdx != null && selectedIdx in slots.indices,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            selectedIdx?.let { idx ->
                if (idx in slots.indices) {
                    SlotDetailCard(slot = slots[idx], onClose = { selectedIdx = null })
                }
            }
        }

        SourceColorLegend(slots = slots)
    }
}

@Composable
private fun HourlyStatsDistributionCard(
    stats: ThirtyDayAudioStats,
    metricMode: StatsMetricMode
) {
    val slots = remember(stats, metricMode) {
        stats.hours.map { h ->
            val valueMap = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
                h.sourceDurationsMs.mapValues { (_, ms) -> (ms / 60_000L).coerceAtLeast(if (ms > 0L) 1L else 0L) }
            } else {
                h.sourceCounts.mapValues { (_, c) -> c.toLong() }
            }
            StackedSlot(
                label = h.label,
                fullLabel = h.fullLabel,
                totalValue = valueMap.values.sum(),
                secondaryCount = h.totalSegments,
                words = 0L,
                segmentsBySource = valueMap,
                sourceCounts = h.sourceCounts,
                sourceDurationsMs = h.sourceDurationsMs
            )
        }
    }
    var selectedHour by remember(slots) {
        val peak = slots.indices.maxByOrNull { slots[it].totalValue }
        mutableStateOf<Int?>(if (peak != null && slots[peak].totalValue > 0L) peak else null)
    }
    val showLabelIndices = remember(slots.size) {
        setOf(0, 3, 6, 9, 12, 15, 18, 21, 23).filter { it in slots.indices }.toSet()
    }

    TonalSectionCard(
        title = "24 小时时段分布",
        subtitle = "近 30 日各时段活跃度累计",
        icon = Icons.Outlined.Schedule
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        ) {
            Text(
                text = stats.peakHourRange,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }

        StackedSourceBarChart(
            slots = slots,
            selectedIndex = selectedHour,
            onSelectIndex = { selectedHour = it },
            showLabelIndices = showLabelIndices,
            chartHeight = 170.dp
        )

        AnimatedVisibility(
            visible = selectedHour != null && selectedHour in slots.indices,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            selectedHour?.let { idx ->
                if (idx in slots.indices) {
                    SlotDetailCard(slot = slots[idx], onClose = { selectedHour = null })
                }
            }
        }

        SourceColorLegend(slots = slots)
    }
}

@Composable
private fun StackedSourceBarChart(
    slots: List<StackedSlot>,
    selectedIndex: Int?,
    onSelectIndex: (Int?) -> Unit,
    showLabelIndices: Set<Int>,
    chartHeight: Dp
) {
    if (slots.isEmpty()) return
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.tabular()
    val outlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val activeLabelColor = MaterialTheme.colorScheme.primary
    val selectionBgColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val emptyBarColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val paletteMap = mapOf(
        "amb" to sourceColor("amb"),
        "call" to sourceColor("call"),
        "voip" to sourceColor("voip"),
        "bt" to sourceColor("bt"),
        "sos" to sourceColor("sos")
    )
    val fallbackColor = MaterialTheme.colorScheme.outline

    val n = slots.size
    val safeMax = (slots.maxOfOrNull { it.totalValue } ?: 0L).coerceAtLeast(1L)
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelectIndex)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(chartHeight)
            .pointerInput(slots) {
                detectTapGestures { offset ->
                    val slotW = size.width / n.toFloat()
                    val tapped = (offset.x / slotW).toInt().coerceIn(0, n - 1)
                    currentOnSelect(if (currentSelected == tapped) null else tapped)
                }
            }
            .pointerInput(slots) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val slotW = size.width / n.toFloat()
                        currentOnSelect((offset.x / slotW).toInt().coerceIn(0, n - 1))
                    },
                    onHorizontalDrag = { change, _ ->
                        val slotW = size.width / n.toFloat()
                        currentOnSelect((change.position.x / slotW).toInt().coerceIn(0, n - 1))
                    }
                )
            }
    ) {
        val canvasW = size.width
        val canvasH = size.height
        val labelAreaH = 24.dp.toPx()
        val barsH = canvasH - labelAreaH
        val slotW = canvasW / n.toFloat()
        val barW = (slotW * 0.65f).coerceIn(3.dp.toPx(), 20.dp.toPx())

        drawLine(outlineColor, Offset(0f, 0f), Offset(canvasW, 0f), 1f)
        drawLine(outlineColor.copy(alpha = 0.28f), Offset(0f, barsH / 2f), Offset(canvasW, barsH / 2f), 1f)
        drawLine(outlineColor, Offset(0f, barsH - 1f), Offset(canvasW, barsH - 1f), 1.5f)

        for (i in 0 until n) {
            val slot = slots[i]
            val cx = (i + 0.5f) * slotW
            val x = cx - barW / 2f
            if (selectedIndex == i) {
                drawRoundRect(
                    color = selectionBgColor,
                    topLeft = Offset(i * slotW, 0f),
                    size = Size(slotW, barsH),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
            }
            if (slot.totalValue <= 0L) {
                drawRoundRect(
                    color = emptyBarColor,
                    topLeft = Offset(x, barsH - 3.dp.toPx()),
                    size = Size(barW, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                )
            } else {
                val totalH = ((slot.totalValue.toFloat() / safeMax.toFloat()) * (barsH - 8.dp.toPx()))
                    .coerceAtLeast(4.dp.toPx())
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = x,
                            top = barsH - totalH,
                            right = x + barW,
                            bottom = barsH,
                            topLeftCornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                            topRightCornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                            bottomLeftCornerRadius = CornerRadius.Zero,
                            bottomRightCornerRadius = CornerRadius.Zero
                        )
                    )
                }
                clipPath(path) {
                    var currentBottom = barsH
                    val sorted = slot.segmentsBySource.entries.sortedByDescending { it.value }
                    for ((src, value) in sorted) {
                        if (value <= 0L) continue
                        val segH = (value.toFloat() / slot.totalValue.toFloat()) * totalH
                        val topY = currentBottom - segH
                        drawRect(
                            color = paletteMap[src] ?: fallbackColor,
                            topLeft = Offset(x, topY),
                            size = Size(barW, segH)
                        )
                        currentBottom = topY
                    }
                }
            }
        }

        for (i in showLabelIndices) {
            if (i !in 0 until n) continue
            val slot = slots[i]
            val selected = selectedIndex == i
            val layout = textMeasurer.measure(
                text = slot.label,
                style = labelStyle.copy(
                    color = if (selected) activeLabelColor else labelColor,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                )
            )
            val textW = layout.size.width
            val cx = (i + 0.5f) * slotW
            val textX = (cx - textW / 2f).coerceIn(0f, (canvasW - textW).coerceAtLeast(0f))
            drawText(layout, topLeft = Offset(textX, barsH + 6.dp.toPx()))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotDetailCard(
    slot: StackedSlot,
    onClose: () -> Unit
) {
    val totalMs = slot.sourceDurationsMs.values.sum()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append(slot.fullLabel)
                        append(" · ")
                        append(formatDurationShort(totalMs))
                        append(" · ")
                        append("${slot.secondaryCount} 段")
                        if (slot.words > 0L) append(" · ${formatCompactCount(slot.words)} 字")
                    },
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "收起",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onClose)
                )
            }
            if (slot.secondaryCount == 0) {
                Text(
                    text = "该时段暂无录音记录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val sorted = slot.sourceDurationsMs.entries.sortedByDescending { it.value }
                    for ((src, ms) in sorted) {
                        val cnt = slot.sourceCounts[src] ?: 0
                        val dotColor = sourceColor(src)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Canvas(Modifier.size(8.dp)) { drawCircle(dotColor) }
                            Text(
                                text = "${sourceDisplayLabel(src)} ${formatDurationShort(ms)} (${cnt}段)",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceColorLegend(slots: List<StackedSlot>) {
    val totals = remember(slots) {
        val map = LinkedHashMap<String, Int>()
        for (slot in slots) {
            for ((src, cnt) in slot.sourceCounts) {
                map[src] = (map[src] ?: 0) + cnt
            }
        }
        map.entries.sortedByDescending { it.value }
    }
    if (totals.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for ((src, cnt) in totals) {
            val dotColor = sourceColor(src)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Canvas(Modifier.size(8.dp)) { drawCircle(dotColor) }
                Text(
                    text = "${sourceDisplayLabel(src)} $cnt",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiWeekHeatmapSection(
    stats: ThirtyDayAudioStats,
    metricMode: StatsMetricMode
) {
    val hScroll = rememberScrollState()
    var selectedCell by remember(stats) { mutableStateOf<HeatmapDayCell?>(null) }

    LaunchedEffect(stats.heatmapColumns.size) {
        if (hScroll.maxValue > 0) {
            hScroll.scrollTo(hScroll.maxValue)
        }
    }

    val maxIntensityValue = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
        stats.heatmapMaxDurationMsPerDay.coerceAtLeast(1L)
    } else {
        stats.heatmapMaxCountPerDay.toLong().coerceAtLeast(1L)
    }

    TonalSectionCard(
        title = "近 ${stats.heatmapWeeks} 周活动热力图",
        subtitle = "按日历周横向滑动，点击方块查看当日来源占比",
        icon = Icons.Outlined.CalendarMonth
    ) {
        if (stats.heatmapColumns.isEmpty()) {
            Text(
                text = "暂无热力图数据。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("日", "一", "二", "三", "四", "五", "六").forEach { dayLabel ->
                        Box(
                            modifier = Modifier.height(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = dayLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (col in stats.heatmapColumns) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (cell in col) {
                                HeatmapCellBox(
                                    cell = cell,
                                    metricMode = metricMode,
                                    maxValue = maxIntensityValue,
                                    selected = selectedCell?.date == cell.date,
                                    onClick = {
                                        selectedCell = if (selectedCell?.date == cell.date) null else cell
                                    }
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = selectedCell != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                selectedCell?.let { cell ->
                    SlotDetailCard(
                        slot = StackedSlot(
                            label = cell.date.toString(),
                            fullLabel = cell.date.toString(),
                            totalValue = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
                                cell.totalDurationMs / 60_000L
                            } else {
                                cell.totalSegments.toLong()
                            },
                            secondaryCount = cell.totalSegments,
                            words = 0L,
                            segmentsBySource = emptyMap(),
                            sourceCounts = cell.sourceCounts,
                            sourceDurationsMs = cell.sourceDurationsMs
                        ),
                        onClose = { selectedCell = null }
                    )
                }
            }

            if (stats.heatmapTopSources.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for ((src, cnt) in stats.heatmapTopSources) {
                        val color = sourceColor(src)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Canvas(Modifier.size(10.dp)) {
                                drawRoundRect(
                                    color = color,
                                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                                )
                            }
                            Text(
                                text = "${sourceDisplayLabel(src)} $cnt",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapCellBox(
    cell: HeatmapDayCell,
    metricMode: StatsMetricMode,
    maxValue: Long,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cellValue = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
        cell.totalDurationMs
    } else {
        cell.totalSegments.toLong()
    }
    val intensity = if (maxValue <= 0L) 0f else (cellValue.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
    val baseAlpha = if (cell.totalSegments == 0) 0f else (0.28f + 0.72f * intensity).coerceIn(0.28f, 1f)
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
    val selectedRingColor = MaterialTheme.colorScheme.primary
    val paletteMap = mapOf(
        "amb" to sourceColor("amb"),
        "call" to sourceColor("call"),
        "voip" to sourceColor("voip"),
        "bt" to sourceColor("bt"),
        "sos" to sourceColor("sos")
    )
    val fallbackColor = MaterialTheme.colorScheme.outline

    Canvas(
        modifier = Modifier
            .size(12.dp)
            .clickable(onClick = onClick)
    ) {
        val corner = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
        if (cell.totalSegments == 0) {
            drawRoundRect(color = emptyColor, cornerRadius = corner)
        } else {
            val weightMap = if (metricMode == StatsMetricMode.DURATION_MINUTES) {
                cell.sourceDurationsMs
            } else {
                cell.sourceCounts.mapValues { (_, c) -> c.toLong() }
            }
            val sorted = weightMap.entries.filter { it.value > 0L }.sortedByDescending { it.value }
            val top = if (sorted.size <= 4) sorted else sorted.take(4)
            val topTotal = top.sumOf { it.value }.coerceAtLeast(1L)
            val cellPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = 0f,
                        right = size.width,
                        bottom = size.height,
                        cornerRadius = corner
                    )
                )
            }
            clipPath(cellPath) {
                var x = 0f
                for ((src, v) in top) {
                    val w = size.width * (v.toFloat() / topTotal.toFloat())
                    drawRect(
                        color = (paletteMap[src] ?: fallbackColor).copy(alpha = baseAlpha),
                        topLeft = Offset(x, 0f),
                        size = Size(w, size.height)
                    )
                    x += w
                }
            }
        }
        if (selected) {
            drawRoundRect(
                color = selectedRingColor,
                cornerRadius = corner,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
            )
        }
    }
}
