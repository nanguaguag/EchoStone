package com.melonhu.echovault.sos

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.ipc.GuardianSnapshot
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.LauncherDisguiseManager
import com.melonhu.echovault.ui.StopLockSuppressor
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.KeyValueRow
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.AppearancePrefs
import com.melonhu.echovault.ui.theme.EchoVaultTheme
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SosActivity : ComponentActivity() {
    private val client by lazy { GuardianControlClient(this) }
    private var session: Job? = null
    private val stopSuppressor = StopLockSuppressor()
    private var relockPending = false
    private var screenOffRegistered = false
    private var checkingSecurity by mutableStateOf(false)

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                stopSuppressor.notifyScreenOff()
                relockPending = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        relockPending = savedInstanceState?.getBoolean("relockPending") ?: false
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenOffRegistered = true
        }
        enableEdgeToEdge()
        lifecycleScope.launch {
            if (DuressWipeManager.isDuressTripped() ||
                withContext(Dispatchers.IO) { DuressWipeManager.isDuressDecoyActive(applicationContext) }
            ) {
                finish()
                return@launch
            }
            client.call { it.clearSosReview() }
        }
        setContent {
            val appearance by AppearancePrefs.observe(applicationContext).collectAsStateWithLifecycle()
            EchoVaultTheme(appearance = appearance) {
                if (checkingSecurity) {
                    Box(Modifier.fillMaxSize())
                } else {
                    Review()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val deviceLocked = getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
        val externalRelock = stopSuppressor.evaluateRelockOnResume(deviceLocked)
        if (!relockPending && !externalRelock && !DuressWipeManager.isDuressTripped()) return
        relockPending = false
        checkingSecurity = true
        lifecycleScope.launch {
            val mustClose = withContext(Dispatchers.IO) {
                if (DuressWipeManager.isDuressTripped() || DuressWipeManager.isDuressDecoyActive(applicationContext)) {
                    return@withContext true
                }
                val disguised = runCatching { LauncherDisguiseManager.isDisguised(applicationContext) }.getOrDefault(true)
                val lockEnabled = runCatching {
                    StorageTierManager.create(applicationContext).requireCeAvailable()
                    getSharedPreferences("vault_lock", 0).getBoolean("enabled", false)
                }.getOrDefault(true) // Fail closed when CE is unavailable.
                disguised || lockEnabled
            }
            if (mustClose) {
                finish()
            } else {
                checkingSecurity = false
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("relockPending", relockPending)
    }

    override fun onStop() {
        session?.cancel()
        if (!isChangingConfigurations) {
            if (!stopSuppressor.consumeOnStop()) {
                relockPending = true
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (screenOffRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffRegistered = false
        }
        super.onDestroy()
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    @Composable
    private fun Review() {
        val scope = rememberCoroutineScope()
        val state by remember { client.snapshots() }.collectAsStateWithLifecycle(GuardianSnapshot())
        val enabled = state.sosEnabled
        var online by remember { mutableStateOf(true) }
        var message by remember { mutableStateOf("我需要帮助，请尽快联系我。") }
        var contact by remember { mutableStateOf("") }
        var sms by remember { mutableStateOf(false) }
        var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
        val recording = state.recording
        val queued = state.queued

        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            stopSuppressor.markSafCallback()
            if (granted) {
                scope.launch {
                    val location = withContext(Dispatchers.IO) {
                        runCatching { SosContextCollector.location(this@SosActivity) }.getOrNull()
                    }
                    if (location == null) {
                        feedback = "当前未获取到近期粗略位置" to BadgeTone.Warning
                    } else {
                        message += "\n$location"
                        feedback = "已附加近期粗略位置" to BadgeTone.Success
                    }
                }
            } else {
                feedback = "未授予粗略位置权限" to BadgeTone.Warning
            }
        }
        val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            stopSuppressor.markSafCallback()
        }

        LaunchedEffect(Unit) {
            online = withContext(Dispatchers.IO) {
                runCatching { SosContextCollector.online(this@SosActivity) }.getOrDefault(false)
            }
        }
        DisposableEffect(Unit) {
            val cm = getSystemService(ConnectivityManager::class.java)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val nowOnline = runCatching { SosContextCollector.online(this@SosActivity) }.getOrDefault(false)
                    runOnUiThread { online = nowOnline }
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    val nowOnline = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    runOnUiThread { online = nowOnline }
                }

                override fun onLost(network: Network) {
                    val nowOnline = runCatching { SosContextCollector.online(this@SosActivity) }.getOrDefault(false)
                    runOnUiThread { online = nowOnline }
                }
            }
            val registered = runCatching { cm?.registerDefaultNetworkCallback(callback); cm != null }.getOrDefault(false)
            onDispose {
                if (registered) runCatching { cm?.unregisterNetworkCallback(callback) }
            }
        }

        val sosSwitchBlocker = when {
            state.pid == 0 -> "正在连接录音守护进程，请稍候"
            state.running -> "需先在控制台暂停录音守护后才可修改"
            else -> null
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("求助确认") },
                    navigationIcon = {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        StatusBadge(
                            label = when {
                                recording -> "追加缓冲中"
                                enabled -> "缓冲已启用"
                                else -> "缓冲未启用"
                            },
                            icon = Icons.Outlined.GraphicEq,
                            tone = when {
                                recording -> BadgeTone.Error
                                enabled -> BadgeTone.Success
                                else -> BadgeTone.Neutral
                            },
                            modifier = Modifier.padding(end = VaultDimens.ScreenHorizontal)
                        )
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
            ) {
                InlineStatusBanner(
                    message = "尚未发送任何内容。如遇紧急危险，请直接拨打当地急救或报警电话。",
                    icon = Icons.Outlined.Info,
                    tone = BadgeTone.Warning
                )

                feedback?.let { (text, tone) ->
                    InlineStatusBanner(
                        message = text,
                        icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                        tone = tone
                    )
                }

                TonalSectionCard(
                    title = "求助内容与快捷上下文",
                    subtitle = "仅在点击下方分享按钮后由系统面板发出",
                    icon = Icons.AutoMirrored.Outlined.Article
                ) {
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        label = { Text("分享内容") },
                        supportingText = {
                            Text(
                                "当前 ${message.length} 字",
                                style = MaterialTheme.typography.labelSmall.tabular()
                            )
                        },
                        minLines = 3,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AssistChip(
                            onClick = {
                                stopSuppressor.suppress(isSaf = true)
                                runCatching {
                                    permissions.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                }.onFailure { stopSuppressor.clear() }
                            },
                            label = { Text("添加粗略位置") },
                            leadingIcon = { Icon(Icons.Outlined.LocationOn, null, Modifier.size(16.dp)) }
                        )
                        AssistChip(
                            onClick = {
                                scope.launch {
                                    val excerpt = withContext(Dispatchers.IO) {
                                        runCatching { SosContextCollector.excerpt(this@SosActivity) }.getOrDefault("")
                                    }
                                    if (excerpt.isBlank()) {
                                        feedback = "当前没有可用的近期转写片段" to BadgeTone.Warning
                                    } else {
                                        message += "\n$excerpt"
                                        feedback = "已附加最近 50 字转写摘要" to BadgeTone.Success
                                    }
                                }
                            },
                            label = { Text("添加最近 50 字") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Article, null, Modifier.size(16.dp)) }
                        )
                    }
                }

                TonalSectionCard(
                    title = "两分钟缓冲与五连按开关",
                    subtitle = "五连按需 Xposed 模块；退出本页即停追加",
                    icon = Icons.Outlined.GraphicEq
                ) {
                    SettingSwitchRow(
                        title = "五连按提示与两分钟音频缓冲",
                        subtitle = "在内存中维持最近 120 秒加密音频环",
                        blockerReason = sosSwitchBlocker,
                        checked = enabled,
                        onCheckedChange = { value ->
                            scope.launch {
                                val ok = client.call { it.setSosEnabled(value) } == true
                                feedback = if (ok) {
                                    (if (value) "已启用五连按应急与两分钟音频缓冲" else "已关闭五连按应急与两分钟音频缓冲") to BadgeTone.Success
                                } else {
                                    "无法更新求助设置，请确认已停止录音守护" to BadgeTone.Error
                                }
                            }
                            if (value && Build.VERSION.SDK_INT >= 33) {
                                stopSuppressor.suppress(isSaf = true)
                                runCatching {
                                    notices.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }.onFailure { stopSuppressor.clear() }
                            }
                        },
                        switchContentDescription = "五连按提示与两分钟音频缓冲",
                        enabled = state.pid != 0 && !state.running
                    )
                    VaultDivider()
                    KeyValueRow(
                        label = "两分钟环形缓冲状态",
                        value = if (state.available) "已就绪" else "未就绪"
                    )
                    KeyValueRow(
                        label = "已本地排队片段",
                        value = "${queued.size} 段"
                    )
                    if (state.available) {
                        if (recording) {
                            Button(
                                onClick = { session?.cancel() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("停止追加音频")
                            }
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    if (session?.isActive != true) {
                                        session = lifecycleScope.launch { client.holdSosSession() }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.PlayCircle, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("保存前 2 分钟并追加最多 3 分钟")
                            }
                        }
                    }
                }

                TonalSectionCard(
                    title = "发送求助信息",
                    icon = Icons.Outlined.Share,
                    badge = {
                        StatusBadge(
                            label = if (online) "网络在线" else "当前离线",
                            tone = if (online) BadgeTone.Success else BadgeTone.Warning
                        )
                    }
                ) {
                    Button(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, message)
                            }
                            stopSuppressor.suppress(isSaf = false)
                            runCatching { startActivity(Intent.createChooser(send, "选择联系人")) }
                                .onFailure { stopSuppressor.clear() }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("确认分享文字")
                    }
                    if (queued.isNotEmpty() || recording) {
                        FilledTonalButton(
                            onClick = {
                                val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = "audio/ogg"
                                    putExtra(Intent.EXTRA_TEXT, message)
                                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, SosShareProvider.issue(queued))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                stopSuppressor.suppress(isSaf = false)
                                runCatching { startActivity(Intent.createChooser(send, "分享可播放的录音")) }
                                    .onFailure { stopSuppressor.clear() }
                            },
                            enabled = queued.isNotEmpty() && !recording,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.GraphicEq, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(
                                if (recording) "停止追加后即可分享 ${queued.size} 段录音"
                                else "确认分享文字和 ${queued.size} 段录音"
                            )
                        }
                    }
                    if (!online) {
                        VaultDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = sms, onCheckedChange = { sms = it })
                            Text("离线时使用短信草稿", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (sms) {
                            OutlinedTextField(
                                value = contact,
                                onValueChange = { contact = it },
                                label = { Text("可信号码") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Phone,
                                    imeAction = ImeAction.Done
                                ),
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(
                                onClick = {
                                    val draft = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact, null))
                                        .putExtra("sms_body", message)
                                    stopSuppressor.suppress(isSaf = false)
                                    runCatching { startActivity(draft) }
                                        .onFailure {
                                            stopSuppressor.clear()
                                            feedback = "无法打开系统短信应用" to BadgeTone.Error
                                        }
                                },
                                enabled = SosSmsFallback.allowed(online, sms, contact),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("确认打开短信草稿")
                            }
                        }
                    }
                }

                TextButton(
                    onClick = { finish() },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("取消并返回")
                }
                Spacer(Modifier.size(VaultDimens.BottomNavClearance))
            }
        }
    }
}
