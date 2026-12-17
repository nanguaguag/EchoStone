package com.melonhu.echovault.ui

import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.core.sync.ColdConfig
import com.melonhu.echovault.core.sync.Destination
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.ipc.LsposedServiceSnapshot
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.HelpInfoButton
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.VaultDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Secret(
    label: String,
    value: String,
    supportingText: String? = null,
    update: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = update,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = supportingText?.let { { Text(it) } },
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true
    )
}

@Composable
private fun OfflineQrPreview(payload: String) {
    val matrix = remember(payload) { runCatching { OfflineQrMatrix.encode(payload) }.getOrNull() } ?: return
    val quiet = 4
    val total = matrix.size + quiet * 2
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = Color.White,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            Modifier.size(220.dp).padding(10.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cell = size.width / total
                for (r in matrix.indices) {
                    for (c in matrix.indices) {
                        if (matrix[r][c]) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset((c + quiet) * cell, (r + quiet) * cell),
                                size = Size(cell + 0.5f, cell + 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VaultSettings(
    onOpenSos: () -> Unit = {},
    sosEnabled: Boolean = false,
    onDisguiseModeChanged: (Boolean) -> Unit = {},
    onOpenVoiceprintManager: () -> Unit = {}
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val scope = rememberCoroutineScope()
    var phrase by remember { mutableStateOf("") }
    var generated by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var boundBase by remember { mutableStateOf("") }
    var boundRegion by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var region by remember { mutableStateOf("") }
    var custodyStatus by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var remoteStatus by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var enrolled by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        phrase = ""
        generated = ""
        showQr = false
        pass = ""
        user = ""
        secret = ""
    }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val storage = StorageTierManager.create(context)
                val custody = ColdKeyCustody(storage, context)
                val exists = try { custody.recipientKey().size == 32 } catch (_: java.io.FileNotFoundException) { false }
                val dest = ColdConfig(storage).load()
                Triple(exists, dest?.base.orEmpty(), dest?.region.orEmpty())
            }
        }
        result.onSuccess { (e, b, r) ->
            enrolled = e
            base = b
            boundBase = b
            boundRegion = r
            region = r
        }.onFailure { custodyStatus = "无法读取本地加密库配置" to BadgeTone.Error }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VaultDimens.ScreenHorizontal)
            .padding(top = 8.dp, bottom = VaultDimens.BottomNavClearance),
        verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
    ) {
        // 1. Access Lock, Disguise, SOS & Duress PIN
        SecurityAndDisguisePanel(context, gate, onOpenSos, sosEnabled, onDisguiseModeChanged)

        // 2. Voiceprints & Passerby Redaction (CAM++)
        VoiceSettings(context, onOpenVoiceprintManager = onOpenVoiceprintManager)

        // 3. Cold Archive Key Custody (BIP-39)
        TonalSectionCard(
            title = "归档恢复密钥 (24 词)",
            subtitle = "用于解密个人云端加密档案，仅保存在你自己手中。",
            icon = Icons.Outlined.Lock,
            badge = {
                StatusBadge(
                    label = when (enrolled) {
                        true -> "已托管"
                        false -> "未初始化"
                        null -> "检查中…"
                    },
                    icon = if (enrolled == true) Icons.Outlined.Check else null,
                    tone = when (enrolled) {
                        true -> BadgeTone.Success
                        false -> BadgeTone.Warning
                        null -> BadgeTone.Neutral
                    }
                )
            },
            action = {
                HelpInfoButton(
                    title = "24 词恢复密钥说明",
                    body = "冷归档采用端到端非对称加密（X25519 + ChaCha20-Poly1305）。设备仅保留加密公钥，24 个英文恢复词与附加口令由你离线保管；如需在本机直接指纹回听，可开启下方 Tier 2 生物识别托管。"
                )
            }
        ) {
            if (enrolled == true) {
                Text(
                    "恢复公钥已就绪，请离线妥善保管你的 24 个恢复词与附加口令。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                EscrowButton(null)
            }
            if (enrolled == false) {
                if (generated.isEmpty()) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                generated = withContext(Dispatchers.IO) {
                                    runCatching {
                                        ColdKeyCustody(StorageTierManager.create(context), context).generate().joinToString(" ")
                                    }.getOrDefault("")
                                }
                                if (generated.isEmpty()) custodyStatus = "生成恢复密钥失败" to BadgeTone.Error
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("生成新的 24 词恢复密钥") }
                } else {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(generated, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = { showQr = !showQr }) {
                                Text(if (showQr) "隐藏离线二维码" else "显示离线备份二维码")
                            }
                            if (showQr) OfflineQrPreview(generated)
                        }
                    }
                }
                Secret("按顺序输入 24 词（空格分隔）", phrase) { phrase = it }
                Secret("附加口令（可选，建议与 24 词分开保管）", pass) { pass = it }
                Button(
                    onClick = {
                        busy = true
                        val values = Triple(phrase, pass, generated)
                        scope.launch {
                            val success = withContext(Dispatchers.IO) {
                                runCatching {
                                    val words = recoveryWords(values.first)
                                    require(values.third.isEmpty() || words.joinToString(" ") == values.third)
                                    ColdKeyCustody(StorageTierManager.create(context), context).enroll(words, values.second)
                                }.isSuccess
                            }
                            busy = false
                            if (success) {
                                generated = ""
                                showQr = false
                                phrase = ""
                                pass = ""
                                enrolled = true
                                custodyStatus = "已验证 24 词并保存公钥" to BadgeTone.Success
                            } else {
                                custodyStatus = "校验失败，请核对 24 个词的拼写与顺序" to BadgeTone.Error
                            }
                        }
                    },
                    enabled = !busy && phrase.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("我已离线备份，保存公钥") }
            }
            custodyStatus?.let { (msg, tone) ->
                InlineStatusBanner(
                    message = msg,
                    icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                    tone = tone
                )
            }
        }

        // 4. Remote Cold Archive (S3 / WebDAV) with bound-base immutability lock
        TonalSectionCard(
            title = "云端加密归档 (S3 / WebDAV)",
            subtitle = "仅上传加密档案，满 30 天验证后释放本机空间。",
            icon = Icons.Outlined.CloudDone,
            badge = {
                StatusBadge(
                    label = when {
                        enrolled != true -> "需先设密钥"
                        boundBase.isNotEmpty() -> "已绑定仓库"
                        else -> "未配置"
                    },
                    icon = if (boundBase.isNotEmpty()) Icons.Outlined.Lock else null,
                    tone = when {
                        enrolled != true -> BadgeTone.Neutral
                        boundBase.isNotEmpty() -> BadgeTone.Success
                        else -> BadgeTone.Warning
                    }
                )
            },
            action = {
                HelpInfoButton(
                    title = "云端归档规则",
                    body = "归档仅在充电、熄屏且连接 Wi-Fi 的夜间自动上传加密后的整日档案。仓库地址一经绑定即锁定不可更改，避免历史分片索引失配；更新访问凭据时直接重填账号和密码即可。"
                )
            }
        ) {
            if (enrolled != true) {
                Text(
                    "先在上方完成 24 词恢复密钥初始化，即可配置个人云端仓库。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val baseLocked = boundBase.isNotEmpty()
                val baseInvalid = !baseLocked && base.isNotBlank() && !base.trim().startsWith("https://")
                OutlinedTextField(
                    value = if (baseLocked) boundBase else base,
                    onValueChange = { if (!baseLocked) base = it },
                    readOnly = baseLocked,
                    enabled = !baseLocked,
                    isError = baseInvalid,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (baseLocked) "仓库地址已锁定" else "HTTPS 地址（末尾不含斜杠）") },
                    supportingText = {
                        Text(
                            when {
                                baseLocked -> "已绑定仓库地址不可修改；更新凭据请直接重填下方账号与密码"
                                baseInvalid -> "必须以 https:// 开头"
                                else -> "支持自建 WebDAV 或兼容 S3 对象存储"
                            }
                        )
                    },
                    shape = MaterialTheme.shapes.medium,
                    singleLine = true
                )
                OutlinedTextField(
                    value = if (baseLocked) boundRegion else region,
                    onValueChange = { if (!baseLocked) region = it },
                    readOnly = baseLocked,
                    enabled = !baseLocked,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (baseLocked) "S3 区域已锁定" else "S3 区域（WebDAV 留空）") },
                    shape = MaterialTheme.shapes.medium,
                    singleLine = true
                )
                Secret("用户名或 Access Key", user) { user = it }
                Secret(
                    label = "密码或 Secret Key",
                    value = secret,
                    supportingText = if (baseLocked) "出于安全考虑不回显原密码" else null
                ) { secret = it }
                Button(
                    onClick = {
                        busy = true
                        val targetBase = (if (baseLocked) boundBase else base).trim()
                        val targetRegion = (if (baseLocked) boundRegion else region).trim()
                        val fields = listOf(targetBase, user, secret, targetRegion)
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching {
                                    ColdConfig(StorageTierManager.create(context)).save(
                                        Destination(fields[0], fields[1], fields[2], fields[3])
                                    )
                                }.isSuccess
                            }
                            if (ok) {
                                boundBase = targetBase
                                boundRegion = fields[3]
                                base = targetBase
                                region = fields[3]
                                remoteStatus = "已加密保存，将在夜间符合条件时自动归档" to BadgeTone.Success
                            } else {
                                remoteStatus = "保存失败，请检查地址与凭据" to BadgeTone.Error
                            }
                            secret = ""
                            user = ""
                            busy = false
                        }
                    },
                    enabled = !busy && (if (baseLocked) boundBase else base).trim().startsWith("https://") &&
                        user.isNotBlank() && secret.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (baseLocked) "更新凭据" else "保存并启用云端归档") }
                remoteStatus?.let { (msg, tone) ->
                    InlineStatusBanner(
                        message = msg,
                        icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                        tone = tone
                    )
                }
            }
        }
    }
}

@Composable
private fun SecurityAndDisguisePanel(
    context: Context,
    gate: AppLockGate?,
    onOpenSos: () -> Unit,
    sosEnabled: Boolean,
    onDisguiseModeChanged: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    var disguised by remember { mutableStateOf(false) }
    var confirmEnableDisguise by remember { mutableStateOf(false) }
    var disguiseStatus by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var pinConfigured by remember { mutableStateOf(false) }
    var normalPin by remember { mutableStateOf("") }
    var duressPin by remember { mutableStateOf("") }
    var pinStatus by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var confirmClearPins by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        normalPin = ""
        duressPin = ""
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            disguised = runCatching { LauncherDisguiseManager.isDisguised(context) }.getOrDefault(false)
            pinConfigured = runCatching {
                DuressWipeManager(StorageTierManager.create(context)).isConfigured()
            }.getOrDefault(false)
        }
    }

    TonalSectionCard(
        title = "门禁、伪装与应急求助",
        subtitle = "切至后台自动锁定，支持桌面伪装与紧急销毁口令。",
        icon = Icons.Outlined.Lock,
        badge = {
            StatusBadge(
                label = if (pinConfigured) "已设双口令" else "基础锁",
                tone = if (pinConfigured) BadgeTone.Success else BadgeTone.Neutral
            )
        },
        action = {
            HelpInfoButton(
                title = "双口令与胁迫销毁说明",
                body = "口令经 Argon2id 加盐哈希保存，不存明文。在锁屏输入「胁迫口令」将立即停止录音、销毁本机密钥与加密数据库，并切入空白「备忘录」页面。"
            )
        }
    ) {
        if (gate != null) {
            var togglePinInput by remember { mutableStateOf("") }
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
                togglePinInput = ""
            }
            SettingSwitchRow(
                title = "应用锁（生物识别 / 口令）",
                subtitle = "切回前台时要求验证身份",
                checked = gate.enabled,
                onCheckedChange = { gate.requestToggle() },
                switchContentDescription = "前台生物识别 / 口令应用锁"
            )
            if (gate.pendingPinToggle) {
                AlertDialog(
                    onDismissRequest = {
                        togglePinInput = ""
                        gate.cancelPinToggle()
                    },
                    title = { Text(if (gate.enabled) "验证口令以关闭应用锁" else "验证口令以开启应用锁") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "当前设备未配置强生物识别，请输入正常解锁口令完成确认。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = togglePinInput,
                                onValueChange = { if (it.length <= 12 && it.all(Char::isDigit)) togglePinInput = it },
                                label = { Text("正常解锁口令") },
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (gate.togglePinError.isNotEmpty()) {
                                InlineStatusBanner(
                                    message = gate.togglePinError,
                                    icon = Icons.Outlined.Info,
                                    tone = BadgeTone.Error
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val candidate = togglePinInput
                                togglePinInput = ""
                                gate.submitTogglePin(candidate)
                            },
                            enabled = !gate.togglePinBusy && togglePinInput.length >= 4
                        ) { Text(if (gate.togglePinBusy) "验证中…" else "确认") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            togglePinInput = ""
                            gate.cancelPinToggle()
                        }) { Text("取消") }
                    }
                )
            }
            if (gate.message.isNotBlank()) {
                InlineStatusBanner(
                    message = gate.message,
                    icon = Icons.Outlined.Info,
                    tone = BadgeTone.Warning
                )
            }
            VaultDivider()
        }
        SettingSwitchRow(
            title = "将应用伪装成「备忘录」",
            subtitle = "桌面图标与名称变为备忘录，打开默认进入备忘录界面（长按右下角「+」返回主应用）",
            checked = disguised,
            onCheckedChange = { target ->
                if (target) {
                    confirmEnableDisguise = true
                } else {
                    scope.launch(Dispatchers.IO) {
                        val ok = runCatching { LauncherDisguiseManager.setDisguised(context, false) }.isSuccess
                        withContext(Dispatchers.Main) {
                            if (ok) {
                                disguised = false
                                onDisguiseModeChanged(false)
                                disguiseStatus = "已恢复默认桌面图标与入口" to BadgeTone.Success
                            } else {
                                disguiseStatus = "无法关闭伪装模式" to BadgeTone.Error
                            }
                        }
                    }
                }
            },
            switchContentDescription = "桌面图标伪装"
        )
        if (confirmEnableDisguise) {
            AlertDialog(
                onDismissRequest = { confirmEnableDisguise = false },
                title = { Text("开启备忘录伪装模式？") },
                text = {
                    Text(
                        "开启后，桌面图标与名称将变为「备忘录」，每次打开应用默认进入真实可用的备忘录界面。\n\n" +
                            "返回主应用入口：长按备忘录右下角的「+」悬浮按钮。\n\n" +
                            "确认后将立即切换进入备忘录模式（系统桌面图标刷新通常需要数秒）。"
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        confirmEnableDisguise = false
                        scope.launch(Dispatchers.IO) {
                            val ok = runCatching { LauncherDisguiseManager.setDisguised(context, true) }.isSuccess
                            withContext(Dispatchers.Main) {
                                if (ok) {
                                    disguised = true
                                    onDisguiseModeChanged(true)
                                } else {
                                    disguiseStatus = "无法切换为备忘录伪装" to BadgeTone.Error
                                }
                            }
                        }
                    }) { Text("我知道了，立即开启") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmEnableDisguise = false }) { Text("取消") }
                }
            )
        }
        disguiseStatus?.let { (msg, tone) ->
            InlineStatusBanner(
                message = msg,
                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = tone
            )
        }
        VaultDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("应急求助 (SOS)", style = MaterialTheme.typography.bodyLarge)
                StatusBadge(
                    label = if (sosEnabled) "五连按与两分钟缓冲：已开启" else "五连按与两分钟缓冲：未开启",
                    tone = if (sosEnabled) BadgeTone.Success else BadgeTone.Neutral
                )
            }
            Spacer(Modifier.size(8.dp))
            FilledTonalButton(
                onClick = onOpenSos,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) { Text("配置") }
        }
        VaultDivider()
        OutlinedTextField(
            value = normalPin,
            onValueChange = { if (it.length <= 12 && it.all(Char::isDigit)) normalPin = it },
            label = { Text("正常解锁口令 (4–12 位数字)") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth()
        )
        val pinsDuplicate = normalPin.length >= 4 && duressPin.length >= 4 && normalPin == duressPin
        OutlinedTextField(
            value = duressPin,
            onValueChange = { if (it.length <= 12 && it.all(Char::isDigit)) duressPin = it },
            label = { Text("胁迫销毁口令 (4–12 位数字)") },
            isError = pinsDuplicate,
            supportingText = if (pinsDuplicate) {
                { Text("胁迫口令必须与正常解锁口令不同") }
            } else null,
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    val n = normalPin
                    val d = duressPin
                    scope.launch(Dispatchers.IO) {
                        val ok = runCatching {
                            DuressWipeManager(StorageTierManager.create(context)).configurePins(n, d)
                        }.isSuccess
                        withContext(Dispatchers.Main) {
                            normalPin = ""
                            duressPin = ""
                            if (ok) {
                                pinConfigured = true
                                pinStatus = "双口令已安全保存" to BadgeTone.Success
                                gate?.refreshPinState()
                            } else {
                                pinStatus = "保存失败：需均为 4–12 位数字且互不相同" to BadgeTone.Error
                            }
                        }
                    }
                },
                enabled = normalPin.length >= 4 && duressPin.length >= 4 && normalPin != duressPin,
                modifier = Modifier.weight(1f)
            ) { Text("保存双口令") }
            if (pinConfigured) {
                OutlinedButton(
                    onClick = { confirmClearPins = true },
                    modifier = Modifier.weight(1f)
                ) { Text("清除口令") }
            }
        }
        if (confirmClearPins) {
            AlertDialog(
                onDismissRequest = { confirmClearPins = false },
                title = { Text("确认清除双口令？") },
                text = { Text("清除后将移除常规与胁迫口令，解锁仅保留生物识别。") },
                confirmButton = {
                    Button(onClick = {
                        confirmClearPins = false
                        scope.launch(Dispatchers.IO) {
                            val cleared = runCatching {
                                DuressWipeManager(StorageTierManager.create(context)).clearPins()
                            }.isSuccess
                            withContext(Dispatchers.Main) {
                                if (cleared) {
                                    pinConfigured = false
                                    pinStatus = "已清除双口令" to BadgeTone.Warning
                                    gate?.refreshPinState()
                                } else {
                                    pinStatus = "清除双口令失败，请重试" to BadgeTone.Error
                                }
                            }
                        }
                    }) { Text("确认清除") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClearPins = false }) { Text("取消") }
                }
            )
        }
        pinStatus?.let { (msg, tone) ->
            InlineStatusBanner(
                message = msg,
                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = tone
            )
        }
    }
}

@Composable
internal fun VoipScopeStatusCard(lsposed: LsposedServiceSnapshot) {
    val voipApps = lsposed.scopedApps.filterNot { it.isSystemTarget }
    TonalSectionCard(
        title = "网络通话接入作用域",
        subtitle = "自动同步 LSPosed 中已勾选的应用，无需在应用内手动勾选白名单。",
        icon = Icons.Outlined.Settings,
        badge = {
            StatusBadge(
                label = when {
                    !lsposed.bound -> "LSPosed 未连接"
                    voipApps.isEmpty() -> "未勾选通话应用"
                    else -> "已自动同步 ${voipApps.size} 款"
                },
                tone = when {
                    !lsposed.bound -> BadgeTone.Warning
                    voipApps.isEmpty() -> BadgeTone.Neutral
                    else -> BadgeTone.Success
                }
            )
        }
    ) {
        if (!lsposed.bound) {
            InlineStatusBanner(
                message = "请在 LSPosed（API 102）中启用本模块并勾选需要接入的通话应用，启用后将自动同步。",
                icon = Icons.Outlined.Info,
                tone = BadgeTone.Warning
            )
        } else if (voipApps.isEmpty()) {
            InlineStatusBanner(
                message = "当前在 LSPosed 中尚未勾选任何通话应用（如微信、QQ、Telegram、WhatsApp 等）。在 LSPosed 勾选后重启目标应用即可生效。",
                icon = Icons.Outlined.Info,
                tone = BadgeTone.Neutral
            )
        } else {
            voipApps.forEachIndexed { idx, app ->
                if (idx > 0) VaultDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(app.displayName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusBadge(
                        label = if (app.running) "运行中" else "已勾选",
                        tone = if (app.running) BadgeTone.Success else BadgeTone.Primary
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceSettings(context: Context, onOpenVoiceprintManager: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var redact by remember { mutableStateOf(false) }
    var confirmRedact by remember { mutableStateOf(false) }
    var only by remember { mutableStateOf(false) }
    var profileCount by remember { mutableStateOf(0) }
    var selfName by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

    suspend fun update(known: Boolean? = null, scrub: Boolean? = null, note: String? = null) {
        runCatching {
            val result = withContext(Dispatchers.IO) {
                val storage = StorageTierManager.create(context)
                storage.requireCeAvailable()
                val prefs = context.getSharedPreferences("speaker", 0)
                SqlcipherSegmentStore(context, storage).use { db ->
                    if (known != null) check(prefs.edit().putBoolean("knownOnly", known).commit())
                    val profiles = db.speakers.list()
                    if (scrub != null || profiles.isEmpty()) {
                        check(prefs.edit().putBoolean("redactUnenrolledAudio", scrub == true && profiles.isNotEmpty()).commit())
                    }
                    arrayOf<Any?>(
                        prefs.getBoolean("knownOnly", false),
                        profiles.size,
                        profiles.firstOrNull { it.self }?.label,
                        prefs.getBoolean("redactUnenrolledAudio", false)
                    )
                }
            }
            only = result[0] as Boolean
            profileCount = result[1] as Int
            selfName = result[2] as String?
            redact = result[3] as Boolean
            if (note != null) feedback = note to BadgeTone.Success
        }.onFailure { feedback = "无法更新声纹设置" to BadgeTone.Error }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { scope.launch { update() } }

    TonalSectionCard(
        title = "声纹与路人脱敏",
        subtitle = "在收藏录音详情页长按时段登记授权声纹，区分说话人。",
        icon = Icons.Outlined.GraphicEq,
        badge = {
            StatusBadge(
                label = "$profileCount 个声纹",
                tone = if (profileCount > 0) BadgeTone.Primary else BadgeTone.Neutral
            )
        }
    ) {
        SettingSwitchRow(
            title = "仅转写已登记声音",
            subtitle = "跳过未登记说话人的新转写",
            blockerReason = if (profileCount == 0 && !only) "需先在收藏录音中登记至少 1 个声纹" else null,
            checked = only,
            onCheckedChange = { target ->
                scope.launch {
                    update(
                        known = target,
                        note = if (target) "已开启仅转写已登记声音" else "已关闭过滤"
                    )
                }
            },
            switchContentDescription = "仅转写已登记声音",
            enabled = only || profileCount > 0
        )
        VaultDivider()
        SettingSwitchRow(
            title = "夜间自动抹除路人原声",
            subtitle = "不可恢复，收藏、存证与已归档片段豁免",
            blockerReason = if (profileCount == 0) "需先登记至少 1 个授权声纹" else null,
            checked = redact,
            onCheckedChange = {
                if (it) confirmRedact = true
                else scope.launch { update(scrub = false, note = "已关闭路人原声抹除") }
            },
            switchContentDescription = "夜间自动抹除未登记路人原声",
            enabled = profileCount > 0
        )
        if (confirmRedact) {
            AlertDialog(
                onDismissRequest = { confirmRedact = false },
                icon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                title = { Text("永久抹除未登记的声音？") },
                text = { Text("包括已有录音。按约四秒分段静音，误判可能抹除本人或漏掉混合声音，且不可恢复。收藏、证据及已归档片段豁免，历史文字保留。") },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmRedact = false
                            scope.launch { update(scrub = true, note = "已开启夜间自动抹除路人原声") }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) { Text("确认开启") }
                },
                dismissButton = { TextButton({ confirmRedact = false }) { Text("取消") } }
            )
        }
        VaultDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onOpenVoiceprintManager)
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("管理声纹", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = when {
                        profileCount == 0 -> "查看声纹管理、绑定录音与本人身份设置"
                        selfName != null -> "已登记 $profileCount 个声纹 · 本人：$selfName"
                        else -> "已登记 $profileCount 个声纹 · 尚未指定「我」"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        feedback?.let { (msg, tone) ->
            InlineStatusBanner(
                message = msg,
                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = tone
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecoveryButton(vm: TimelineViewModel) {
    var show by remember { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilledTonalButton({ show = true }) { Text("用 24 词恢复播放") }
        EscrowButton(vm)
    }
    if (show) {
        var words by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("解锁本次云端归档播放") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Secret("24 个恢复词", words) { words = it }
                    Secret("附加口令（如有）", password) { password = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.recoverAndPlay(recoveryWords(words), password)
                        show = false
                    },
                    enabled = runCatching { recoveryWords(words) }.isSuccess
                ) { Text("解锁并播放") }
            },
            dismissButton = { TextButton({ show = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun EscrowButton(vm: TimelineViewModel?) {
    val activity = LocalActivity.current ?: return
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    var show by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var signal by remember { mutableStateOf<CancellationSignal?>(null) }
    var escrowed by remember { mutableStateOf<Boolean?>(null) }
    var active by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        active = true
        onDispose {
            active = false
            signal?.cancel()
            signal = null
        }
    }
    LaunchedEffect(vm) {
        if (vm == null) {
            escrowed = withContext(Dispatchers.IO) {
                runCatching { ColdKeyCustody(StorageTierManager.create(context), context).isEscrowed() }.getOrDefault(false)
            }
        }
    }
    fun authenticate(words: List<String>, password: String) {
        val current = CancellationSignal()
        signal = current
        scope.launch {
            runCatching {
                val (custody, cipher) = withContext(Dispatchers.IO) {
                    val keys = ColdKeyCustody(StorageTierManager.create(context), context)
                    keys to keys.prepareEscrow(vm == null)
                }
                if (!active || current.isCanceled || signal !== current) {
                    if (signal === current) signal = null
                    return@launch
                }
                val prompt = BiometricPrompt.Builder(activity).setTitle("验证身份以使用归档密钥")
                    .setNegativeButton("取消", activity.mainExecutor) { _, _ ->
                        current.cancel()
                        if (signal === current) signal = null
                    }.build()
                prompt.authenticate(
                    BiometricPrompt.CryptoObject(cipher),
                    current,
                    activity.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationError(code: Int, error: CharSequence) {
                            if (signal === current) signal = null
                            if (!active || current.isCanceled) return
                            message = "生物识别验证未完成" to BadgeTone.Warning
                        }
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (signal === current) signal = null
                            if (!active || current.isCanceled || result.cryptoObject?.cipher !== cipher) return
                            if (vm != null) vm.biometricPlay(cipher)
                            else scope.launch {
                                if (!active || current.isCanceled) return@launch
                                message = withContext(Dispatchers.IO) {
                                    runCatching { custody.finishEnrollment(cipher, words, password) }
                                        .fold(
                                            {
                                                escrowed = true
                                                "已启用本机指纹/面容快速解密" to BadgeTone.Success
                                            },
                                            { "无法启用，请核对 24 个恢复词与附加口令" to BadgeTone.Error }
                                        )
                                }
                            }
                        }
                    }
                )
            }.onFailure {
                if (signal === current) signal = null
                if (active && !current.isCanceled) {
                    message = "硬件密钥不可用，请使用 24 词恢复" to BadgeTone.Warning
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { if (vm == null) show = true else authenticate(emptyList(), "") },
            enabled = signal == null,
            modifier = if (vm == null) Modifier.fillMaxWidth() else Modifier
        ) {
            Text(
                when {
                    vm != null -> "生物识别播放"
                    escrowed == true -> "重新绑定本机生物识别托管 (Tier 2)"
                    else -> "启用本机生物识别解锁 (Tier 2)"
                }
            )
        }
        if (vm == null && escrowed == true) {
            TextButton(
                onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                ColdKeyCustody(StorageTierManager.create(context), context).clearEscrow()
                            }.getOrDefault(false)
                        }
                        if (ok) {
                            escrowed = false
                            message = "已解除生物识别托管，24 词恢复密钥仍完整保留" to BadgeTone.Warning
                        } else {
                            message = "解除托管失败，请重试" to BadgeTone.Error
                        }
                    }
                },
                enabled = signal == null,
                modifier = Modifier.fillMaxWidth()
            ) { Text("解除托管", color = MaterialTheme.colorScheme.error) }
        }
        message?.let { (msg, tone) ->
            InlineStatusBanner(
                message = msg,
                icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                tone = tone
            )
        }
    }
    if (show) {
        var words by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("使用硬件密钥加密保存恢复密钥") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Secret("24 个恢复词", words) { words = it }
                    Secret("附加口令（如有）", pass) { pass = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        authenticate(recoveryWords(words), pass)
                        show = false
                    },
                    enabled = runCatching { recoveryWords(words) }.isSuccess
                ) { Text("验证身份") }
            },
            dismissButton = { TextButton({ show = false }) { Text("取消") } }
        )
    }
}
