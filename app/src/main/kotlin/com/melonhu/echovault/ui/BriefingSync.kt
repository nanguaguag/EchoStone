package com.melonhu.echovault.ui

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.core.ai.CalendarTodoSync
import com.melonhu.echovault.core.ai.MarkdownVaultSync
import com.melonhu.echovault.storage.ActionItem
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BriefingSync(items: List<ActionItem>, beforePicker: () -> Unit) {
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var folder by remember { mutableStateOf(false) }
    var calendars by remember { mutableStateOf(emptyList<Pair<Long, String>>()) }
    var selected by remember(items) { mutableStateOf(emptySet<Long>()) }
    var busy by remember { mutableStateOf(false) }

    fun execute(task: () -> String) {
        scope.launch {
            busy = true
            try {
                val okMsg = withContext(Dispatchers.IO) { task() }
                status = okMsg to BadgeTone.Success
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                status = "操作失败，请检查授权、日报是否存在与目标位置" to BadgeTone.Error
            } finally {
                folder = withContext(Dispatchers.IO) { MarkdownVaultSync(app).enabled() }
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { folder = withContext(Dispatchers.IO) { MarkdownVaultSync(app).enabled() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        gate?.markSafCallback()
        scope.launch {
            calendars = withContext(Dispatchers.IO) {
                runCatching { CalendarTodoSync(app).calendars() }.getOrDefault(emptyList())
            }
            if (calendars.isEmpty()) status = "未授予日历权限或设备上没有可写的本地日历" to BadgeTone.Warning
        }
    }
    fun syncRecentNotes(): Int = SqlcipherSegmentStore(app, StorageTierManager.create(app)).use {
        MarkdownVaultSync(app).syncRecent(it)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        gate?.markSafCallback()
        if (uri != null) execute {
            MarkdownVaultSync(app).select(uri)
            val synced = runCatching { syncRecentNotes() }.getOrDefault(0)
            if (synced > 0) "已绑定目录并导出 $synced 份 Markdown 日报"
            else "已绑定 Obsidian 目录，后续生成日报后将自动同步"
        }
    }

    TonalSectionCard(
        title = "本地同步 · 日历与 Obsidian",
        subtitle = "导出至本机指定目录或本地系统日历，全程离线不经云端。",
        icon = Icons.Outlined.Share,
        badge = {
            StatusBadge(
                label = if (folder) "Obsidian 已绑定" else "未绑定目录",
                icon = if (folder) Icons.Outlined.Check else null,
                tone = if (folder) BadgeTone.Success else BadgeTone.Neutral
            )
        }
    ) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

        FilledTonalButton(
            onClick = {
                status = null
                beforePicker()
                runCatching {
                    permission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                }.onFailure { gate?.clearSuppressedStopLock() }
            },
            enabled = !busy && items.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (items.isNotEmpty()) "选择待办并写入系统日历 (${items.size} 条)"
                else "暂无口头待办可写入系统日历"
            )
        }

        VaultDivider()
        Text(
            "选择本机 Obsidian 文件夹后，将明文导出最新日报、待办、沟通教练与健康指标，并在夜间完成日报后自动更新同名文件。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (folder) {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val synced = withContext(Dispatchers.IO) { syncRecentNotes() }
                                status = if (synced > 0) {
                                    "已补齐同步近 $synced 份 Markdown 日报至选定目录" to BadgeTone.Success
                                } else {
                                    "当前暂无近 7 日每日简报可导出" to BadgeTone.Warning
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                status = "操作失败，请检查授权与目标位置" to BadgeTone.Error
                            } finally {
                                folder = withContext(Dispatchers.IO) { MarkdownVaultSync(app).enabled() }
                                busy = false
                            }
                        }
                    },
                    enabled = !busy
                ) { Text("立即更新 Markdown 日报") }
                OutlinedButton(
                    onClick = { execute { MarkdownVaultSync(app).select(null); "已停止文件夹同步，已导出文件保留" } },
                    enabled = !busy
                ) { Text("停止同步") }
            } else {
                OutlinedButton(
                    onClick = {
                        status = null
                        beforePicker()
                        runCatching { picker.launch(null) }
                            .onFailure { gate?.clearSuppressedStopLock() }
                    },
                    enabled = !busy
                ) { Text("选择本地 Obsidian 文件夹") }
            }
        }
        status?.let { (msg, tone) ->
            InlineStatusBanner(
                message = msg,
                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = tone
            )
        }
    }

    if (calendars.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { calendars = emptyList() },
            title = { Text("选择待办和本地日历") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "将勾选的摘要与回听链接按简报日期写入全天事件，点选下方日历名称确认写入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (item in items) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = item.id in selected,
                                onCheckedChange = { selected = if (it) selected + item.id else selected - item.id }
                            )
                            Text(item.description, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    VaultDivider()
                    for ((id, label) in calendars) {
                        FilledTonalButton(
                            onClick = {
                                val approved = items.filter { it.id in selected }
                                calendars = emptyList()
                                execute {
                                    CalendarTodoSync(app).save(id, approved, items)
                                    "已写入 ${approved.size} 条待办至「$label」"
                                }
                            },
                            enabled = selected.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("写入 $label") }
                    }
                }
            },
            confirmButton = { TextButton({ calendars = emptyList() }) { Text("关闭") } }
        )
    }
}
