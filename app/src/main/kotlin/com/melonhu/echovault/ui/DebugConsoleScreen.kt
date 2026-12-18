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

internal fun freezeStatusMessage(durationMs: Long): Pair<String, BadgeTone> = when {
    durationMs > 0L -> {
        val sec = (durationMs / 1000L).coerceAtLeast(1L)
        val label = if (sec >= 60L) "${sec / 60} 分 ${sec % 60} 秒" else "${sec} 秒"
        "已保存最近 $label 内存回溯至时间线（加密存储）" to BadgeTone.Success
    }
    durationMs == 0L -> "当前内存回溯缓冲为空，请先录制片刻后再保存" to BadgeTone.Warning
    durationMs == -1L -> "当前未处于活跃内存采集状态，暂无法保存回溯" to BadgeTone.Warning
    else -> "保存内存回溯失败，请重试" to BadgeTone.Error
}

@Composable
internal fun DebugConsoleScreen(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onToggleMinimalNotification: (Boolean) -> Unit,
    onToggleHideNotification: (Boolean) -> Unit = {},
    onPreferHotword: (Boolean) -> Unit,
    onToggleStealthMode: (Boolean) -> Unit,
    navigate: (Int) -> Unit,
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
                        title = "守护进程说明",
                        body = "独立后台进程，自动依据外放、通话、蓝牙与静音区切换采集；可添加下拉快捷磁贴一键启停。"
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
                    subtitle = "不自动落盘，按需手动保存",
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
                    state.freezeEvent?.let { evt ->
                        val (msg, tone) = freezeStatusMessage(evt.durationMs)
                        com.melonhu.echovault.ui.components.InlineStatusBanner(
                            message = msg,
                            tone = tone
                        )
                    }
                }
            }
        }

        item {
            val disconnectedBlocker = if (state.pid <= 0) "正在连接录音守护进程" else null
            val hotwordMutuallyExcluded = state.stealthMode || state.minimalNotification || state.hideNotification
            val hotwordEnabled = state.pid > 0 &&
                (state.preferHotword || (!hotwordMutuallyExcluded && state.privileges.notificationsGranted))
            val hotwordBlocker = when {
                state.pid <= 0 -> "正在连接录音守护进程"
                hotwordMutuallyExcluded && state.preferHotword ->
                    "低打扰、隐藏通知或隐身已开启，当前使用标准麦"
                hotwordMutuallyExcluded ->
                    "需先关闭低打扰、隐藏通知和隐身绿点"
                !state.privileges.notificationsGranted ->
                    "需开启通知权限（当前用标准麦）"
                !state.privileges.systemInstall ->
                    "缺少系统特权时自动回退标准麦"
                else -> null
            }
            val hotwordReciprocalHint = if (state.preferHotword) {
                "与 HOTWORD 互斥，开启将关闭它"
            } else null
            TonalSectionCard(
                title = "采集与防打扰",
                icon = Icons.Outlined.Settings,
                action = {
                    HelpInfoButton(
                        title = "防打扰与免唤醒麦",
                        body = "「低打扰」静音折叠通知；「隐藏守护通知」借助 LSPosed 不显示常驻通知；「隐身绿点」仅隐藏本应用指示点；「HOTWORD」更省电，需通知权限与系统特权且互斥前三项。"
                    )
                }
            ) {
                SettingSwitchRow(
                    title = "外放时自动暂停录音",
                    subtitle = "外放避让，戴耳机豁免",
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
                    title = "隐藏守护通知",
                    subtitle = "不显示常驻通知栏图标与卡片 (LSPosed)",
                    blockerReason = when {
                        disconnectedBlocker != null -> disconnectedBlocker
                        state.bridgeApiVersion == null -> "需在 LSPosed 启用「系统框架」作用域"
                        else -> hotwordReciprocalHint
                    },
                    checked = state.hideNotification,
                    onCheckedChange = onToggleHideNotification,
                    switchContentDescription = "隐藏守护通知",
                    enabled = state.pid > 0 && (state.hideNotification || state.bridgeApiVersion != null)
                )
                VaultDivider()
                SettingSwitchRow(
                    title = "隐藏自身麦克风绿点",
                    subtitle = "仅隐藏本应用指示点 (LSPosed)",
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
                    message = "未安装 Silero 过滤模型 (2.2 MB)，建议下载以减少杂音误切片。",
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
                subtitle = "蓝牙优先、课表、静音区与地图",
                icon = Icons.Outlined.LocationOn,
                action = {
                    OutlinedButton(
                        onClick = onOpenSceneRules,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) { Text("管理规则") }
                }
            ) {
                Text(
                    "可在控制中心添加「录音守护」快捷磁贴。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            TonalSectionCard(
                title = "抹除最近 15 分钟",
                subtitle = "永久清除近 15 分钟记录与内存回溯",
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
