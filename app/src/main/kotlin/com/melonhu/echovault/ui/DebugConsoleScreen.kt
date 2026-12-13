package com.melonhu.echovault.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
                FilledTonalButton(
                    onClick = onReview,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) { Text("SOS") }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新就绪状态")
                }
            }
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = VaultDimens.ScreenHorizontal),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap),
            contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance)
        ) {
            item {
                GuardianHeroCard(
                    state = state,
                    onToggleGuardian = onToggleGuardian,
                    onReview = onReview
                )
            }
            item {
                CapturePolicyCard(
                    state = state,
                    onToggleSpeakerAntiPollution = onToggleSpeakerAntiPollution,
                    onToggleMinimalNotification = onToggleMinimalNotification,
                    onPreferHotword = onPreferHotword,
                    onToggleStealthMode = onToggleStealthMode
                )
            }
            item {
                RamFlashbackCard(
                    state = state,
                    onDashcam = onDashcam,
                    onFreeze = onFreeze
                )
            }
            item {
                ReadinessChecklist(state, onRequestPermissions, onOpenUsageAccess, navigate)
            }
            item {
                InlineStatusBanner(
                    message = "快捷磁贴：可从系统下拉控制中心编辑并添加「录音守护」磁贴，无需打开应用即可一键启停环境录制。",
                    icon = Icons.Outlined.Info,
                    tone = BadgeTone.Secondary
                )
            }
            item {
                TonalSectionCard(
                    title = "高危隐私清除",
                    subtitle = "永久清除最近 15 分钟内重叠的整条加密片段、收藏、转写，并清空当前全部内存回溯。",
                    icon = Icons.Outlined.Delete,
                    tone = VaultSurfaceTone.Error
                ) {
                    Button(
                        onClick = onShred,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.guardian_notification_shred))
                    }
                }
            }
            item {
                OutlinedButton(
                    onClick = { developer = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.developer_tools))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuardianHeroCard(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onReview: () -> Unit
) {
    val active = state.serviceRunning
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val pulse = if (active) {
        rememberInfiniteTransition(label = "guardianPulse").animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
            label = "ring"
        ).value
    } else 0.35f

    TonalSectionCard(
        tone = VaultSurfaceTone.Primary,
        shape = MaterialTheme.shapes.extraLarge,
        contentPadding = VaultDimens.HeroPadding,
        contentSpacing = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(44.dp)) {
                    drawCircle(color = primaryColor.copy(alpha = if (active) 0.24f * pulse else 0.10f), radius = size.minDimension / 2f)
                    drawCircle(color = primaryColor.copy(alpha = if (active) 0.42f else 0.18f), radius = size.minDimension * 0.34f)
                }
                Icon(
                    imageVector = Icons.Outlined.GraphicEq,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = onPrimaryContainer
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.guardian_overview),
                    style = MaterialTheme.typography.titleMedium,
                    color = onPrimaryContainer
                )
                StatusBadge(
                    label = guardianStatusLabel(state),
                    tone = if (active) BadgeTone.Success else BadgeTone.Neutral
                )
            }
            Switch(
                checked = state.serviceRunning || state.guardianArmed,
                onCheckedChange = onToggleGuardian,
                enabled = state.pid > 0,
                modifier = Modifier.semantics { contentDescription = "录音守护" }
            )
        }

        if (state.pid <= 0) {
            InlineStatusBanner(
                message = "正在连接独立的 :guardian 音频守护进程…",
                icon = Icons.Outlined.Info,
                tone = BadgeTone.Warning
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusBadge(
                label = if (state.dozeExempt) "电池优化已豁免" else "电池优化受限",
                tone = if (state.dozeExempt) BadgeTone.Success else BadgeTone.Warning
            )
            StatusBadge(
                label = if (state.backgroundRestricted) "后台运行已受限" else "后台运行正常",
                tone = if (state.backgroundRestricted) BadgeTone.Error else BadgeTone.Success
            )
            if (state.littleCoresPinned == true) {
                StatusBadge("小核调度已绑定", tone = BadgeTone.Secondary)
            }
            if (state.voipActive) {
                StatusBadge("VoIP 通话接入中", tone = BadgeTone.Tertiary)
            }
            StatusBadge(
                label = if (state.pid > 0) "PID ${state.pid}" else "守护离线",
                tone = BadgeTone.Neutral
            )
        }

        if (state.lastExitSummary != "暂无异常终止记录") {
            InlineStatusBanner(
                message = "守护历史退出：${state.lastExitSummary}",
                icon = Icons.Outlined.Info,
                tone = BadgeTone.Warning
            )
        }

        HorizontalDivider(color = onPrimaryContainer.copy(alpha = 0.16f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "应急求助与五连按缓冲",
                    style = MaterialTheme.typography.labelLarge,
                    color = onPrimaryContainer
                )
                StatusBadge(
                    label = if (state.sosEnabled) "五连按与两分钟缓冲：已开启" else "五连按与两分钟缓冲：未开启",
                    tone = if (state.sosEnabled) BadgeTone.Success else BadgeTone.Neutral
                )
            }
            OutlinedButton(
                onClick = onReview,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = onPrimaryContainer),
                border = BorderStroke(1.dp, onPrimaryContainer.copy(alpha = 0.36f)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) { Text("SOS 配置") }
        }
    }
}

@Composable
private fun CapturePolicyCard(
    state: DiagnosticsUiState,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onToggleMinimalNotification: (Boolean) -> Unit,
    onPreferHotword: (Boolean) -> Unit,
    onToggleStealthMode: (Boolean) -> Unit
) {
    val disconnectedBlocker = if (state.pid <= 0) "正在连接录音守护进程" else null
    val hotwordEnabled = state.pid > 0 && (state.preferHotword || (!state.stealthMode && !state.minimalNotification))
    val hotwordBlocker = when {
        state.pid <= 0 -> "正在连接录音守护进程"
        !state.preferHotword && (state.stealthMode || state.minimalNotification) ->
            "需先关闭「低打扰通知」和「隐藏自身麦克风绿点」才可启用"
        !state.privileges.systemInstall ->
            "当前为普通安装，缺少特权时将自动回退普通麦克风"
        else -> null
    }

    TonalSectionCard(
        title = "采集与隐私策略",
        subtitle = "所有开关均通过 Binder 实时同步至独立 :guardian 进程并持久化至 DE 配置区。",
        icon = Icons.Outlined.Settings
    ) {
        SettingSwitchRow(
            title = "外放时暂停录音",
            subtitle = "扬声器外放媒体时自动防污染退避；接入耳机或允许列表会议应用时豁免",
            checked = state.speakerAntiPollutionEnabled,
            onCheckedChange = onToggleSpeakerAntiPollution,
            switchContentDescription = "外放时暂停录音"
        )
        VaultDivider()
        SettingSwitchRow(
            title = "低打扰通知（折叠到底部）",
            subtitle = "切换至最低优先级静默渠道：无角标、无提示音、不振动",
            blockerReason = disconnectedBlocker,
            checked = state.minimalNotification,
            onCheckedChange = onToggleMinimalNotification,
            switchContentDescription = "低打扰通知",
            enabled = state.pid > 0
        )
        VaultDivider()
        SettingSwitchRow(
            title = "隐藏自身麦克风绿点（LSPosed）",
            subtitle = "仅隐藏 EchoVault 自身录音指示点，绝不影响第三方应用或相机/定位指示",
            blockerReason = disconnectedBlocker,
            checked = state.stealthMode,
            onCheckedChange = onToggleStealthMode,
            switchContentDescription = "隐藏自身麦克风绿点",
            enabled = state.pid > 0
        )
        VaultDivider()
        SettingSwitchRow(
            title = "优先尝试 HOTWORD 麦克风",
            subtitle = "需系统特权授权且关闭低打扰与隐身绿点；硬件不支持时自动回退",
            blockerReason = hotwordBlocker,
            checked = state.preferHotword,
            onCheckedChange = onPreferHotword,
            switchContentDescription = "优先尝试 HOTWORD",
            enabled = hotwordEnabled
        )
    }
}

@Composable
private fun RamFlashbackCard(
    state: DiagnosticsUiState,
    onDashcam: (Boolean) -> Unit,
    onFreeze: () -> Unit
) {
    val ramBlocker = when {
        state.pid <= 0 -> "正在连接录音守护进程"
        state.serviceRunning -> "需先暂停上方「录音守护」后才可切换仅用内存模式"
        else -> null
    }
    TonalSectionCard(
        title = stringResource(R.string.ram_mode),
        subtitle = "不在磁盘连续落盘，仅在内存中循环保留最近最多 30 分钟（约 5.5 MiB）压缩音频，按需一键封存。",
        icon = Icons.Outlined.Memory,
        badge = {
            StatusBadge(
                label = if (state.ramActive) "回溯运行中" else if (state.dashcam) "已启用待启动" else "未启用",
                tone = if (state.ramActive) BadgeTone.Success else BadgeTone.Neutral
            )
        }
    ) {
        SettingSwitchRow(
            title = "仅用内存 · 最多 30 分钟",
            subtitle = "开启后需通过下方按钮或双按音量减（特权模块）主动导出至加密库",
            blockerReason = ramBlocker,
            checked = state.dashcam,
            onCheckedChange = onDashcam,
            switchContentDescription = "仅用内存",
            enabled = state.pid > 0 && !state.serviceRunning
        )
        FilledTonalButton(
            onClick = onFreeze,
            enabled = state.ramActive,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (state.ramActive) "立即保存当前内存回溯录音" else "启动内存回溯后可保存",
                style = MaterialTheme.typography.labelLarge.tabular()
            )
        }
    }
}

private fun guardianStatusLabel(state: DiagnosticsUiState): String = when {
    state.serviceRunning -> modeLabel(state.activeMode)
    state.guardianArmed && !state.privileges.recordAudioGranted -> "已启用，缺少麦克风权限"
    state.guardianArmed -> "已启用，等待守护恢复"
    else -> modeLabel(state.activeMode)
}

private fun modeLabel(mode: CaptureSourceMode): String = when (mode) {
    CaptureSourceMode.IDLE -> "空闲待机"
    CaptureSourceMode.PRIVACY_MUTED -> "隐私区域 · 已暂停环境录音"
    CaptureSourceMode.AMBIENT_GUARDIAN -> "正在录制环境音"
    CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED -> "外放防污染 · 已暂停"
    CaptureSourceMode.EXTERNAL_APP_BACKOFF -> "其他应用占用麦克风 · 已退避"
    CaptureSourceMode.VOIP_BYPASS -> "VoIP 通话接入中（环境麦已退避）"
    CaptureSourceMode.CELLULAR_VOICE_CALL -> "蜂窝通话录音中"
}
