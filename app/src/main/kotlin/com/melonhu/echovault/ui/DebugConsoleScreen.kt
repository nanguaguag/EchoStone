package com.melonhu.echovault.ui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.audio.CaptureSourceMode

import androidx.compose.runtime.*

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
    navigate: (Int) -> Unit,
    onReview: () -> Unit,
    onDashcam: (Boolean) -> Unit,
    onFreeze: () -> Unit,
    onShred: () -> Unit,
    onRefresh: () -> Unit
) {
    var developer by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { onRefresh() }
    if (developer) DeveloperDiagnosticsSheet(
        state, onRunNativeSmoke, onRunRamFreeze, onRequestPermissions, onOpenUsageAccess
    ) { developer = false }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.console)) },
            windowInsets = WindowInsets(0),
            actions = {
                TextButton(onReview) { Text("SOS") }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新就绪状态")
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
                    onPreferHotword, onToggleStealthMode, onShred
                )
            }
            item { ReadinessChecklist(state, onRequestPermissions, onOpenUsageAccess, navigate) }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.ram_mode), style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("仅用内存 · 最多 30 分钟", Modifier.weight(1f))
                            Switch(state.dashcam, onDashcam, enabled = state.pid > 0 && !state.serviceRunning,
                                modifier = Modifier.semantics { contentDescription = "仅用内存" })
                        }
                        Text("停止录音守护后可切换模式。保存会写入当前内存中的录音。",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onFreeze, enabled = state.ramActive) {
                            Text("保存内存录音")
                        }
                    }
                }
            }
            item {
                TextButton({ developer = true }) { Text(stringResource(R.string.developer_tools)) }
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
    onToggleStealthMode: (Boolean) -> Unit,
    onShred: () -> Unit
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
                    Text(stringResource(R.string.guardian_overview), style = MaterialTheme.typography.titleMedium)
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary) {
                        Text(guardianStatusLabel(state), Modifier.padding(8.dp), style = MaterialTheme.typography.labelLarge)
                    }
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
                    Text("不显示角标、静音、不振动", style = MaterialTheme.typography.bodySmall)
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
                    (state.preferHotword || !state.stealthMode && !state.minimalNotification),
                    modifier = Modifier.semantics { contentDescription = "优先尝试 HOTWORD" })
            }
            TextButton(onShred) {
                Text(stringResource(R.string.guardian_notification_shred), color = MaterialTheme.colorScheme.error)
            }
        }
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
