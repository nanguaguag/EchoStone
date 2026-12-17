package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.R
import com.melonhu.echovault.boot.MagiskModuleExporter
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import kotlinx.coroutines.launch

internal enum class SetupTarget { MODULE, APP, PERMISSION, BATTERY, USAGE, SCOPE, VOIP_SCOPE, VAULT, MODELS }

internal class SetupItem(val label: String, val ready: Boolean?, val target: SetupTarget)

internal fun DiagnosticsUiState.readiness(): List<SetupItem> = with(privileges) {
    val systemHookReady: Boolean? = when {
        lsposed.bound -> lsposed.hasSystemScope
        bridgeApiVersion != null -> bridgeApiVersion > 0
        else -> null
    }
    val systemUiReady: Boolean? = when {
        lsposed.bound -> lsposed.hasSystemUiScope
        systemUiHookConnected -> true
        else -> null
    }
    val voipReady: Boolean? = when {
        lsposed.bound -> lsposed.voipScopedPackages.isNotEmpty()
        voipActive || voipHookConnected -> true
        else -> null
    }
    listOf(
        SetupItem("系统安装与特权授权", systemInstall && captureAudioOutputGranted && privilegedBgFgsGranted,
            SetupTarget.MODULE),
        SetupItem("麦克风和通知", recordAudioGranted && notificationsGranted, SetupTarget.PERMISSION),
        SetupItem("LSPosed · 系统框架", systemHookReady, SetupTarget.SCOPE),
        SetupItem("LSPosed · 系统界面", systemUiReady, SetupTarget.SCOPE),
        SetupItem("VoIP · 通话作用域", voipReady, SetupTarget.VOIP_SCOPE),
        SetupItem("电池优化豁免", dozeExempt, SetupTarget.BATTERY),
        SetupItem("后台运行权限", if (backgroundRestricted) false else backgroundOps, SetupTarget.APP),
        SetupItem("使用情况访问", usageAccessGranted, SetupTarget.USAGE),
        SetupItem("蓝牙连接", bluetooth, SetupTarget.PERMISSION),
        SetupItem("模型文件 $modelFiles / ${ModelManager.assets.size}", modelFiles == ModelManager.assets.size,
            SetupTarget.MODELS)
    )
}

private fun readinessHint(item: SetupItem): String = when {
    item.label.startsWith("LSPosed · 系统界面") -> "通过 LSPosed API 102 实时检测 com.android.systemui 作用域"
    item.label.startsWith("LSPosed · 系统框架") -> "通过 LSPosed API 102 实时检测系统框架（system）作用域"
    item.label.startsWith("VoIP") -> "自动同步 LSPosed 中勾选的应用，无需在应用内重复勾选"
    item.label.startsWith("系统安装") -> "刷入 Magisk/KSU 特权模块后可获开机直启与通话录制"
    item.label.startsWith("模型文件") -> "按文件大小快速计数，完整 SHA-256 校验请进入模型页"
    item.label.startsWith("使用情况") -> "用于区分外放媒体与会议应用（可选授权）"
    else -> ""
}

@Composable
internal fun ReadinessChecklist(
    state: DiagnosticsUiState, permissions: () -> Unit, usage: () -> Unit, navigate: (Int) -> Unit
) {
    val activity = LocalActivity.current as? MainActivity
    val context = LocalContext.current
    val packageName = context.packageName
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var exportingModule by remember { mutableStateOf(false) }
    fun open(intent: Intent) {
        activity?.gate?.suppressNextStopLock()
        runCatching { activity?.startActivity(intent) }.onFailure {
            activity?.gate?.clearSuppressedStopLock()
            message = "此设备未提供对应系统设置页"
        }
    }
    val items = state.readiness()
    val readyCount = items.count { it.ready == true }

    TonalSectionCard(
        title = stringResource(R.string.readiness),
        subtitle = "逐项检测权限、保活、Xposed 作用域与本地模型状态。",
        icon = Icons.Outlined.Tune,
        badge = {
            StatusBadge(
                label = "$readyCount / ${items.size} 已就绪",
                tone = if (readyCount == items.size) BadgeTone.Success else BadgeTone.Primary
            )
        }
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) VaultDivider()
            val hint = readinessHint(item)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.label, style = MaterialTheme.typography.bodyMedium)
                    if (hint.isNotEmpty()) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = {
                        message = ""
                        when (item.target) {
                            SetupTarget.MODULE -> {
                                if (item.ready == true) {
                                    message = "当前已以系统特权模块安装并就绪，无需重复导出刷机包。"
                                } else if (!exportingModule) {
                                    exportingModule = true
                                    message = "正在生成并保存 Magisk/KernelSU 模块至下载目录…"
                                    scope.launch {
                                        val res = MagiskModuleExporter.exportToDownloads(context)
                                        exportingModule = false
                                        message = res.fold(
                                            onSuccess = { name ->
                                                "已保存到「下载 (Downloads)/$name」，请在 Magisk / KernelSU / APatch 中选择刷入并重启设备。"
                                            },
                                            onFailure = { "保存模块失败，请检查存储空间后重试。" }
                                        )
                                    }
                                }
                            }
                            SetupTarget.APP -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null)))
                            SetupTarget.BATTERY -> open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            SetupTarget.PERMISSION -> permissions()
                            SetupTarget.USAGE -> usage()
                            SetupTarget.VAULT -> navigate(2)
                            SetupTarget.MODELS -> navigate(3)
                            SetupTarget.VOIP_SCOPE -> message =
                                "请在下方「网络通话接入作用域」卡片核对已同步的通话应用，或前往 LSPosed 102 为对应通话应用勾选作用域后重启该通话应用。"
                            SetupTarget.SCOPE -> message =
                                "请在 LSPosed 管理器中确认已启用 EchoStone 模块，并勾选「系统框架 (android)」与「系统界面 (com.android.systemui)」作用域后重启。"
                        }
                    },
                    enabled = !(item.target == SetupTarget.MODULE && exportingModule),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    StatusBadge(
                        label = when {
                            item.target == SetupTarget.MODULE && exportingModule -> "导出中…"
                            item.ready == true -> "已就绪"
                            item.target == SetupTarget.MODULE && item.ready == false -> "下载模块"
                            item.ready == false -> "去设置"
                            else -> "待核对"
                        },
                        icon = if (item.ready == true) Icons.Outlined.Check else null,
                        tone = when (item.ready) {
                            true -> BadgeTone.Success
                            false -> BadgeTone.Warning
                            null -> BadgeTone.Neutral
                        }
                    )
                }
            }
        }
        if (message.isNotEmpty()) {
            InlineStatusBanner(message = message, icon = Icons.Outlined.Info, tone = BadgeTone.Primary)
        }
    }
}
