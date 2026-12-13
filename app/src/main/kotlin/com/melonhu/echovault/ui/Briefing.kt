package com.melonhu.echovault.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun selfBubble(label: String?) = label?.startsWith("本人 · ") == true
internal fun recoveryWords(value: String) = value.trim().split(Regex("\\s+")).also { require(it.size == 24) }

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
    var digest by remember { mutableStateOf("") }
    var metrics by remember { mutableStateOf(emptyList<com.melonhu.echovault.storage.DailyHealthMetric>()) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val checked = remember(digest) { mutableStateMapOf<Int, Boolean>() }
    val lines = remember(digest) { digest.lines().filter { it.isNotBlank() } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val content = lines.mapIndexed { i, line ->
            if (checked[i] == true) line.replaceFirst("- [ ]", "- [x]") else line
        }.joinToString("\n\n")
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(content.toByteArray()) }
                    "已导出明文日报"
                }.getOrDefault("导出失败")
            }
        }
    }
    LaunchedEffect(Unit) {
        runCatching {
            val data = withContext(Dispatchers.IO) {
                SqlcipherSegmentStore(context, StorageTierManager.create(context)).use {
                    it.digests.latest() to it.health.recent()
                }
            }
            digest = data.first
            metrics = data.second
        }.onFailure { message = "无法读取加密记录" }
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("回顾与课堂", style = MaterialTheme.typography.headlineMedium) }
        item { Panel("课堂") { Classroom() } }
        item {
            Panel("最近日报") {
                if (digest.isEmpty()) Text("尚无日报。需导入 3B 模型，并在符合条件的夜间生成。")
                else TextButton({ export.launch("digest.md") }) { Text("导出明文 Markdown（含转写摘要）") }
                if (message.isNotEmpty()) Text(message)
            }
        }
        itemsIndexed(lines) { index, line ->
            val match = sourceLink.matchEntire(line)
            if (match == null) Text(line.removePrefix("# ")) else {
                val groups = match.groupValues
                Row {
                    Checkbox(checked[index] == true, { checked[index] = it })
                    Text(groups[1], Modifier.weight(1f))
                    TextButton({ vm.jump(groups[2], groups[3].toLong()) }) { Text("回听") }
                }
            }
        }
        item {
            Panel("声音趋势 · 最近 14 个记录日") {
                Text("记录模型识别到的声音次数。间隔仅指呼吸声检测间隔，不能用于诊断。")
                if (metrics.isEmpty()) Text("暂无数据，请检查声音分类模型。")
                metrics.forEach { metric ->
                    HorizontalDivider()
                    Text(metric.day, style = MaterialTheme.typography.titleMedium)
                    val exposureMin = metric.exposureMs / 60000L
                    Text("鼾声 ${metric.snore} · 磨牙 ${metric.bruxism} · 咳嗽 ${metric.cough} · 喷嚏 ${metric.sneeze} · 间隔 ${metric.gaps} · >85dB ${exposureMin}分")
                }
            }
        }
    }
}
