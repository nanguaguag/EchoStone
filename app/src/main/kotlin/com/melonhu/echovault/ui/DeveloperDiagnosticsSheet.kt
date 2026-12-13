package com.melonhu.echovault.ui

import android.text.format.Formatter
import androidx.compose.ui.res.stringResource
import com.melonhu.echovault.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

import androidx.compose.material3.ModalBottomSheet

private val segmentDate = DateTimeFormatter.ofPattern("MM 月 dd 日 HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeveloperDiagnosticsSheet(
    state: DiagnosticsUiState, onRunNativeSmoke: () -> Unit, onRunRamFreeze: () -> Unit,
    onRequestPermissions: () -> Unit, onOpenUsageAccess: () -> Unit, dismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = dismiss) {
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Text(stringResource(R.string.developer_tools), style = MaterialTheme.typography.titleLarge) }
            item { NativeStats(state, onRunNativeSmoke, onRunRamFreeze) }
            item { StorageSummary(state) }
            items(state.vault.recentSegments, key = { it.segmentUuid }) { SegmentCard(it) }
            item { PrivilegeAudit(state, onRequestPermissions, onOpenUsageAccess) }
            if (state.events.isNotEmpty()) {
                item { Text("运行事件", style = MaterialTheme.typography.titleMedium) }
                items(state.events, key = { it.id }) { event ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(event.timestampText, style = MaterialTheme.typography.labelMedium)
                            Text("${event.source} · ${event.message}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeStats(state: DiagnosticsUiState, onOpusWrite: () -> Unit, onRamFreeze: () -> Unit) {
    val context = LocalContext.current
    DiagnosticCard("音频处理") {
        val stats = state.nativeMetrics
        LabelValue("JNI", if (state.nativeLoaded) "就绪" else "待机")
        LabelValue("处理帧数", stats.framesProcessed.toString())
        LabelValue("过滤帧数", stats.framesGated.toString())
        LabelValue("编码帧数", stats.framesEncoded.toString())
        LabelValue("编码大小", Formatter.formatFileSize(context, stats.bytesEncoded))
        LabelValue("封存片段", stats.segmentsWritten.toString())
        HorizontalDivider()
        FilledTonalButton(
            onClick = onOpusWrite,
            enabled = !state.nativeCheckRunning,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.check_opus)) }
        FilledTonalButton(
            onClick = onRamFreeze,
            enabled = !state.nativeCheckRunning,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.check_flashback)) }
        if (state.nativeCheckRunning) {
            Text("正在检查音频引擎", style = MaterialTheme.typography.bodyMedium)
        } else {
            state.nativeCheckResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun StorageSummary(state: DiagnosticsUiState) {
    val context = LocalContext.current
    val vault = state.vault
    val unlocked = state.privileges.storageTier == StorageTier.CE_HOT_VAULT
    DiagnosticCard(if (unlocked) "音频保险库" else "设备暂存区") {
        if (vault.available) {
            LabelValue("片段数", vault.segments.toString())
            LabelValue("音频大小", Formatter.formatFileSize(context, vault.bytes))
            if (vault.recentSegments.isEmpty()) {
                Text(if (unlocked) "暂无已索引片段" else "解锁后可查看索引")
            }
        } else {
            Text("无法读取存储统计")
        }
    }
}

@Composable
private fun SegmentCard(segment: SegmentRecord) {
    val source = sourceDisplayLabel(segment.sourceType)
    val time = segmentDate.format(Instant.ofEpochMilli(segment.startEpochMs))
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$source · $time", style = MaterialTheme.typography.titleMedium)
            LabelValue("时长", durationLabel(segment.durationMs))
            segment.peerDisplayRedacted?.let { LabelValue("对方", it) }
            segment.foregroundAppPkg?.let { LabelValue("前台应用", it) }
            segment.btDeviceName?.let { LabelValue("蓝牙", it) }
            if (segment.wifiSsid != null) LabelValue("Wi-Fi", "已分组")
            if (segment.cellId != null) LabelValue("基站", "已分组")
        }
    }
}

@Composable
private fun PrivilegeAudit(state: DiagnosticsUiState, requestPermissions: () -> Unit, usageAccess: () -> Unit) {
    val context = LocalContext.current
    val gate = (androidx.activity.compose.LocalActivity.current as? MainActivity)?.gate
    val privileges = state.privileges
    DiagnosticCard("权限与 MIUI / HyperOS 保活体检") {
        LabelValue("安装类型", if (privileges.systemInstall) "系统特权应用" else "普通应用")
        LabelValue("麦克风", grantLabel(privileges.recordAudioGranted))
        LabelValue("通话音频输出", grantLabel(privileges.captureAudioOutputGranted))
        LabelValue("通话控制", grantLabel(privileges.controlInCallGranted))
        LabelValue("特权开机后台直启", grantLabel(privileges.privilegedBgFgsGranted))
        LabelValue("通知", grantLabel(privileges.notificationsGranted))
        LabelValue("使用情况访问", grantLabel(privileges.usageAccessGranted))
        LabelValue("小核调度", when (state.littleCoresPinned) {
            true -> "已绑定"
            false -> "默认调度"
            null -> "空闲"
        })
        LabelValue("守护进程 PID", state.pid.takeIf { it > 0 }?.toString() ?: "未连接")
        LabelValue("环境麦克风", if (state.mic) "开启" else "关闭")
        LabelValue("VoIP 音频接入", if (state.voipActive) "通话接入中" else "待机")
        LabelValue("电池优化豁免", if (state.dozeExempt) "已豁免" else "受限（建议豁免）")
        LabelValue("后台限制", if (state.backgroundRestricted) "已受限" else "正常")
        LabelValue("守护进程历史退出", state.lastExitSummary)
        LabelValue("LSPosed 系统钩子", state.bridgeApiVersion?.let { "API $it 已连接" } ?: "等待心跳")
        Text(
            "MIUI / HyperOS 建议在系统设置中开启「自启动」、关闭「省电策略」并在最近任务下拉锁定。",
            style = MaterialTheme.typography.bodySmall
        )
        if (!privileges.recordAudioGranted || !privileges.notificationsGranted) {
            TextButton(onClick = requestPermissions) { Text("申请运行权限") }
        }
        if (!privileges.usageAccessGranted) {
            TextButton(onClick = usageAccess) { Text("打开使用情况设置") }
        }
        TextButton(onClick = {
            gate?.suppressNextStopLock()
            val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.fromParts("package", context.packageName, null)
            }
            runCatching { context.startActivity(intent) }
        }) { Text("打开应用详情 / 省电与自启动设置") }
    }
}

@Composable
private fun DiagnosticCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun LabelValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

private fun grantLabel(granted: Boolean) = if (granted) "已授权" else "不可用"

private fun durationLabel(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return when {
        seconds >= 60 -> "${seconds / 60} 分 ${seconds % 60} 秒"
        seconds > 0 -> "${seconds} 秒"
        else -> "${milliseconds} 毫秒"
    }
}
