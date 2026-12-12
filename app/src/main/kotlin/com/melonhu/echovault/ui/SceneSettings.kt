package com.melonhu.echovault.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.melonhu.echovault.audio.SceneAutomationEngine
import com.melonhu.echovault.audio.SceneRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SceneSettings() {
    var visible by remember { mutableStateOf(false) }
    IconButton({ visible = true }) { Icon(Icons.Outlined.Settings, "录音场景") }
    if (!visible) return
    val context = LocalContext.current.applicationContext
    val engine = remember { SceneAutomationEngine(context) }
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<SceneRules?>(null) }
    var privacy by remember { mutableStateOf("") }
    var classroom by remember { mutableStateOf("") }
    var accessory by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        rules = withContext(Dispatchers.IO) { runCatching { engine.load() }.getOrNull() }
        error = rules == null
    }
    val current = rules
    AlertDialog(onDismissRequest = { visible = false }, title = { Text("录音场景") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (error) Text("无法读写场景配置", color = MaterialTheme.colorScheme.error)
                if (current != null) {
                    Option("优先使用蓝牙麦克风", current.bluetooth) { rules = current.copy(bluetooth = it) }
                    Option("会议与夜间自动调节", current.automatic) { rules = current.copy(automatic = it) }
                    Option("日常省电模式", current.economy) { rules = current.copy(economy = it) }
                    Text("名称只保存摘要，留空保留现有规则。设置隐私网络后，无法识别网络时也会暂停环境录音。")
                    OutlinedTextField(privacy, { privacy = it }, label = { Text("隐私 Wi-Fi") }, singleLine = true)
                    OutlinedTextField(classroom, { classroom = it }, label = { Text("课堂 Wi-Fi") }, singleLine = true)
                    OutlinedTextField(accessory, { accessory = it }, label = { Text("课堂蓝牙设备") }, singleLine = true)
                    TextButton({ grant.launch(arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION
                    )) }) { Text("授权系统识别 Wi-Fi") }
                    if (current.privateWifi != null || current.classroomWifi != null || current.classroomDevice != null) {
                        TextButton({
                            rules = current.copy(privateWifi = null, classroomWifi = null, classroomDevice = null)
                        }) { Text("清除已保存的名称规则") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = current != null, onClick = {
                if (current != null) scope.launch {
                    error = withContext(Dispatchers.IO) {
                        runCatching {
                            fun hash(value: String, previous: ByteArray?) =
                                if (value.isBlank()) previous else engine.hash(value)
                            engine.save(current.copy(
                                privateWifi = hash(privacy, current.privateWifi),
                                classroomWifi = hash(classroom, current.classroomWifi),
                                classroomDevice = hash(accessory, current.classroomDevice)
                            ))
                        }.isFailure
                    }
                    if (!error) visible = false
                }
            }) { Text("保存") }
        }, dismissButton = { TextButton({ visible = false }) { Text("取消") } })
}

@Composable
private fun Option(label: String, checked: Boolean, update: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, update)
    }
}
