package com.melonhu.echovault.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.core.app.ActivityCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.boot.MagiskModuleExporter
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.KeyValueRow
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object OnboardingPrefs {
    private const val PREF_NAME = "onboarding_prefs"
    private const val KEY_COMPLETED = "completed"
    private const val KEY_PERM_PROMPTED = "perm_prompted"

    suspend fun isCompleted(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_COMPLETED, false)
        }.getOrDefault(false)
    }

    suspend fun markCompleted(context: Context, completed: Boolean = true) = withContext(Dispatchers.IO) {
        runCatching {
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_COMPLETED, completed)
                .commit()
        }
    }

    fun isPermissionPrompted(context: Context): Boolean = runCatching {
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PERM_PROMPTED, false)
    }.getOrDefault(false)

    fun markPermissionPromptedSync(context: Context) {
        runCatching {
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PERM_PROMPTED, true)
                .apply()
        }
    }
}

@Composable
internal fun OnboardingFlow(
    diagnostics: DiagnosticsUiState,
    actions: GuardianActions,
    timelineVm: TimelineViewModel,
    permissionResultTick: Int = 0,
    onComplete: (ramMode: Boolean, startGuardian: Boolean) -> Unit
) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? MainActivity
    val timelineState by timelineVm.state.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var ramModeChoice by rememberSaveable { mutableStateOf(diagnostics.dashcam) }
    var ramModeUserTouched by rememberSaveable { mutableStateOf(false) }
    var chainSenseAfterTokens by rememberSaveable { mutableStateOf(false) }
    var allowCellularOnce by rememberSaveable { mutableStateOf(false) }
    var permPrompted by rememberSaveable { mutableStateOf(OnboardingPrefs.isPermissionPrompted(context)) }

    BackHandler(enabled = step > 0) {
        step--
    }

    LaunchedEffect(permissionResultTick) {
        if (permissionResultTick > 0 || OnboardingPrefs.isPermissionPrompted(context)) {
            permPrompted = OnboardingPrefs.isPermissionPrompted(context)
        }
    }

    LaunchedEffect(Unit) {
        actions.onRefresh()
        timelineVm.refreshModelPresence()
    }
    LaunchedEffect(diagnostics.pid, diagnostics.dashcam) {
        if (!ramModeUserTouched && diagnostics.pid > 0) {
            ramModeChoice = diagnostics.dashcam
        }
    }
    val tokensReady = timelineState.models[ModelManager.tokens.name] == true
    val tokensRunning = timelineState.downloads[ModelManager.tokens.name]?.running == true
    val senseReadyGlobal = timelineState.models[ModelManager.sense.name] == true
    val senseRunning = timelineState.downloads[ModelManager.sense.name]?.running == true
    LaunchedEffect(chainSenseAfterTokens, tokensReady, tokensRunning, senseReadyGlobal, senseRunning) {
        if (chainSenseAfterTokens && tokensReady && !tokensRunning) {
            chainSenseAfterTokens = false
            if (!senseReadyGlobal && !senseRunning) {
                val wifiOnly = !allowCellularOnce && timelineState.wifiOnlyDownload
                timelineVm.download(ModelManager.sense, wifiOnly)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        actions.onRefresh()
        permPrompted = OnboardingPrefs.isPermissionPrompted(context)
    }

    val isPrivilegedUser = diagnostics.privileges.systemInstall || diagnostics.bridgeApiVersion != null

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 16.dp)
        ) {
            // Top progress dots + Skip action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    repeat(6) { idx ->
                        val active = idx == step
                        val passed = idx < step
                        Box(
                            modifier = Modifier
                                .size(width = if (active) 22.dp else 8.dp, height = 8.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        active -> MaterialTheme.colorScheme.primary
                                        passed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    }
                                )
                        )
                    }
                }
                TextButton(onClick = { onComplete(ramModeChoice, false) }) { Text("跳过") }
            }

            diagnostics.ipcError?.let { err ->
                InlineStatusBanner(
                    message = err,
                    icon = Icons.Outlined.Info,
                    tone = BadgeTone.Error,
                    onDismiss = actions.onDismissIpcError,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            // Step content
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = { slideFadeSpec(forward = targetState >= initialState) },
                    label = "onboardingStep"
                ) { current ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        when (current) {
                            0 -> StepWelcome()
                            1 -> StepMagiskModule(
                                diagnostics = diagnostics,
                                onRefresh = actions.onRefresh
                            )
                            2 -> StepPermissions(
                                diagnostics = diagnostics,
                                permPrompted = permPrompted,
                                onRequestPermissions = actions.onRequestPermissions,
                                onOpenAppSettings = {
                                    activity?.gate?.suppressNextStopLock()
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null)
                                            )
                                        )
                                    }.onFailure { activity?.gate?.clearSuppressedStopLock() }
                                },
                                onOpenBattery = {
                                    activity?.gate?.suppressNextStopLock()
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                    }.onFailure { activity?.gate?.clearSuppressedStopLock() }
                                }
                            )
                            3 -> StepModeChoice(
                                diagnostics = diagnostics,
                                ramMode = ramModeChoice,
                                onSelectRamMode = { chosen ->
                                    ramModeUserTouched = true
                                    ramModeChoice = chosen
                                },
                                onToggleSpeaker = actions.onToggleSpeakerAntiPollution
                            )
                            4 -> StepAdvancedAndModel(
                                isPrivilegedUser = isPrivilegedUser,
                                diagnostics = diagnostics,
                                timelineState = timelineState,
                                onToggleStealth = actions.onToggleStealthMode,
                                onDownloadSenseVoice = { allowCellular ->
                                    allowCellularOnce = allowCellular
                                    val wifiOnly = !allowCellular && timelineState.wifiOnlyDownload
                                    if (timelineState.models[ModelManager.tokens.name] != true) {
                                        chainSenseAfterTokens = true
                                        timelineVm.download(ModelManager.tokens, wifiOnly)
                                    } else {
                                        chainSenseAfterTokens = false
                                        timelineVm.download(ModelManager.sense, wifiOnly)
                                    }
                                },
                                onPauseDownload = {
                                    chainSenseAfterTokens = false
                                    allowCellularOnce = false
                                    timelineVm.pauseDownload()
                                }
                            )
                            else -> StepReadySummary(
                                diagnostics = diagnostics,
                                ramMode = ramModeChoice,
                                senseReady = timelineState.models[ModelManager.sense.name] == true &&
                                    timelineState.models[ModelManager.tokens.name] == true
                            )
                        }
                    }
                }
            }

            // Bottom navigation buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { step-- },
                        modifier = Modifier.weight(1f)
                    ) { Text("上一步") }
                }
                when (step) {
                    0 -> Button(
                        onClick = { step = 1 },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("开始 1 分钟配置") }

                    in 1..4 -> Button(
                        onClick = { step++ },
                        modifier = Modifier.weight(if (step > 0) 1.5f else 1f)
                    ) { Text("下一步") }

                    else -> Column(
                        modifier = Modifier.weight(1.5f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onComplete(ramModeChoice, true) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("开启守护并进入") }
                        TextButton(
                            onClick = { onComplete(ramModeChoice, false) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("先逛逛，稍后再开") }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepMagiskModule(
    diagnostics: DiagnosticsUiState,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    val magiskReady = diagnostics.privileges.systemInstall &&
        diagnostics.privileges.captureAudioOutputGranted &&
        diagnostics.privileges.privilegedBgFgsGranted

    Text("安装 Magisk / KSU 特权模块", style = MaterialTheme.typography.headlineSmall)
    Text(
        "刷入后解锁开机直启、双路通话录制与后台保活。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    TonalSectionCard(
        title = "模块状态",
        icon = Icons.Outlined.Memory,
        badge = {
            StatusBadge(
                label = if (magiskReady) "已就绪" else "未刷入",
                icon = if (magiskReady) Icons.Outlined.Check else null,
                tone = if (magiskReady) BadgeTone.Success else BadgeTone.Warning
            )
        }
    ) {
        if (magiskReady) {
            InlineStatusBanner(
                message = "特权模块已生效。",
                icon = Icons.Outlined.Check,
                tone = BadgeTone.Success
            )
        } else {
            Text(
                "1. 导出刷机包至 Downloads。\n" +
                    "2. 在 Magisk / KSU / APatch 本地安装并重启。\n" +
                    "3. 如需隐身或通话接管，在 LSPosed 勾选系统框架、系统界面及通话应用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (!exporting) {
                            exporting = true
                            scope.launch {
                                val res = MagiskModuleExporter.exportToDownloads(context)
                                exporting = false
                                feedback = res.fold(
                                    onSuccess = { "已导出到 Downloads/$it，请前往 Magisk/KSU 刷入" to BadgeTone.Success },
                                    onFailure = { "导出失败：${it.message ?: "请检查存储权限"}" to BadgeTone.Error }
                                )
                            }
                        }
                    },
                    enabled = !exporting,
                    modifier = Modifier.weight(1.4f)
                ) { Text(if (exporting) "正在打包模块…" else "下载模块到 Downloads") }
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier.weight(0.9f)
                ) { Text("刷新状态") }
            }
            feedback?.let { (msg, tone) ->
                InlineStatusBanner(
                    message = msg,
                    icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                    tone = tone
                )
            }
            Text(
                "未刷入也可先点击下一步，后续可在设置中导出。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StepWelcome() {
    Spacer(Modifier.height(12.dp))
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.GraphicEq,
                contentDescription = null,
                modifier = Modifier.size(34.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Text(
            text = "欢迎使用回响之石",
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        Text(
            text = "私人离线声学记忆保险库。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
    Spacer(Modifier.height(8.dp))
    TonalSectionCard {
        WelcomePillar(Icons.Outlined.GraphicEq, "无感静默记录", "过滤静音与底噪，外放和通话智能避让")
        VaultDivider()
        WelcomePillar(Icons.Outlined.Lock, "100% 本地硬件加密", "录音与文字留在本机，不上传第三方云端")
        VaultDivider()
        WelcomePillar(Icons.Outlined.Delete, "隐私随时可控", "一键抹除近 15 分钟，或仅用 30 分钟内存回溯")
    }
}

@Composable
private fun WelcomePillar(icon: ImageVector, title: String, subtitle: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StepPermissions(
    diagnostics: DiagnosticsUiState,
    permPrompted: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBattery: () -> Unit
) {
    val activity = LocalActivity.current
    val micOk = diagnostics.privileges.recordAudioGranted
    val notifyOk = diagnostics.privileges.notificationsGranted
    val batteryOk = diagnostics.dozeExempt
    val micPermanentlyDenied = !micOk && permPrompted && activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
    val notifyPermanentlyDenied = !notifyOk && permPrompted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)

    Text("开启基础权限", style = MaterialTheme.typography.headlineMedium)
    Text(
        "仅申请录音与后台保活所需权限。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    TonalSectionCard {
        PermissionRow(
            title = "麦克风权限（必需）",
            subtitle = "用于环境音与课堂字幕采集",
            granted = micOk,
            actionLabel = if (micPermanentlyDenied) "去系统设置" else "授权",
            onAction = if (micPermanentlyDenied) onOpenAppSettings else onRequestPermissions
        )
        VaultDivider()
        PermissionRow(
            title = "通知权限（推荐）",
            subtitle = "防止系统清理后台录音服务",
            granted = notifyOk,
            actionLabel = if (notifyPermanentlyDenied) "去系统设置" else "授权",
            onAction = if (notifyPermanentlyDenied) onOpenAppSettings else onRequestPermissions
        )
        VaultDivider()
        PermissionRow(
            title = "电池优化豁免（推荐）",
            subtitle = "避免息屏后被系统中断记录",
            granted = batteryOk,
            actionLabel = "去设置",
            onAction = onOpenBattery
        )
    }

    if (micPermanentlyDenied || notifyPermanentlyDenied) {
        InlineStatusBanner(
            message = "部分权限已被系统永久拒绝，请前往系统「应用信息 → 权限」手动开启后返回。",
            icon = Icons.Outlined.Info,
            tone = BadgeTone.Warning,
            action = {
                TextButton(onClick = onOpenAppSettings) { Text("前往设置") }
            }
        )
    } else if (!micOk) {
        FilledTonalButton(
            onClick = onRequestPermissions,
            modifier = Modifier.fillMaxWidth()
        ) { Text("一键申请麦克风与通知权限") }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            StatusBadge("已就绪", icon = Icons.Outlined.Check, tone = BadgeTone.Success)
        } else {
            OutlinedButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun StepModeChoice(
    diagnostics: DiagnosticsUiState,
    ramMode: Boolean,
    onSelectRamMode: (Boolean) -> Unit,
    onToggleSpeaker: (Boolean) -> Unit
) {
    Text("选择记录方式", style = MaterialTheme.typography.headlineMedium)
    Text(
        "后续可在「设置 → 采集与场景」切换。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    ModeChoiceCard(
        title = "24 小时静默记录",
        badge = "推荐",
        subtitle = "过滤静音与噪音，加密滚动留存 30 天。",
        selected = !ramMode,
        enabled = !diagnostics.serviceRunning,
        onClick = { onSelectRamMode(false) }
    )

    ModeChoiceCard(
        title = "仅内存 30 分钟回溯",
        badge = null,
        subtitle = "不自动落盘，按需手动保存最近 30 分钟。",
        selected = ramMode,
        enabled = !diagnostics.serviceRunning,
        onClick = { onSelectRamMode(true) }
    )

    if (diagnostics.serviceRunning) {
        InlineStatusBanner(
            message = "请先在首页暂停录音守护后再切换模式。",
            icon = Icons.Outlined.Info,
            tone = BadgeTone.Warning
        )
    }

    TonalSectionCard {
        SettingSwitchRow(
            title = "外放媒体时自动暂停录音",
            subtitle = "外放避让，戴耳机豁免",
            checked = diagnostics.speakerAntiPollutionEnabled,
            onCheckedChange = onToggleSpeaker,
            switchContentDescription = "外放时暂停录音"
        )
    }
}

@Composable
private fun ModeChoiceCard(
    title: String,
    badge: String?,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(enabled = enabled, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = selected, onClick = if (enabled) onClick else null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (badge != null) StatusBadge(badge, tone = BadgeTone.Primary)
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StepAdvancedAndModel(
    isPrivilegedUser: Boolean,
    diagnostics: DiagnosticsUiState,
    timelineState: TimelineState,
    onToggleStealth: (Boolean) -> Unit,
    onDownloadSenseVoice: (allowCellular: Boolean) -> Unit,
    onPauseDownload: () -> Unit
) {
    val context = LocalContext.current
    val senseReady = timelineState.models[ModelManager.sense.name] == true &&
        timelineState.models[ModelManager.tokens.name] == true
    val activeTransfer = timelineState.downloads[ModelManager.sense.name]
        ?: timelineState.downloads[ModelManager.tokens.name]
    val anyDownloading = timelineState.downloads.values.any { it.running }
    val onUnmeteredWifi = com.melonhu.echovault.core.ai.ModelDownloadManager.unmetered(context)

    Text("离线转写与增强", style = MaterialTheme.typography.headlineMedium)
    Text(
        "可现在下载转写引擎，或稍后在设置中添加。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    TonalSectionCard(
        title = "离线语音转写引擎 (SenseVoice)",
        subtitle = "约 239 MB，支持离线转写与课堂字幕。",
        icon = Icons.Outlined.Memory,
        badge = {
            StatusBadge(
                label = if (senseReady) "已就绪" else "可选",
                icon = if (senseReady) Icons.Outlined.Check else null,
                tone = if (senseReady) BadgeTone.Success else BadgeTone.Neutral
            )
        }
    ) {
        if (activeTransfer != null) {
            val fraction = (activeTransfer.bytes.toFloat() / activeTransfer.total.coerceAtLeast(1L)).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                "${activeTransfer.label} · ${Formatter.formatFileSize(context, activeTransfer.bytes)} / ${Formatter.formatFileSize(context, activeTransfer.total)}",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!senseReady) {
            if (activeTransfer?.running == true) {
                OutlinedButton(onClick = onPauseDownload, modifier = Modifier.fillMaxWidth()) {
                    Text("暂停下载")
                }
            } else {
                val wifiBlocked = timelineState.wifiOnlyDownload && !onUnmeteredWifi
                if (wifiBlocked) {
                    InlineStatusBanner(
                        message = "当前未连接 Wi-Fi，默认设置仅在 Wi-Fi 下下载。",
                        icon = Icons.Outlined.Info,
                        tone = BadgeTone.Warning
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!wifiBlocked) {
                        FilledTonalButton(
                            onClick = { onDownloadSenseVoice(false) },
                            enabled = !anyDownloading,
                            modifier = Modifier.weight(1f)
                        ) { Text(if (activeTransfer != null) "继续下载转写引擎" else "现在下载核心转写引擎") }
                    } else {
                        OutlinedButton(
                            onClick = { onDownloadSenseVoice(true) },
                            enabled = !anyDownloading,
                            modifier = Modifier.weight(1f)
                        ) { Text("使用移动流量下载") }
                    }
                }
            }
        }
        if (timelineState.models[ModelManager.silero.name] != true) {
            VaultDivider()
            Text(
                text = "可在「AI 模型与同步」加装 Silero 过滤模型 (2.2 MB)。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (isPrivilegedUser) {
        TonalSectionCard(
            title = "系统特权增强环境",
            subtitle = "支持隐身与更稳固的后台保活",
            icon = Icons.Outlined.Lock
        ) {
            KeyValueRow("系统特权安装", if (diagnostics.privileges.systemInstall) "已生效" else "普通安装")
            KeyValueRow("LSPosed 框架", diagnostics.bridgeApiVersion?.let { "API $it 已连接" } ?: "未检测到")
            VaultDivider()
            SettingSwitchRow(
                title = "隐藏自身麦克风绿点",
                subtitle = "仅隐藏本应用指示点",
                checked = diagnostics.stealthMode,
                onCheckedChange = onToggleStealth,
                switchContentDescription = "隐藏自身麦克风绿点",
                enabled = diagnostics.pid > 0
            )
        }
    }
}

@Composable
private fun StepReadySummary(
    diagnostics: DiagnosticsUiState,
    ramMode: Boolean,
    senseReady: Boolean
) {
    Spacer(Modifier.height(8.dp))
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                modifier = Modifier.size(30.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Text("一切就绪", style = MaterialTheme.typography.headlineMedium)
        Text(
            "可立即开启记录，细节均可在设置中调整。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }

    TonalSectionCard(title = "当前配置概览") {
        KeyValueRow("工作模式", if (ramMode) "仅内存 30 分钟回溯" else "24 小时静默记录")
        KeyValueRow("麦克风权限", if (diagnostics.privileges.recordAudioGranted) "已授权" else "开启时申请")
        KeyValueRow("外放自动暂停", if (diagnostics.speakerAntiPollutionEnabled) "已开启" else "已关闭")
        KeyValueRow("离线语音转写", if (senseReady) "已就绪" else "可稍后在设置中下载")
    }
}
