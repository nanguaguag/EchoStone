package com.melonhu.echovault.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.melonhu.echovault.core.ai.CalendarTodoSync
import com.melonhu.echovault.core.ai.MarkdownVaultSync
import com.melonhu.echovault.storage.*
import kotlinx.coroutines.*

@Composable
internal fun BriefingSync(items: List<ActionItem>, beforePicker: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf(false) }
    var calendars by remember { mutableStateOf(emptyList<Pair<Long, String>>()) }
    var selected by remember(items) { mutableStateOf(emptySet<Long>()) }
    var busy by remember { mutableStateOf(false) }

    fun execute(task: () -> String) {
        scope.launch {
            busy = true
            try {
                status = withContext(Dispatchers.IO) { task() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                status = "操作失败，请检查授权和目标位置。"
            } finally {
                folder = withContext(Dispatchers.IO) { MarkdownVaultSync(app).enabled() }
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { folder = withContext(Dispatchers.IO) { MarkdownVaultSync(app).enabled() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        scope.launch {
            calendars = withContext(Dispatchers.IO) {
                runCatching { CalendarTodoSync(app).calendars() }.getOrDefault(emptyList())
            }
            if (calendars.isEmpty()) status = "没有授权或没有可写的本地日历。"
        }
    }
    fun writeNote() = SqlcipherSegmentStore(app, StorageTierManager.create(app)).use {
        check(it.digests.latestDay() != null)
        MarkdownVaultSync(app).sync(it)
        "已写入最新日报"
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) execute {
            MarkdownVaultSync(app).select(uri)
            writeNote()
        }
    }
    Panel("本地同步") {
        if (items.isNotEmpty()) TextButton({
            status = ""
            beforePicker()
            permission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }, enabled = !busy) { Text("选择待办并写入系统日历") }
        Text("选择本机文件夹将明文导出最新日报、待办、沟通及健康信息，夜间会更新同名日报。")
        if (folder) {
            TextButton({ execute { writeNote() } }, enabled = !busy) { Text("更新 Markdown 日报") }
            TextButton({ execute { MarkdownVaultSync(app).select(null); "已停止同步，已导出的文件保留" } },
                enabled = !busy) { Text("停止文件夹同步") }
        } else {
            TextButton({ status = ""; beforePicker(); picker.launch(null) }, enabled = !busy) { Text("选择本地 Obsidian 文件夹") }
        }
        if (status.isNotBlank()) Text(status)
    }
    if (calendars.isNotEmpty()) AlertDialog(
        onDismissRequest = { calendars = emptyList() },
        title = { Text("选择待办和本地日历") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("将勾选的摘要与回听链接按简报日期写入全天事件。点击日历名称确认。")
                for (item in items) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item.id in selected, { selected = if (it) selected + item.id else selected - item.id })
                    Text(item.description)
                }
                for ((id, label) in calendars) TextButton({
                    val approved = items.filter { it.id in selected }
                    calendars = emptyList()
                    execute {
                        CalendarTodoSync(app).save(id, approved)
                        "已更新本地日历"
                    }
                }, enabled = selected.isNotEmpty()) { Text("写入 $label") }
            }
        },
        confirmButton = { TextButton({ calendars = emptyList() }) { Text("取消") } }
    )
}
