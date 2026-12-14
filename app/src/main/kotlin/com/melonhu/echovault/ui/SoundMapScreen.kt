package com.melonhu.echovault.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SoundMapScreen(
    keys: List<String>,
    vm: TimelineViewModel,
    filters: SearchFilters,
    onOpenSoundMapSettings: () -> Unit = {}
) {
    var show by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { show = true },
        label = { Text(if (filters.cell != null) "地点 · 已选" else "地点") },
        leadingIcon = { Icon(Icons.Outlined.LocationOn, null, Modifier.size(16.dp)) }
    )
    if (!show) return
    var key by remember(keys) { mutableStateOf(filters.cell?.takeIf { it in keys } ?: keys.firstOrNull()) }
    var days by remember { mutableIntStateOf(7) }
    var rows by remember(key, days) { mutableStateOf<List<SegmentRecord>?>(null) }
    var failed by remember(key, days) { mutableStateOf(false) }
    LaunchedEffect(key, days) {
        val selected = key ?: return@LaunchedEffect
        try {
            rows = vm.places(selected, days)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    ModalBottomSheet({ show = false }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            Text("声音地图", style = MaterialTheme.typography.headlineSmall)
            if (keys.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.LocationOn,
                    title = "还没有地点足迹",
                    subtitle = "点击下方按钮将直达「声音地图与位置授权」，开启开关并授权后即可按地点回溯录音。",
                    action = {
                        Button(onClick = {
                            show = false
                            onOpenSoundMapSettings()
                        }) { Text("前往开启") }
                    }
                )
                return@Column
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                keys.forEachIndexed { i, place ->
                    FilterChip(
                        selected = place == key,
                        onClick = { key = place },
                        label = {
                            Text(
                                (if (place.startsWith("w")) "隐私网络 " else "基站区域 ") + (i + 1),
                                style = MaterialTheme.typography.labelLarge.tabular()
                            )
                        }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in listOf(1, 7, 30)) {
                    FilterChip(selected = days == n, onClick = { days = n }, label = { Text("近 $n 天") })
                }
            }
            val isApplied = key == filters.cell
            if (isApplied) {
                OutlinedButton(
                    onClick = {
                        vm.filters(filters.atPlace(null))
                        show = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("清除时间线与问答的地点筛选") }
            } else {
                Button(
                    onClick = {
                        vm.filters(filters.atPlace(key))
                        show = false
                    },
                    enabled = key != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("在时间线和外挂大脑问答中使用此地点") }
            }
            when {
                failed -> InlineStatusBanner("无法读取加密索引", icon = Icons.Outlined.Info, tone = BadgeTone.Error)
                rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                rows.isNullOrEmpty() -> EmptyStateCard(
                    icon = Icons.Outlined.LocationOn,
                    title = "近 $days 天在此地点暂无录音",
                    subtitle = "可切换更长时间范围或其他地点分组。"
                )
                else -> {
                    Text(
                        "最近 ${rows.orEmpty().size} 条记录 · 点选回听",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val format = remember { DateFormat.getDateTimeInstance() }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(rows.orEmpty(), key = { it.segmentUuid }) { row ->
                            Surface(
                                onClick = { show = false; vm.open(row, 0L) },
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            format.format(Date(row.startEpochMs)),
                                            style = MaterialTheme.typography.bodyMedium.tabular()
                                        )
                                        StatusBadge(sourceDisplayLabel(row.sourceType), tone = BadgeTone.Secondary)
                                    }
                                    Icon(
                                        Icons.Outlined.PlayCircle,
                                        contentDescription = "播放",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
