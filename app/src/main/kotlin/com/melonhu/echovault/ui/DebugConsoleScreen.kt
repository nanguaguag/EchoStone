package com.melonhu.echovault.ui

import android.text.format.Formatter
import androidx.compose.ui.res.stringResource
import com.melonhu.echovault.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val segmentDate = DateTimeFormatter.ofPattern("MM 月 dd 日 HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebugConsoleScreen(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onToggleMinimalNotification: (Boolean) -> Unit,
    onPreferHotword: (Boolean) -> Unit,
    onToggleStealthMode: (Boolean) -> Unit,
    onRunNativeSmoke: () -> Unit,
    onRunRamFreeze: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onReview: () -> Unit,
    onDashcam: (Boolean) -> Unit,
    onFreeze: () -> Unit,
    onShred: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            windowInsets = WindowInsets(0),
            actions = {
                TextButton(onReview) { Text("SOS") }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新诊断")
                }
            }
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            item {
                CaptureControls(
                    state,
                    onToggleGuardian,
                    onToggleSpeakerAntiPollution,
                    onToggleMinimalNotification,
                    onPreferHotword, onToggleStealthMode
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("仅用内存 · 最多 30 分钟", Modifier.weight(1f))
                            Switch(state.dashcam, onDashcam, enabled = state.pid > 0 && !state.serviceRunning)
                        }
                        Text("停止录音守护后可切换模式。保存会写入当前内存中的录音。",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onFreeze, enabled = state.ramActive) {
                            Text("保存内存录音")
                        }
                        TextButton(onClick = onShred) {
                            Text("永久删除最近 15 分钟")
                        }
                    }
                }
            }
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
private fun CaptureControls(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onToggleMinimalNotification: (Boolean) -> Unit,
    onPreferHotword: (Boolean) -> Unit,
    onToggleStealthMode: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("录音守护", style = MaterialTheme.typography.titleMedium)
                    Text(guardianStatusLabel(state), style = MaterialTheme.typography.headlineSmall)
                }
                Switch(
                    checked = state.serviceRunning || state.guardianArmed,
                    onCheckedChange = onToggleGuardian,
                    enabled = state.pid > 0,
                    modifier = Modifier.semantics { contentDescription = "录音守护" }
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("外放时暂停录音", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = state.speakerAntiPollutionEnabled,
                    onCheckedChange = onToggleSpeakerAntiPollution,
                    modifier = Modifier.semantics { contentDescription = "外放时暂停录音" }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("低打扰通知（折叠到底部）", style = MaterialTheme.typography.bodyMedium)
                    Text("IMPORTANCE_MIN · 无角标、静音、不震动", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.minimalNotification,
                    onCheckedChange = onToggleMinimalNotification,
                    enabled = state.pid > 0,
                    modifier = Modifier.semantics { contentDescription = "低打扰通知" }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("隐藏自身麦克风绿点（LSPosed）", style = MaterialTheme.typography.bodyMedium)
                    Text("仅隐藏 EchoVault 自身录音绿点，不影响第三方应用", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.stealthMode,
                    onCheckedChange = onToggleStealthMode,
                    enabled = state.pid > 0,
                    modifier = Modifier.semantics { contentDescription = "隐藏自身麦克风绿点" }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("优先尝试 HOTWORD 麦克风", style = MaterialTheme.typography.bodyMedium)
                    Text("需特权授权，关闭极简通知和隐身。不可用时自动回退。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(state.preferHotword, onPreferHotword, enabled = state.pid > 0 &&
                    (state.preferHotword || !state.stealthMode && !state.minimalNotification))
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
        ) { Text("测试 Opus 写入") }
        FilledTonalButton(
            onClick = onRamFreeze,
            enabled = !state.nativeCheckRunning,
            modifier = Modifier.fillMaxWidth()
        ) { Text("测试内存回溯") }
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

private fun guardianStatusLabel(state: DiagnosticsUiState): String = when {
    state.serviceRunning -> modeLabel(state.activeMode)
    state.guardianArmed && !state.privileges.recordAudioGranted -> "已启用，需麦克风权限"
    state.guardianArmed -> "已启用，服务已停止"
    else -> modeLabel(state.activeMode)
}

private fun modeLabel(mode: CaptureSourceMode): String = when (mode) {
    CaptureSourceMode.IDLE -> "空闲"
    CaptureSourceMode.PRIVACY_MUTED -> "隐私区域，暂停环境录音"
    CaptureSourceMode.AMBIENT_GUARDIAN -> "正在录制环境音"
    CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED -> "外放期间已暂停"
    CaptureSourceMode.EXTERNAL_APP_BACKOFF -> "其他应用正在使用麦克风"
    CaptureSourceMode.VOIP_BYPASS -> "VoIP 通话接入中（环境麦已退避）"
    CaptureSourceMode.CELLULAR_VOICE_CALL -> "蜂窝通话中"
}
