package com.melonhu.echovault.sos

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.ipc.EchoBridgeProvider
import com.melonhu.echovault.ui.theme.EchoVaultTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SosActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        SosCoordinator.attach(this)
        SosCoordinator.review.value = false
        setContent { EchoVaultTheme { Surface { Review() } } }
    }

    override fun onStop() {
        if (!isChangingConfigurations) SosCoordinator.recording.value = false
        super.onStop()
    }

    @Composable
    private fun Review() {
        val scope = rememberCoroutineScope()
        var enabled by remember { mutableStateOf(false) }
        var online by remember { mutableStateOf(true) }
        var message by remember { mutableStateOf("我需要帮助，请尽快联系我。") }
        var contact by remember { mutableStateOf("") }
        var sms by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        val running by EchoRuntimeCoordinator.serviceRunning.collectAsStateWithLifecycle()
        val available by SosCoordinator.available.collectAsStateWithLifecycle()
        val recording by SosCoordinator.recording.collectAsStateWithLifecycle()
        val queued by SosCoordinator.queued.collectAsStateWithLifecycle()
        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) scope.launch {
                val location = withContext(Dispatchers.IO) { runCatching { SosContextCollector.location(this@SosActivity) }.getOrNull() }
                if (location == null) error = "没有近期位置" else message += "\n$location"
            }
        }
        val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                enabled = EchoBridgeProvider.sosPreferences(this@SosActivity).getBoolean("enabled", false)
                online = SosContextCollector.online(this@SosActivity)
            }
        }
        Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("求助确认", style = MaterialTheme.typography.headlineMedium)
            Text("尚未发送。紧急情况请直接拨打当地急救电话。")
            OutlinedTextField(message, { message = it }, label = { Text("分享内容") }, modifier = Modifier.fillMaxWidth())
            Row {
                TextButton({ permissions.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }) { Text("添加粗略位置") }
                TextButton({
                    scope.launch {
                        val excerpt = withContext(Dispatchers.IO) {
                            runCatching { SosContextCollector.excerpt(this@SosActivity) }.getOrDefault("")
                        }
                        if (excerpt.isBlank()) error = "没有可用转写" else message += "\n$excerpt"
                    }
                }) { Text("添加最近 50 字") }
            }
            Row {
                Text("五连按提示与两分钟音频缓冲", Modifier.weight(1f))
                Switch(enabled, { value ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            EchoBridgeProvider.sosPreferences(this@SosActivity).edit().putBoolean("enabled", value).commit()
                        }
                        enabled = value
                    }
                    if (value && android.os.Build.VERSION.SDK_INT >= 33) {
                        notices.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }, enabled = !running)
            }
            Text("关闭 Guardian 后可修改。按键需特权模块。开启 Guardian 后才能缓冲，退出本页停止追加音频。")
            if (available) {
                OutlinedButton({
                    if (recording) SosCoordinator.recording.value = false else SosCoordinator.begin()
                }) { Text(if (recording) "停止追加音频" else "保存前 2 分钟并追加最多 3 分钟") }
            }
            Text("已保存 ${queued.size} 段。取消分享不会删除本地录音。")
            Button({
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                }
                startActivity(Intent.createChooser(send, "选择联系人"))
            }) { Text("确认分享文字") }
            if (queued.isNotEmpty() && !recording) {
                OutlinedButton({
                    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "audio/ogg"
                        putExtra(Intent.EXTRA_TEXT, message)
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, SosShareProvider.issue(queued))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, "分享可播放的录音"))
                }) { Text("确认分享文字和 ${queued.size} 段录音") }
            }
            if (!online) {
                Row {
                    Checkbox(sms, { sms = it })
                    Text("离线时使用短信草稿")
                }
                if (sms) {
                    OutlinedTextField(contact, { contact = it }, label = { Text("可信号码") })
                    TextButton({
                        val draft = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact, null))
                            .putExtra("sms_body", message)
                        runCatching { startActivity(draft) }.onFailure { error = "无法打开短信应用" }
                    }, enabled = SosSmsFallback.allowed(online, sms, contact)) { Text("确认打开短信草稿") }
                }
            }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            TextButton({ finish() }) { Text("取消并返回") }
        }
    }
}
