package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.melonhu.echovault.R
import com.melonhu.echovault.core.ai.ModelManager

internal enum class SetupTarget { APP, PERMISSION, BATTERY, USAGE, SCOPE, VAULT, MODELS }

internal class SetupItem(val label: String, val ready: Boolean?, val target: SetupTarget)

internal fun DiagnosticsUiState.readiness(): List<SetupItem> = with(privileges) {
    listOf(
        SetupItem("系统安装与特权授权", systemInstall && captureAudioOutputGranted && privilegedBgFgsGranted,
            SetupTarget.APP),
        SetupItem("麦克风和通知", recordAudioGranted && notificationsGranted, SetupTarget.PERMISSION),
        SetupItem("LSPosed · 系统框架", bridgeApiVersion?.let { it > 0 }, SetupTarget.SCOPE),
        SetupItem("LSPosed · 系统界面", null, SetupTarget.SCOPE),
        SetupItem("VoIP · 通话作用域", true.takeIf { voipActive }, SetupTarget.VAULT),
        SetupItem("电池优化豁免", dozeExempt, SetupTarget.BATTERY),
        SetupItem("后台运行权限", if (backgroundRestricted) false else backgroundOps, SetupTarget.APP),
        SetupItem("使用情况访问", usageAccessGranted, SetupTarget.USAGE),
        SetupItem("蓝牙连接", bluetooth, SetupTarget.PERMISSION),
        SetupItem("模型文件 $modelFiles / ${ModelManager.assets.size}", modelFiles == ModelManager.assets.size,
            SetupTarget.MODELS)
    )
}

@Composable
internal fun ReadinessChecklist(
    state: DiagnosticsUiState, permissions: () -> Unit, usage: () -> Unit, navigate: (Int) -> Unit
) {
    val activity = LocalActivity.current as? MainActivity
    val packageName = LocalContext.current.packageName
    var message by remember { mutableStateOf("") }
    fun open(intent: Intent) {
        activity?.gate?.suppressNextStopLock()
        runCatching { activity?.startActivity(intent) }.onFailure { message = "此设备没有对应设置页" }
    }
    Panel(stringResource(R.string.readiness)) {
        for (item in state.readiness()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(item.label, Modifier.weight(1f))
                TextButton({
                    message = ""
                    when (item.target) {
                        SetupTarget.APP -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", packageName, null)))
                        SetupTarget.BATTERY -> open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        SetupTarget.PERMISSION -> permissions()
                        SetupTarget.USAGE -> usage()
                        SetupTarget.VAULT -> navigate(2)
                        SetupTarget.MODELS -> navigate(3)
                        SetupTarget.SCOPE -> message = "请在 LSPosed 管理器中核对系统框架和系统界面作用域。"
                    }
                }) {
                    Text(when (item.ready) {
                        true -> "已就绪"
                        false -> "去设置"
                        null -> "待核对"
                    })
                }
            }
        }
        Text("模型数量按文件大小统计，完整校验请进入模型页。", style = MaterialTheme.typography.bodySmall)
        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.tertiary)
    }
}
