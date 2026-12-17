package com.melonhu.echovault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.HelpInfoButton
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular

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
    onRefresh: () -> Unit,
    onOpenSceneRules: () -> Unit = {},
    sileroInstalled: Boolean = true
) {
    LaunchedEffect(Unit) { onRefresh() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = VaultDimens.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap),
        contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance)
    ) {
        state.ipcError?.let { err ->
            item {
                com.melonhu.echovault.ui.components.InlineStatusBanner(
                    message = err,
                    tone = BadgeTone.Error
                )
            }
        }
        item {
            TonalSectionCard(
                title = "录音守护与模式",
                subtitle = modeLabel(state.activeMode),
                icon = Icons.Outlined.GraphicEq,
                badge = {
                    StatusBadge(
                        label = if (state.serviceRunning) "运行中" else "待机",
                        tone = if (state.serviceRunning) BadgeTone.Success else BadgeTone.Neutral
                    )
                },
                action = {
                    HelpInfoButton(
                        title = "录音守护与独立进程",
                        body = "录音守护运行在独立后台进程，与主界面隔离。启用后自动根据外放播放、第三方通话、蓝牙设备和隐私静音区切换采集状态；可从系统下拉控制中心添加「录音守护」快捷磁贴一键启停。"
                    )
                }
            ) {
                SettingSwitchRow(
                    title = "24 小时录音守护",
                    subtitle = "自动过滤静音并加密留存 30 天",
                    blockerReason = if (state.pid <= 0) "正在连接录音守护进程" else null,
                    checked = state.serviceRunning || state.guardianArmed,
                    onCheckedChange = onToggleGuardian,
                    switchContentDescription = "录音守护",
                    enabled = state.pid > 0
                )
                VaultDivider()
                val ramBlocker = when {
                    state.pid <= 0 -> "正在连接录音守护进程"
                    state.serviceRunning -> "需先暂停「录音守护」后才可切换"
                    else -> null
                }
                SettingSwitchRow(
                    title = "仅内存 30 分钟回溯模式",
                    subtitle = "不自动落盘，按需手动保存最近 30 分钟",
                    blockerReason = ramBlocker,
                    checked = state.dashcam,
                    onCheckedChange = onDashcam,
                    switchContentDescription = "仅用内存",
                    enabled = state.pid > 0 && !state.serviceRunning
                )
                if (state.dashcam || state.ramActive) {
                    FilledTonalButton(
                        onClick = onFreeze,
                        enabled = state.ramActive,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (state.ramActive) "立即保存当前内存录音" else "开启守护后即可保存内存回溯",
                            style = MaterialTheme.typography.labelLarge.tabular()
                        )
                    }
                }
            }
        }

        item {
            val disconnectedBlocker = if (state.pid <= 0) "正在连接录音守护进程" else null
            val hotwordMutuallyExcluded = state.stealthMode || state.minimalNotification
            val hotwordEnabled = state.pid > 0 &&
                (state.preferHotword || (!hotwordMutuallyExcluded && state.privileges.notificationsGranted))
            val hotwordBlocker = when {
                state.pid <= 0 -> "正在连接录音守护进程"
                hotwordMutuallyExcluded && state.preferHotword ->
                    "已开启「低打扰通知」或「隐藏自身绿点」，与免唤醒麦互斥，当前实际使用标准麦克风"
                hotwordMutuallyExcluded ->
                    "需先关闭「低打扰通知」和「隐藏自身绿点」"
                !state.privileges.notificationsGranted ->
                    "未开启通知权限，无法激活 HOTWORD（当前将使用标准麦克风）"
                !state.privileges.systemInstall ->
                    "缺少系统特权时将自动回退普通麦克风"
                else -> null
            }
            val hotwordReciprocalHint = if (state.preferHotword) {
                "当前已开启「优先使用免唤醒麦 (HOTWORD)」，开启此项将互斥禁用 HOTWORD"
            } else null
            TonalSectionCard(
                title = "采集与防打扰",
                icon = Icons.Outlined.Settings,
                action = {
                    HelpInfoButton(
                        title = "隐身与免唤醒麦说明",
                        body = "「低打扰通知」会将前台常驻通知静音折叠到底部；「隐藏自身绿点」仅针对回响之石自身生效，不影响其他应用；「优先使用免唤醒麦 (HOTWORD)」更省电，但受系统限制需开启通知权限并关闭低打扰与隐身绿点，且依赖特权授权。"
                    )
                }
            ) {
                SettingSwitchRow(
                    title = "外放时自动暂停录音",
                    subtitle = "听音乐或看视频外放时避让，戴耳机自动豁免",
                    blockerReason = disconnectedBlocker,
                    checked = state.speakerAntiPollutionEnabled,
                    onCheckedChange = onToggleSpeakerAntiPollution,
                    switchContentDescription = "外放时暂停录音",
                    enabled = state.pid > 0
                )
                VaultDivider()
                SettingSwitchRow(
                    title = "低打扰通知",
                    subtitle = "折叠到底部，无角标、无声音、不振动",
                    blockerReason = disconnectedBlocker ?: hotwordReciprocalHint,
                    checked = state.minimalNotification,
                    onCheckedChange = onToggleMinimalNotification,
                    switchContentDescription = "低打扰通知",
                    enabled = state.pid > 0
                )
                VaultDivider()
                SettingSwitchRow(
                    title = "隐藏自身麦克风绿点",
                    subtitle = "仅隐藏本应用录音指示点（需 LSPosed）",
                    blockerReason = disconnectedBlocker ?: hotwordReciprocalHint,
                    checked = state.stealthMode,
                    onCheckedChange = onToggleStealthMode,
                    switchContentDescription = "隐藏自身麦克风绿点",
                    enabled = state.pid > 0
                )
                VaultDivider()
                SettingSwitchRow(
                    title = "优先使用免唤醒麦 (HOTWORD)",
                    subtitle = "更省电，硬件不支持时自动回退",
                    blockerReason = hotwordBlocker,
                    checked = state.preferHotword,
                    onCheckedChange = onPreferHotword,
                    switchContentDescription = "优先尝试 HOTWORD",
                    enabled = hotwordEnabled
                )
            }
        }

        if (!sileroInstalled) {
            item {
                com.melonhu.echovault.ui.components.InlineStatusBanner(
                    message = "尚未安装 Silero 人声过滤小模型（2.2 MB），当前仅使用基础音量门限与 WebRTC 过滤；建议前往「AI 模型与同步」下载以减少杂音误切片。",
                    tone = BadgeTone.Warning
                )
                OutlinedButton(
                    onClick = { navigate(3) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                ) { Text("前往下载 Silero 人声过滤模型") }
            }
        }

        item {
            TonalSectionCard(
                title = "场景与静音区",
                subtitle = "蓝牙优先、每周课表、隐私静音区与声音地图。",
                icon = Icons.Outlined.LocationOn,
                action = {
                    OutlinedButton(
                        onClick = onOpenSceneRules,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) { Text("管理规则") }
                }
            ) {
                Text(
                    "可从系统下拉控制中心添加「录音守护」快捷磁贴，一键启停录音。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            TonalSectionCard(
                title = "抹除最近 15 分钟",
                subtitle = "永久清除最近 15 分钟录音、收藏、文字及全部内存回溯。",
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
    }
}

private fun modeLabel(mode: CaptureSourceMode): String = when (mode) {
    CaptureSourceMode.IDLE -> "当前状态：空闲待机"
    CaptureSourceMode.PRIVACY_MUTED -> "当前状态：位于隐私静音区"
    CaptureSourceMode.AMBIENT_GUARDIAN -> "当前状态：正在录制环境音"
    CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED -> "当前状态：外放播放已暂停"
    CaptureSourceMode.EXTERNAL_APP_BACKOFF -> "当前状态：其他应用占用麦克风"
    CaptureSourceMode.VOIP_BYPASS -> "当前状态：网络通话录音中"
    CaptureSourceMode.CELLULAR_VOICE_CALL -> "当前状态：蜂窝通话录音中"
}
