package com.melonhu.echovault.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.SegmentRecord
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SoundMapScreen(keys: List<String>, vm: TimelineViewModel, filters: SearchFilters) {
    var show by remember { mutableStateOf(false) }
    AssistChip({ show = true }, { Text("声音地图") })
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
        Column(Modifier.padding(20.dp)) {
            Text("声音地图 · 时空足迹", style = MaterialTheme.typography.titleLarge)
            if (keys.isEmpty()) {
                Text("暂无地点。请在录音场景开启声音地图并授权位置。")
                return@Column
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                keys.forEachIndexed { i, place ->
                    FilterChip(place == key, { key = place }, {
                        Text((if (place.startsWith("w")) "网络 " else "区域 ") + (i + 1))
                    })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in listOf(1, 7, 30)) FilterChip(days == n, { days = n }, { Text("近 $n 天") })
            }
            TextButton({
                vm.filters(filters.atPlace(key.takeUnless { it == filters.cell }))
                show = false
            }) { Text(if (key == filters.cell) "清除地点筛选" else "在时间线和问答中使用此地点") }
            when {
                failed -> Text("无法读取加密索引")
                rows == null -> LinearProgressIndicator()
                rows.isNullOrEmpty() -> Text("这段时间没有录音")
                else -> {
                    Text("最近 ${rows.orEmpty().size} 条 · 点选查看")
                    val format = remember { DateFormat.getDateTimeInstance() }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(rows.orEmpty()) { row ->
                            TextButton({ show = false; vm.open(row, 0L) }) {
                                Text(format.format(Date(row.startEpochMs)) + " · " + sourceDisplayLabel(row.sourceType))
                            }
                        }
                    }
                }
            }
        }
    }
}
