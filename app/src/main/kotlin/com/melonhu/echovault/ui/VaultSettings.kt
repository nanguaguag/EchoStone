package com.melonhu.echovault.ui

import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.R
import com.melonhu.echovault.core.sync.ColdConfig
import com.melonhu.echovault.core.sync.Destination
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultSettings(onOpenSos: () -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val scope = rememberCoroutineScope()
    var phrase by remember { mutableStateOf("") }
    var generated by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var boundBase by remember { mutableStateOf("") }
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
            region = r
        }.onFailure { custodyStatus = "无法读取本地加密库配置" to BadgeTone.Error }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VaultDimens.ScreenHorizontal)
            .padding(top = 12.dp, bottom = VaultDimens.BottomNavClearance),
        verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.vault_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                "零知识硬件加密、访问门禁、冷归档密钥托管与通话/声纹隐私边界。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Zone 1: Physical Access Protection, Disguise, SOS & Argon2id Duress PIN
        SecurityAndDisguisePanel(context, gate, onOpenSos)

        // Zone 2: Cold Archive Key Custody (BIP-39 + Offline QR + Tier 2 Biometric Escrow)
        TonalSectionCard(
            title = "冷归档密钥托管（BIP-39）",
            subtitle = "端到端 X25519 + ChaCha20-Poly1305 零知识归档，支持离线 24 词与 Tier 2 硬件生物识别托管。",
            icon = Icons.Outlined.Lock,
            badge = {
                StatusBadge(
                    label = when (enrolled) {
                        true -> "公钥已托管"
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
            }
        ) {
            if (enrolled == true) {
                InlineStatusBanner(
                    message = "接收公钥已安全保存。请离线妥善保管 24 个恢复词与附加口令（丢失后无法找回）。",
                    icon = Icons.Outlined.Check,
                    tone = BadgeTone.Success
                )
                EscrowButton(null)
            }
            if (enrolled == false) {
                InlineStatusBanner(
                    message = "请在无旁人注视的环境中抄写或离线扫码保存 24 词，切勿截屏上传云盘。也可直接输入已有恢复词。",
                    icon = Icons.Outlined.Info,
                    tone = BadgeTone.Warning
                )
                if (generated.isEmpty()) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                generated = withContext(Dispatchers.IO) {
                                    runCatching {
                                        ColdKeyCustody(StorageTierManager.create(context), context).generate().joinToString(" ")
                                    }.getOrDefault("")
                                }
                                if (generated.isEmpty()) custodyStatus = "生成 24 词恢复密钥失败" to BadgeTone.Error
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
                                Text(if (showQr) "隐藏离线备份二维码" else "显示离线备份二维码")
                            }
                            if (showQr) OfflineQrPreview(generated)
                        }
                    }
                }
                Secret("按顺序输入 24 词（空格分隔）", phrase) { phrase = it }
                Secret("附加口令（可选，请与 24 词分开保管）", pass) { pass = it }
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
                                custodyStatus = "已验证 24 词恢复密钥并安全保存公钥" to BadgeTone.Success
                            } else {
                                custodyStatus = "校验失败：请检查 24 个词的拼写、顺序与附加口令" to BadgeTone.Error
                            }
                        }
                    },
                    enabled = !busy && phrase.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("我已完成离线备份，保存公钥") }
            }
            custodyStatus?.let { (msg, tone) ->
                InlineStatusBanner(
                    message = msg,
                    icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                    tone = tone
                )
            }
        }

        // Zone 3: Remote Encrypted Cold Archive (S3 / WebDAV) with ColdConfig.base immutability lock
        TonalSectionCard(
            title = "远端加密冷备（S3 / WebDAV）",
            subtitle = "仅在夜间充电 + 熄屏 + 非计费 Wi-Fi 下上传密文归档；超过 30 天的本地录音仅在远端校验通过后回收。",
            icon = Icons.Outlined.CloudDone,
            badge = {
                StatusBadge(
                    label = when {
                        enrolled != true -> "需先托管公钥"
                        boundBase.isNotEmpty() -> "已绑定地址（不可变更）"
                        else -> "未配置远端"
                    },
                    icon = if (boundBase.isNotEmpty()) Icons.Outlined.Lock else null,
                    tone = when {
                        enrolled != true -> BadgeTone.Neutral
                        boundBase.isNotEmpty() -> BadgeTone.Success
                        else -> BadgeTone.Warning
                    }
                )
            }
        ) {
            if (enrolled != true) {
                InlineStatusBanner(
                    message = "请先在上方完成 BIP-39 冷归档公钥托管，再配置 S3 或 WebDAV 远端密文仓库。",
                    icon = Icons.Outlined.Info,
                    tone = BadgeTone.Neutral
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
                    label = { Text(if (baseLocked) "已绑定归档地址（不可变更）" else "HTTPS 地址（末尾不含斜杠）") },
                    supportingText = {
                        Text(
                            when {
                                baseLocked -> "已绑定仓库地址不可修改，防止分片元数据失配；更新凭据时重新填写下方账号与密钥即可。"
                                baseInvalid -> "必须以 https:// 开头，禁止明文 HTTP 地址"
                                else -> "仅支持 HTTPS，绑定后地址将被锁定以保护冷归档一致性"
                            }
                        )
                    },
                    shape = MaterialTheme.shapes.medium,
                    singleLine = true
                )
                OutlinedTextField(
                    value = region,
                    onValueChange = { region = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("S3 区域（如 us-east-1），WebDAV 请留空") },
                    shape = MaterialTheme.shapes.medium,
                    singleLine = true
                )
                Secret("用户名或 S3 Access Key ID", user) { user = it }
                Secret(
                    label = "密码或 S3 Secret Access Key",
                    value = secret,
                    supportingText = if (baseLocked) "出于安全策略不回显已保存密码；更新配置时请重新输入" else null
                ) { secret = it }
                Button(
                    onClick = {
                        busy = true
                        val targetBase = (if (baseLocked) boundBase else base).trim()
                        val fields = listOf(targetBase, user, secret, region.trim())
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
                                base = targetBase
                                remoteStatus = "冷备配置已加密保存，将在夜间符合电量与网络条件时自动同步" to BadgeTone.Success
                            } else {
                                remoteStatus = "保存失败：请检查 HTTPS 地址格式、凭据及是否与已绑定地址一致" to BadgeTone.Error
                            }
                            secret = ""
                            user = ""
                            busy = false
                        }
                    },
                    enabled = !busy && (if (baseLocked) boundBase else base).trim().startsWith("https://") &&
                        user.isNotBlank() && secret.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (baseLocked) "更新远端冷备凭据" else "保存并启用远端冷备") }
                remoteStatus?.let { (msg, tone) ->
                    InlineStatusBanner(
                        message = msg,
                        icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                        tone = tone
                    )
                }
            }
        }

        // Zone 4: VoIP Hook Whitelist (LSPosed) with real save feedback
        VoipHookPanel(context)

        // Zone 5: Authorized Voiceprints & Nightly Passerby Redaction (CAM++)
        VoiceSettings(context)
    }
}

@Composable
private fun SecurityAndDisguisePanel(context: Context, gate: AppLockGate?, onOpenSos: () -> Unit) {
    val scope = rememberCoroutineScope()
    var disguised by remember { mutableStateOf(false) }
    var disguiseStatus by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var pinConfigured by remember { mutableStateOf(false) }
    var normalPin by remember { mutableStateOf("") }
    var duressPin by remember { mutableStateOf("") }
    var pinStatus by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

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
        title = "物理访问防护 · 锁屏、伪装与胁迫销毁",
        subtitle = "切入后台自动锁定，支持系统诊断桌面伪装与独立 Argon2id 胁迫销毁口令。",
        icon = Icons.Outlined.Lock,
        badge = {
            StatusBadge(
                label = if (pinConfigured) "已设双口令" else "仅生物识别",
                tone = if (pinConfigured) BadgeTone.Success else BadgeTone.Neutral
            )
        }
    ) {
        if (gate != null) {
            SettingSwitchRow(
                title = "前台生物识别 / 口令应用锁",
                subtitle = "应用退至后台后再次打开需通过生物识别或口令验证",
                checked = gate.enabled,
                onCheckedChange = { gate.authenticate(true) },
                switchContentDescription = "前台生物识别 / 口令应用锁"
            )
            VaultDivider()
        }
        SettingSwitchRow(
            title = "桌面图标伪装（系统诊断）",
            subtitle = "通过系统 activity-alias 切换桌面入口名称与图标，启动器刷新需数秒",
            checked = disguised,
            onCheckedChange = { target ->
                scope.launch(Dispatchers.IO) {
                    val ok = runCatching { LauncherDisguiseManager.setDisguised(context, target) }.isSuccess
                    withContext(Dispatchers.Main) {
                        if (ok) {
                            disguised = target
                            disguiseStatus = (if (target) "已切换桌面入口为「系统诊断」" else "已恢复默认桌面入口") to BadgeTone.Success
                        } else {
                            disguiseStatus = "无法切换桌面伪装状态" to BadgeTone.Error
                        }
                    }
                }
            },
            switchContentDescription = "桌面图标伪装"
        )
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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("SOS 应急求助与五连按缓冲", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "配置电源键五连按快捷提示、两分钟音频缓冲与离线短信草稿",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.size(8.dp))
            FilledTonalButton(
                onClick = onOpenSos,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) { Text("配置 SOS") }
        }
        VaultDivider()
        Text(
            if (pinConfigured) "双口令已启用：锁屏输入胁迫口令将立即停止守护、销毁本地密钥与加密索引并进入空白伪装页。"
            else "配置正常解锁口令与独立胁迫销毁口令（均为 4–12 位数字且必须不同）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = normalPin,
            onValueChange = { if (it.length <= 12 && it.all(Char::isDigit)) normalPin = it },
            label = { Text("正常访问口令 (4–12 位数字)") },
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
                { Text("胁迫销毁口令必须与正常访问口令不同") }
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
                                pinStatus = "双口令已通过 Argon2id 加盐安全保存" to BadgeTone.Success
                                gate?.refreshPinState()
                            } else {
                                pinStatus = "保存失败：请确保均为 4–12 位数字且互不相同" to BadgeTone.Error
                            }
                        }
                    }
                },
                enabled = normalPin.length >= 4 && duressPin.length >= 4 && normalPin != duressPin,
                modifier = Modifier.weight(1f)
            ) { Text("保存双口令") }
            if (pinConfigured) {
                OutlinedButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            DuressWipeManager(StorageTierManager.create(context)).clearPins()
                            withContext(Dispatchers.Main) {
                                pinConfigured = false
                                pinStatus = "已清除访问与胁迫口令" to BadgeTone.Warning
                                gate?.refreshPinState()
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("清除口令") }
            }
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
private fun VoipHookPanel(context: Context) {
    val scope = rememberCoroutineScope()
    val supported = listOf(
        "com.tencent.mm" to "微信 (WeChat)",
        "com.tencent.mobileqq" to "QQ",
        "org.telegram.messenger" to "Telegram",
        "com.whatsapp" to "WhatsApp"
    )
    var enabled by remember { mutableStateOf(emptySet<String>()) }
    var connected by remember { mutableStateOf<Boolean?>(null) }
    var saving by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { GuardianControlClient(context).call { it.voipHookPackages.toSet() } }.getOrNull()
        }
        connected = loaded != null
        enabled = loaded.orEmpty()
    }

    TonalSectionCard(
        title = "VoIP 通话接入白名单（LSPosed）",
        subtitle = "仅对勾选且在 LSPosed 作用域内启用的应用开放 UID 校验音频管道，通话时自动接管环境麦。",
        icon = Icons.Outlined.Settings,
        badge = {
            StatusBadge(
                label = when (connected) {
                    true -> "已勾选 ${enabled.size} / ${supported.size}"
                    false -> "守护未连接"
                    null -> "连接中…"
                },
                tone = when (connected) {
                    true -> if (enabled.isNotEmpty()) BadgeTone.Success else BadgeTone.Neutral
                    false -> BadgeTone.Warning
                    null -> BadgeTone.Neutral
                }
            )
        }
    ) {
        if (connected == false) {
            InlineStatusBanner(
                message = "当前无法连接 :guardian 守护进程，白名单开关暂不可修改。",
                icon = Icons.Outlined.Info,
                tone = BadgeTone.Warning
            )
        }
        supported.forEachIndexed { idx, (pkg, label) ->
            if (idx > 0) VaultDivider()
            SettingSwitchRow(
                title = label,
                subtitle = pkg,
                checked = pkg in enabled,
                onCheckedChange = { checked ->
                    val previous = enabled
                    val next = if (checked) enabled + pkg else enabled - pkg
                    enabled = next
                    saving = true
                    scope.launch(Dispatchers.IO) {
                        val ok = runCatching {
                            GuardianControlClient(context).call { it.setVoipHookPackages(next.toTypedArray()) } != null
                        }.getOrDefault(false)
                        withContext(Dispatchers.Main) {
                            saving = false
                            connected = ok
                            if (ok) {
                                feedback = "已保存 VoIP 白名单（当前启用 ${next.size} 款应用）" to BadgeTone.Success
                            } else {
                                enabled = previous
                                feedback = "保存失败：无法写入 :guardian 守护进程，已恢复原状态" to BadgeTone.Error
                            }
                        }
                    }
                },
                switchContentDescription = "VoIP 白名单 $label",
                enabled = connected == true && !saving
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

@Composable
private fun VoiceSettings(context: Context) {
    val scope = rememberCoroutineScope()
    var redact by remember { mutableStateOf(false) }
    var confirmRedact by remember { mutableStateOf(false) }
    var only by remember { mutableStateOf(false) }
    var labels by remember { mutableStateOf(emptyList<String>()) }
    var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

    suspend fun update(remove: String? = null, known: Boolean? = null, scrub: Boolean? = null, note: String? = null) {
        runCatching {
            val result = withContext(Dispatchers.IO) {
                val storage = StorageTierManager.create(context)
                storage.requireCeAvailable()
                val prefs = context.getSharedPreferences("speaker", 0)
                SqlcipherSegmentStore(context, storage).use { db ->
                    if (remove != null) db.speakers.remove(remove)
                    if (known != null) check(prefs.edit().putBoolean("knownOnly", known).commit())
                    val names = db.speakers.list().map { it.label }
                    if (scrub != null || names.isEmpty()) {
                        check(prefs.edit().putBoolean("redactUnenrolledAudio", scrub == true && names.isNotEmpty()).commit())
                    }
                    Triple(prefs.getBoolean("knownOnly", false), names, prefs.getBoolean("redactUnenrolledAudio", false))
                }
            }
            only = result.first
            labels = result.second
            redact = result.third
            if (note != null) feedback = note to BadgeTone.Success
        }.onFailure { feedback = "无法更新声纹与脱敏设置" to BadgeTone.Error }
    }

    LaunchedEffect(Unit) { update() }

    TonalSectionCard(
        title = "授权声纹与夜间脱敏（CAM++）",
        subtitle = "在收藏录音详情页登记单人授权声纹。删除声纹不会清除历史文字。",
        icon = Icons.Outlined.GraphicEq,
        badge = {
            StatusBadge(
                label = "${labels.size} 个声纹",
                tone = if (labels.isNotEmpty()) BadgeTone.Primary else BadgeTone.Neutral
            )
        }
    ) {
        SettingSwitchRow(
            title = "仅转写已登记声音",
            subtitle = "开启后夜间 ASR 将跳过未匹配授权声纹的新语音窗口",
            blockerReason = if (labels.isEmpty() && !only) "需先在收藏录音中登记至少 1 个授权声纹" else null,
            checked = only,
            onCheckedChange = { target ->
                scope.launch {
                    update(
                        known = target,
                        note = if (target) "已开启仅转写已登记声音" else "已关闭仅转写过滤"
                    )
                }
            },
            switchContentDescription = "仅转写已登记声音",
            enabled = only || labels.isNotEmpty()
        )
        VaultDivider()
        SettingSwitchRow(
            title = "夜间自动抹除未登记路人原声",
            subtitle = "高危不可逆：按 4 秒窗口对未识别原声静音重写（收藏、证据与已冷归档豁免）",
            blockerReason = if (labels.isEmpty()) "需先登记至少 1 个授权声纹才可开启原声抹除" else null,
            checked = redact,
            onCheckedChange = {
                if (it) confirmRedact = true
                else scope.launch { update(scrub = false, note = "已关闭夜间未登记原声抹除") }
            },
            switchContentDescription = "夜间自动抹除未登记路人原声",
            enabled = labels.isNotEmpty()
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
                            scope.launch { update(scrub = true, note = "已开启夜间自动抹除未登记路人原声") }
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
        if (labels.isNotEmpty()) {
            VaultDivider()
            Text("已登记声纹列表", style = MaterialTheme.typography.titleSmall)
            labels.forEach { label ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            scope.launch {
                                update(
                                    remove = label,
                                    known = if (labels.size == 1) false else null,
                                    note = "已删除声纹「$label」"
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            }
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
            title = { Text("解锁本次冷归档播放") },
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
    DisposableEffect(Unit) { onDispose { signal?.cancel() } }
    fun authenticate(words: List<String>, password: String) {
        val current = CancellationSignal()
        signal = current
        scope.launch {
            runCatching {
                val (custody, cipher) = withContext(Dispatchers.IO) {
                    val keys = ColdKeyCustody(StorageTierManager.create(context), context)
                    keys to keys.prepareEscrow(vm == null)
                }
                val prompt = BiometricPrompt.Builder(activity).setTitle("验证身份以使用冷归档密钥")
                    .setNegativeButton("取消", activity.mainExecutor) { _, _ -> signal = null }.build()
                prompt.authenticate(
                    BiometricPrompt.CryptoObject(cipher),
                    current,
                    activity.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationError(code: Int, error: CharSequence) {
                            signal = null
                            message = "生物识别验证未完成" to BadgeTone.Warning
                        }
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (current.isCanceled || result.cryptoObject?.cipher !== cipher) return
                            signal = null
                            if (vm != null) vm.biometricPlay(cipher)
                            else scope.launch {
                                message = withContext(Dispatchers.IO) {
                                    runCatching { custody.finishEnrollment(cipher, words, password) }
                                        .fold(
                                            { "已启用 Tier 2 硬件生物识别托管" to BadgeTone.Success },
                                            { "无法启用：请核对 24 个恢复词与附加口令" to BadgeTone.Error }
                                        )
                                }
                            }
                        }
                    }
                )
            }.onFailure { signal = null; message = "硬件密钥不可用，请使用 24 词恢复" to BadgeTone.Warning }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { if (vm == null) show = true else authenticate(emptyList(), "") },
            enabled = signal == null,
            modifier = if (vm == null) Modifier.fillMaxWidth() else Modifier
        ) { Text(if (vm == null) "启用本机生物识别解锁 (Tier 2)" else "生物识别播放") }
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
