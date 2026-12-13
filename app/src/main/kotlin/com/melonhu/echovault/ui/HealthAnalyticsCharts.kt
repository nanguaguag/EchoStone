package com.melonhu.echovault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.AcousticHistory
import com.melonhu.echovault.storage.DailyHealthMetric
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.LegendDot
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.tabular

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HealthAnalyticsCharts(metrics: List<DailyHealthMetric>, history: AcousticHistory) {
    var days by remember { mutableIntStateOf(7) }
    val colors = MaterialTheme.colorScheme
    val dates = List(days) { history.today.minusDays((days - it - 1).toLong()) }
    val rows = dates.map { day -> metrics.find { it.day == day.toString() } }

    TonalSectionCard(
        title = "声音与情绪趋势图表",
        subtitle = "${dates.first()} 至 ${dates.last()}",
        icon = Icons.Outlined.GraphicEq
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in listOf(7, 14)) {
                FilterChip(
                    selected = n == days,
                    onClick = { days = n },
                    label = { Text("近 $n 天", style = MaterialTheme.typography.labelMedium.tabular()) }
                )
            }
        }
        val series = listOf("鼾声", "磨牙", "咳嗽", "喷嚏", "呼吸间隔", ">85 dB 分钟")
        val gridColor = colors.outlineVariant.copy(alpha = 0.4f)
        for ((i, label) in series.withIndex()) {
            val values = rows.map { m ->
                if (m == null) 0f else when (i) {
                    0 -> m.snore.toFloat()
                    1 -> m.bruxism.toFloat()
                    2 -> m.cough.toFloat()
                    3 -> m.sneeze.toFloat()
                    4 -> m.gaps.toFloat()
                    else -> m.exposureMs / 60000f
                }
            }
            val peak = values.max()
            val barColor = if (i == 5) colors.error else colors.primary
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "峰值 ${"%.1f".format(peak)}",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                RoundedBars(
                    data = values.map { listOf(it) },
                    palette = listOf(barColor),
                    gridColor = gridColor
                )
            }
        }

        VaultDivider()

        val moods = history.emotions.takeLast(days)
        val palette = listOf(colors.error, colors.primary, colors.tertiary, colors.outline)
        Text("每日情绪分布", style = MaterialTheme.typography.titleSmall)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("愤怒", "开心", "悲伤", "平静").forEachIndexed { i, name ->
                LegendDot(color = palette[i], label = name)
            }
        }
        RoundedBars(
            data = moods.map { it.map(Int::toFloat) },
            palette = palette,
            gridColor = gridColor
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            moods.forEachIndexed { i, counts ->
                if (counts[0] >= 3) {
                    StatusBadge(
                        label = "${dates[i]} · 愤怒标签 ${counts[0]} 次",
                        icon = Icons.Outlined.Whatshot,
                        tone = BadgeTone.Error
                    )
                }
            }
        }

        VaultDivider()

        Text("夜间活动热力图（22:00 – 06:00）", style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.fillMaxWidth()) {
            for (h in listOf("22", "23", "00", "01", "02", "03", "04", "05", "06")) {
                Text(
                    text = h,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        val nights = history.nights.takeLast(days)
        val peak = nights.maxOf { it.max() }.coerceAtLeast(1)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height((days * 14).dp)
        ) {
            val gap = 3.dp.toPx()
            val w = (size.width - gap * 8) / 9f
            val h = (size.height - gap * (days - 1).coerceAtLeast(0)) / days.coerceAtLeast(1)
            val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            nights.forEachIndexed { y, night ->
                night.forEachIndexed { x, count ->
                    val alpha = if (count == 0) 0.08f else 0.22f + 0.78f * count / peak
                    drawRoundRect(
                        color = colors.primary.copy(alpha = alpha),
                        topLeft = Offset(x * (w + gap), y * (h + gap)),
                        size = Size(w.coerceAtLeast(2f), h.coerceAtLeast(2f)),
                        cornerRadius = corner
                    )
                }
            }
        }
        Text(
            "按行从旧到新排列（每行一晚，按片段开始小时统计）。颜色越深活动越密集，浅底含未采集时段。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RoundedBars(
    data: List<List<Float>>,
    palette: List<Color>,
    gridColor: Color
) {
    val max = data.maxOf { it.sum() }.coerceAtLeast(1f)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
    ) {
        // Subtle mid-line and baseline for visual scale reference.
        drawLine(
            color = gridColor.copy(alpha = 0.55f),
            start = Offset(0f, size.height * 0.5f),
            end = Offset(size.width, size.height * 0.5f),
            strokeWidth = 1.dp.toPx()
        )
        drawLine(
            color = gridColor,
            start = Offset(0f, size.height - 0.5.dp.toPx()),
            end = Offset(size.width, size.height - 0.5.dp.toPx()),
            strokeWidth = 1.dp.toPx()
        )
        val slot = size.width / data.size.coerceAtLeast(1)
        val barWidth = (slot * 0.68f).coerceAtLeast(3f)
        val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        data.forEachIndexed { i, stack ->
            val x = i * slot + (slot - barWidth) / 2f
            val total = stack.sum()
            if (total <= 0f) {
                drawRoundRect(
                    color = gridColor.copy(alpha = 0.65f),
                    topLeft = Offset(x, size.height - 3.dp.toPx()),
                    size = Size(barWidth, 2.dp.toPx()),
                    cornerRadius = radius
                )
            } else {
                var y = size.height
                stack.forEachIndexed { j, value ->
                    if (value > 0f) {
                        val height = (size.height * value / max).coerceAtLeast(3.dp.toPx())
                        y -= height
                        drawRoundRect(
                            color = palette[j],
                            topLeft = Offset(x, y.coerceAtLeast(0f)),
                            size = Size(barWidth, height),
                            cornerRadius = radius
                        )
                    }
                }
            }
        }
    }
}
