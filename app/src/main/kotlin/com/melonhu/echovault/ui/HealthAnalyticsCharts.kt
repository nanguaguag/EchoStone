package com.melonhu.echovault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.AcousticHistory
import com.melonhu.echovault.storage.DailyHealthMetric
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.LegendDot
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.theme.tabular

@Composable
internal fun HealthAnalyticsCharts(metrics: List<DailyHealthMetric>, history: AcousticHistory) {
    var days by remember { mutableIntStateOf(7) }
    val colors = MaterialTheme.colorScheme
    val dates = List(days) { history.today.minusDays((days - it - 1).toLong()) }
    val rows = dates.map { day -> metrics.find { it.day == day.toString() } }
    Panel("声音趋势 · ${dates.first()} 至 ${dates.last()}") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in listOf(7, 14)) FilterChip(n == days, { days = n }, { Text("$n 天") })
        }
        val series = listOf("鼾声", "磨牙", "咳嗽", "喷嚏", "呼吸间隔", ">85 dB 分钟")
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
            Text("$label · 峰值 ${"%.1f".format(values.max())}", style = MaterialTheme.typography.labelMedium)
            Bars(values.map { listOf(it) }, listOf(if (i == 5) colors.error else colors.primary))
        }
        val moods = history.emotions.takeLast(days)
        Text("每日情绪 · 愤怒 / 开心 / 悲伤 / 平静")
        val palette = listOf(colors.error, colors.primary, colors.tertiary, colors.outline)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("愤怒", "开心", "悲伤", "平静").forEachIndexed { i, name ->
                LegendDot(color = palette[i], label = name)
            }
        }
        Bars(moods.map { it.map(Int::toFloat) }, palette)
        moods.forEachIndexed { i, counts ->
            if (counts[0] >= 3) {
                StatusBadge(
                    label = "${dates[i]} · 愤怒标签 ${counts[0]} 次",
                    icon = Icons.Outlined.Whatshot,
                    tone = BadgeTone.Error
                )
            }
        }
        Text("夜间活动 · 每行一晚，按片段开始时间")
        Text("22    23    00    01    02    03    04    05    06", style = MaterialTheme.typography.labelSmall)
        val nights = history.nights.takeLast(days)
        val peak = nights.maxOf { it.max() }.coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().height((days * 12).dp)) {
            val w = size.width / 9
            val h = size.height / days
            nights.forEachIndexed { y, night ->
                night.forEachIndexed { x, count ->
                    drawRect(colors.primary.copy(alpha = 0.08f + 0.92f * count / peak),
                        Offset(x * w, y * h), Size(w - 2, h - 2))
                }
            }
        }
        Text("从旧到新 · 颜色越深活动越多。空白含未采集时段。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Bars(data: List<List<Float>>, palette: List<Color>) {
    val max = data.maxOf { it.sum() }.coerceAtLeast(1f)
    Canvas(Modifier.fillMaxWidth().height(38.dp)) {
        val width = size.width / data.size
        data.forEachIndexed { i, stack ->
            var y = size.height
            stack.forEachIndexed { j, value ->
                val height = size.height * value / max
                y -= height
                drawRect(palette[j], Offset(i * width, y), Size(width * 0.8f, height))
            }
        }
    }
}
