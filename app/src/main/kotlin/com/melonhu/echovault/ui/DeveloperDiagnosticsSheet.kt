package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.R
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.KeyValueRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val segmentDate = DateTimeFormatter.ofPattern("MM 月 dd 日 HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeveloperDiagnosticsSubpage(
    state: DiagnosticsUiState,
    onRunNativeSmoke: () -> Unit,
    onRunRamFreeze: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.developer_tools)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = VaultDimens.ScreenHorizontal,
                end = VaultDimens.ScreenHorizontal,
                top = 8.dp,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            item {
                Text(
                    "实时原生 DSP 帧遥测、存储统计、特权与 MIUI/HyperOS 保活诊断。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { NativeStats(state, onRunNativeSmoke, onRunRamFreeze) }
            item { StorageSummary(state) }
            if (state.vault.recentSegments.isNotEmpty()) {
                item {
                    Text(
                        "最近已索引片段 (${state.vault.recentSegments.size})",
                        style = MaterialTheme.typography.titleMedium.tabular()
                    )
                }
                items(state.vault.recentSegments, key = { it.segmentUuid }) { SegmentCard(it) }
            }
            item { PrivilegeAudit(state, onRequestPermissions, onOpenUsageAccess) }
            if (state.events.isNotEmpty()) {
                item { Text("运行事件流 (${state.events.size})", style = MaterialTheme.typography.titleMedium.tabular()) }
                items(state.events, key = { it.id }) { event ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                event.timestampText,
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "${event.source} · ${event.message}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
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
    val stats = state.nativeMetrics
    TonalSectionCard(
        title = "C++20 DSP 与 Opus 引擎",
        icon = Icons.Outlined.GraphicEq,
        badge = {
            StatusBadge(
                label = if (state.nativeLoaded) "JNI 就绪" else "JNI 待机",
                tone = if (state.nativeLoaded) BadgeTone.Success else BadgeTone.Neutral
            )
        }
    ) {
        KeyValueRow("处理帧数", stats.framesProcessed.toString())
        KeyValueRow("过滤帧数", stats.framesGated.toString())
        KeyValueRow("编码帧数", stats.framesEncoded.toString())
        KeyValueRow("编码大小", Formatter.formatFileSize(context, stats.bytesEncoded))
        KeyValueRow("封存片段", stats.segmentsWritten.toString())
        VaultDivider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = onOpusWrite,
                enabled = !state.nativeCheckRunning,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    stringResource(R.string.check_opus),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(
                onClick = onRamFreeze,
                enabled = !state.nativeCheckRunning,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    stringResource(R.string.check_flashback),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (state.nativeCheckRunning) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在执行本地音频引擎合成探针…", style = MaterialTheme.typography.bodySmall)
        } else {
            state.nativeCheckResult?.let {
                InlineStatusBanner(
                    message = it,
                    icon = Icons.Outlined.Info,
                    tone = if ("通过" in it) BadgeTone.Success else BadgeTone.Error
                )
            }
        }
    }
}

@Composable
private fun StorageSummary(state: DiagnosticsUiState) {
    val context = LocalContext.current
    val vault = state.vault
    val unlocked = state.privileges.storageTier == StorageTier.CE_HOT_VAULT
    TonalSectionCard(
        title = if (unlocked) "CE 加密热库统计" else "DE 设备暂存区统计",
        icon = Icons.Outlined.Lock,
        badge = {
            StatusBadge(
                label = if (unlocked) "CE 已解锁" else "DE 直启暂存",
                tone = if (unlocked) BadgeTone.Success else BadgeTone.Warning
            )
        }
    ) {
        if (vault.available) {
            KeyValueRow("索引片段总数", vault.segments.toString())
            KeyValueRow("音频总占用", Formatter.formatFileSize(context, vault.bytes))
            if (vault.recentSegments.isEmpty()) {
                Text(
                    if (unlocked) "暂无已索引片段" else "解锁后可查看完整 CE 索引",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            InlineStatusBanner("当前无法读取存储统计", icon = Icons.Outlined.Info, tone = BadgeTone.Warning)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentCard(segment: SegmentRecord) {
    val source = sourceDisplayLabel(segment.sourceType)
    val time = segmentDate.format(Instant.ofEpochMilli(segment.startEpochMs))
    TonalSectionCard(
        title = "$source · $time",
        contentPadding = 14.dp,
        contentSpacing = 6.dp
    ) {
        KeyValueRow("时长", durationLabel(segment.durationMs))
        segment.peerDisplayRedacted?.let { KeyValueRow("通话对象（脱敏）", it) }
        segment.foregroundAppPkg?.let { KeyValueRow("前台应用", it) }
        segment.btDeviceName?.let { KeyValueRow("蓝牙设备", it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (segment.wifiSsid != null) StatusBadge("Wi-Fi 已分组", tone = BadgeTone.Secondary)
            if (segment.cellId != null) StatusBadge("基站已分组", tone = BadgeTone.Secondary)
            if (segment.flags and SegmentRecord.FLAG_REDACTED != 0) StatusBadge("已声纹抹除", tone = BadgeTone.Success)
            if (segment.flags and SegmentRecord.FLAG_SLEEP != 0) StatusBadge("睡眠段", tone = BadgeTone.Tertiary)
            if (segment.flags and SegmentRecord.FLAG_RAM_FLASHBACK != 0) StatusBadge("内存转存", tone = BadgeTone.Secondary)
        }
    }
}

@Composable
private fun PrivilegeAudit(state: DiagnosticsUiState, requestPermissions: () -> Unit, usageAccess: () -> Unit) {
    val context = LocalContext.current
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val privileges = state.privileges
    TonalSectionCard(
        title = "权限与 MIUI / HyperOS 保活体检",
        icon = Icons.Outlined.Tune
    ) {
        KeyValueRow("安装类型", if (privileges.systemInstall) "系统特权应用" else "普通应用")
        KeyValueRow("麦克风权限", grantLabel(privileges.recordAudioGranted))
        KeyValueRow("通话音频输出", grantLabel(privileges.captureAudioOutputGranted))
        KeyValueRow("通话控制权限", grantLabel(privileges.controlInCallGranted))
        KeyValueRow("特权开机后台直启", grantLabel(privileges.privilegedBgFgsGranted))
        KeyValueRow("通知权限", grantLabel(privileges.notificationsGranted))
        KeyValueRow("使用情况访问", grantLabel(privileges.usageAccessGranted))
        VaultDivider()
        KeyValueRow("小核调度", when (state.littleCoresPinned) {
            true -> "已绑定"
            false -> "默认调度"
            null -> "空闲"
        })
        KeyValueRow("守护进程 PID", state.pid.takeIf { it > 0 }?.toString() ?: "未连接")
        KeyValueRow("环境麦克风", if (state.mic) "开启" else "关闭")
        KeyValueRow("VoIP 音频接入", if (state.voipActive) "通话接入中" else "待机")
        KeyValueRow("电池优化豁免", if (state.dozeExempt) "已豁免" else "受限（建议豁免）")
        KeyValueRow("后台限制", if (state.backgroundRestricted) "已受限" else "正常")
        KeyValueRow("守护历史退出", state.lastExitSummary)
        KeyValueRow("LSPosed 系统框架", state.bridgeApiVersion?.let { "API $it 已连接" } ?: "等待心跳")
        KeyValueRow("LSPosed 系统界面", if (state.systemUiHookConnected) "已连接" else "等待上报")
        KeyValueRow("VoIP 钩子作用域", if (state.voipHookConnected || state.voipActive) "已连接" else "等待上报")
        InlineStatusBanner(
            message = "MIUI / HyperOS 建议在系统设置中开启「自启动」、关闭「省电策略」并在最近任务下拉锁定。",
            icon = Icons.Outlined.Info,
            tone = BadgeTone.Secondary
        )
        if (!privileges.recordAudioGranted || !privileges.notificationsGranted) {
            FilledTonalButton(onClick = requestPermissions, modifier = Modifier.fillMaxWidth()) {
                Text("申请基础运行权限")
            }
        }
        if (!privileges.usageAccessGranted) {
            OutlinedButton(onClick = usageAccess, modifier = Modifier.fillMaxWidth()) {
                Text("打开使用情况访问设置")
            }
        }
        OutlinedButton(
            onClick = {
                gate?.suppressNextStopLock()
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                runCatching { context.startActivity(intent) }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("打开应用详情 / 省电与自启动设置") }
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
