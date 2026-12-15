package com.melonhu.echovault.ui

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.BuildConfig
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.SceneAutomationEngine
import com.melonhu.echovault.audio.SceneRules
import com.melonhu.echovault.boot.MagiskModuleExporter
import com.melonhu.echovault.core.ai.MarkdownVaultSync
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.TranscriptionPrefs
import com.melonhu.echovault.core.sync.ColdConfig
import com.melonhu.echovault.storage.ActionItem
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
import java.time.LocalDate

internal enum class SettingsRoute { ROOT, CAPTURE, SECURITY, AI_SYNC, SYSTEM, ABOUT }

internal data class GuardianActions(
    val onToggleGuardian: (Boolean) -> Unit,
    val onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    val onToggleMinimalNotification: (Boolean) -> Unit,
    val onPreferHotword: (Boolean) -> Unit,
    val onToggleStealthMode: (Boolean) -> Unit,
    val onRunNativeSmoke: () -> Unit,
    val onRunRamFreeze: () -> Unit,
    val onRequestPermissions: () -> Unit,
    val onOpenUsageAccess: () -> Unit,
    val onDashcam: (Boolean) -> Unit,
    val onFreeze: () -> Unit,
    val onRefresh: () -> Unit,
    val onOpenSos: () -> Unit,
    val onReplayOnboarding: () -> Unit,
    val onDisguiseModeChanged: (Boolean) -> Unit = {}
)

private data class SettingsRootSummary(
    val sceneCount: Int = 0,
    val coldBound: Boolean = false,
    val obsidianBound: Boolean = false
)

@Composable
internal fun SettingsRootScreen(
    sceneTick: Int,
    diagnosticsState: DiagnosticsUiState,
    actions: GuardianActions,
    timelineState: TimelineState,
    timelineVm: TimelineViewModel,
    onNavigate: (SettingsRoute) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    var summary by remember { mutableStateOf(SettingsRootSummary()) }

    LaunchedEffect(sceneTick) {
        actions.onRefresh()
        timelineVm.models()
        summary = loadSettingsRootSummary(context)
    }

    SettingsRootDirectory(
        diagnosticsState = diagnosticsState,
        timelineState = timelineState,
        appLockEnabled = gate?.enabled == true,
        summary = summary,
        onRefresh = actions.onRefresh,
        onNavigate = onNavigate
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSubpage(
    route: SettingsRoute,
    onBack: () -> Unit,
    onRouteChange: (SettingsRoute) -> Unit,
    diagnosticsState: DiagnosticsUiState,
    actions: GuardianActions,
    timelineState: TimelineState,
    timelineVm: TimelineViewModel,
    onRequestShred: () -> Unit,
    onOpenSceneRules: () -> Unit,
    onOpenDeveloperDiagnostics: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate

    when (route) {
        SettingsRoute.ROOT -> Unit

        SettingsRoute.CAPTURE -> {
            LaunchedEffect(Unit) { timelineVm.models() }
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.console)) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置")
                            }
                        }
                    )
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
                    DebugConsoleScreen(
                        state = diagnosticsState,
                        onToggleGuardian = actions.onToggleGuardian,
                        onToggleSpeakerAntiPollution = actions.onToggleSpeakerAntiPollution,
                        onToggleMinimalNotification = actions.onToggleMinimalNotification,
                        onPreferHotword = actions.onPreferHotword,
                        onToggleStealthMode = actions.onToggleStealthMode,
                        onRunNativeSmoke = actions.onRunNativeSmoke,
                        onRunRamFreeze = actions.onRunRamFreeze,
                        onRequestPermissions = actions.onRequestPermissions,
                        onOpenUsageAccess = actions.onOpenUsageAccess,
                        navigate = { target ->
                            when (target) {
                                2 -> onRouteChange(SettingsRoute.SECURITY)
                                3 -> onRouteChange(SettingsRoute.AI_SYNC)
                                else -> onRouteChange(SettingsRoute.SYSTEM)
                            }
                        },
                        onReview = actions.onOpenSos,
                        onDashcam = actions.onDashcam,
                        onFreeze = actions.onFreeze,
                        onShred = onRequestShred,
                        onRefresh = actions.onRefresh,
                        onOpenSceneRules = onOpenSceneRules,
                        sileroInstalled = timelineState.models[ModelManager.silero.name] == true
                    )
                }
            }
        }

        SettingsRoute.SECURITY -> {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.vault)) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置")
                            }
                        }
                    )
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
                    VaultSettings(
                        onOpenSos = actions.onOpenSos,
                        sosEnabled = diagnosticsState.sosEnabled,
                        onDisguiseModeChanged = actions.onDisguiseModeChanged,
                        onVoiceprintDeleted = { timelineVm.refresh() }
                    )
                }
            }
        }

        SettingsRoute.AI_SYNC -> {
            var syncItems by remember { mutableStateOf(emptyList<ActionItem>()) }
            LaunchedEffect(Unit) {
                syncItems = withContext(Dispatchers.IO) {
                    runCatching {
                        SqlcipherSegmentStore(context, StorageTierManager.create(context)).use { store ->
                            val day = store.digests.latestDay() ?: LocalDate.now().minusDays(1).toString()
                            store.digests.actionItems(day)
                        }
                    }.getOrDefault(emptyList())
                }
            }
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.models)) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置")
                            }
                        }
                    )
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
                    ModelsSection(
                        state = timelineState,
                        vm = timelineVm,
                        header = {
                            val policy = timelineState.transcriptionSettings
                            TonalSectionCard(
                                title = "转录与运行策略",
                                subtitle = "本地离线转录支持按习惯配置，不再强制等到凌晨或连接 Wi-Fi。",
                                icon = Icons.Outlined.Tune
                            ) {
                                SettingSwitchRow(
                                    title = "插电时自动转录",
                                    subtitle = "不限时段、不要求 Wi-Fi（冷归档上传仍保留 Wi-Fi 约束）",
                                    checked = policy.transcribeOnCharging,
                                    onCheckedChange = {
                                        timelineVm.updateTranscriptionSettings(policy.copy(transcribeOnCharging = it))
                                    },
                                    switchContentDescription = "插电时自动转录"
                                )
                                VaultDivider()
                                SettingSwitchRow(
                                    title = "插电时仅熄屏后运行",
                                    subtitle = "开启可避免边充电边使用手机时发热或卡顿",
                                    checked = policy.requireScreenOffWhenCharging,
                                    onCheckedChange = {
                                        timelineVm.updateTranscriptionSettings(policy.copy(requireScreenOffWhenCharging = it))
                                    },
                                    enabled = policy.transcribeOnCharging,
                                    switchContentDescription = "插电时仅熄屏后运行"
                                )
                                VaultDivider()
                                SettingSwitchRow(
                                    title = "打开 App 时自动转录",
                                    subtitle = "回到前台自动开始，首页可随时取消，切后台自动停止",
                                    checked = policy.autoTranscribeOnOpen,
                                    onCheckedChange = {
                                        timelineVm.updateTranscriptionSettings(policy.copy(autoTranscribeOnOpen = it))
                                    },
                                    switchContentDescription = "打开 App 时自动转录"
                                )
                                if (policy.autoTranscribeOnOpen) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        TranscriptionPrefs.batteryPresets.forEach { pct ->
                                            FilterChip(
                                                selected = policy.minBatteryPercentOnOpen == pct,
                                                onClick = {
                                                    timelineVm.updateTranscriptionSettings(
                                                        policy.copy(minBatteryPercentOnOpen = pct)
                                                    )
                                                },
                                                label = { Text("≥$pct%") }
                                            )
                                        }
                                    }
                                    Text(
                                        text = "未充电时电量高于所选阈值且温度正常才自动开始。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        syncFooter = {
                            BriefingSync(syncItems) { gate?.suppressNextStopLock() }
                        }
                    )
                }
            }
        }

        SettingsRoute.SYSTEM -> {
            var pruneStatus by remember { mutableStateOf<String?>(null) }
            var pruning by remember { mutableStateOf(false) }
            val sysScope = rememberCoroutineScope()
            LaunchedEffect(Unit) { actions.onRefresh() }
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = { Text("系统与诊断") },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置")
                            }
                        },
                        actions = {
                            IconButton(onClick = actions.onRefresh) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "刷新就绪状态")
                            }
                        }
                    )
                }
            ) { padding ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .navigationBarsPadding()
                        .padding(horizontal = VaultDimens.ScreenHorizontal),
                    verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)
                ) {
                    item {
                        ReadinessChecklist(
                            state = diagnosticsState,
                            permissions = actions.onRequestPermissions,
                            usage = actions.onOpenUsageAccess,
                            navigate = { target ->
                                when (target) {
                                    2 -> onRouteChange(SettingsRoute.SECURITY)
                                    3 -> onRouteChange(SettingsRoute.AI_SYNC)
                                    else -> Unit
                                }
                            }
                        )
                    }
                    item { VoipScopeStatusCard(diagnosticsState.lsposed) }
                    item {
                        TonalSectionCard(
                            title = "引导与高级工具",
                            icon = Icons.Outlined.Tune
                        ) {
                            OutlinedButton(
                                onClick = actions.onReplayOnboarding,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("重新查看新手引导") }
                            OutlinedButton(
                                onClick = {
                                    if (!pruning) {
                                        pruning = true
                                        sysScope.launch {
                                            val count = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val storage = StorageTierManager.create(context)
                                                    SqlcipherSegmentStore(context, storage).use {
                                                        it.pruneMissingLocalSegments(storage.ceAudioRoot())
                                                    }
                                                }.getOrNull()
                                            }
                                            pruning = false
                                            pruneStatus = when (count) {
                                                null -> "清理失败，请稍后重试"
                                                0 -> "没有缺失的录音索引"
                                                else -> "已清理 $count 条缺失录音索引"
                                            }
                                            if (count != null && count > 0) {
                                                actions.onRefresh()
                                                timelineVm.refresh()
                                            }
                                        }
                                    }
                                },
                                enabled = !pruning,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (pruning) "正在清理…" else "清理缺失录音索引") }
                            pruneStatus?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenDeveloperDiagnostics,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Info, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text(stringResource(R.string.developer_tools))
                            }
                        }
                    }
                }
            }
        }

        SettingsRoute.ABOUT -> AboutSubpage(onBack = onBack)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsRootDirectory(
    diagnosticsState: DiagnosticsUiState,
    timelineState: TimelineState,
    appLockEnabled: Boolean,
    summary: SettingsRootSummary,
    onRefresh: () -> Unit,
    onNavigate: (SettingsRoute) -> Unit
) {
    val readinessItems = diagnosticsState.readiness()
    val readyCount = readinessItems.count { it.ready == true }
    val readyGroups = modelCapabilityGroups.count { g -> g.assets.all { timelineState.models[it.name] == true } }

    val captureSubtitle = buildString {
        append(
            when {
                diagnosticsState.ramActive -> "仅内存回溯运行中"
                diagnosticsState.serviceRunning -> "录音守护运行中"
                diagnosticsState.dashcam -> "仅内存模式 · 待机"
                else -> "录音守护未开启"
            }
        )
        if (summary.sceneCount > 0) append(" · ${summary.sceneCount} 项场景规则")
    }
    val securitySubtitle = buildString {
        append(if (appLockEnabled) "应用锁已开启" else "应用锁未开启")
        append(" · ")
        append(if (summary.coldBound) "云端归档已绑定" else "未配置云端归档")
    }
    val aiSyncSubtitle = buildString {
        append("离线能力 $readyGroups/${modelCapabilityGroups.size}")
        append(" · ")
        append(if (summary.obsidianBound) "Obsidian 已绑定" else "未绑定同步目录")
    }
    val systemSubtitle = "系统就绪 $readyCount/${readinessItems.size} · 通话接入与诊断"

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = VaultDimens.ScreenHorizontal),
        contentPadding = PaddingValues(top = 14.dp, bottom = VaultDimens.BottomNavClearance),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            MagiskLsposedStatusCard(
                diagnosticsState = diagnosticsState,
                onRefresh = onRefresh
            )
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
            ) {
                Column {
                    SettingsDirectoryRow(
                        icon = Icons.Outlined.GraphicEq,
                        title = "采集与场景",
                        subtitle = captureSubtitle,
                        onClick = { onNavigate(SettingsRoute.CAPTURE) }
                    )
                    VaultDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsDirectoryRow(
                        icon = Icons.Outlined.Lock,
                        title = "安全与隐私",
                        subtitle = securitySubtitle,
                        onClick = { onNavigate(SettingsRoute.SECURITY) }
                    )
                    VaultDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsDirectoryRow(
                        icon = Icons.Outlined.Memory,
                        title = "AI 模型与同步",
                        subtitle = aiSyncSubtitle,
                        onClick = { onNavigate(SettingsRoute.AI_SYNC) }
                    )
                    VaultDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsDirectoryRow(
                        icon = Icons.Outlined.Settings,
                        title = "系统与诊断",
                        subtitle = systemSubtitle,
                        onClick = { onNavigate(SettingsRoute.SYSTEM) }
                    )
                }
            }
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
            ) {
                SettingsDirectoryRow(
                    icon = Icons.Outlined.Info,
                    title = "关于应用",
                    subtitle = "v${BuildConfig.VERSION_NAME} · 开源仓库、社区与第三方许可",
                    onClick = { onNavigate(SettingsRoute.ABOUT) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MagiskLsposedStatusCard(
    diagnosticsState: DiagnosticsUiState,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

    val magiskReady = diagnosticsState.privileges.systemInstall &&
        diagnosticsState.privileges.captureAudioOutputGranted &&
        diagnosticsState.privileges.privilegedBgFgsGranted
    val lsposed = diagnosticsState.lsposed
    val lsposedActive = lsposed.bound || (diagnosticsState.bridgeApiVersion ?: 0) > 0

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "系统环境与作用域",
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (lsposed.bound && lsposed.apiVersion > 0) {
                            Text(
                                text = "API ${lsposed.apiVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusBadge(
                            label = if (magiskReady) "Magisk 已就绪" else "Magisk 未刷入",
                            icon = if (magiskReady) Icons.Outlined.Check else null,
                            tone = if (magiskReady) BadgeTone.Success else BadgeTone.Warning
                        )
                        StatusBadge(
                            label = when {
                                lsposed.bound -> "LSPosed 已就绪 · ${lsposed.scopedApps.size} 项"
                                lsposedActive -> "LSPosed 已激活"
                                else -> "LSPosed 未连接"
                            },
                            icon = if (lsposedActive) Icons.Outlined.Check else null,
                            tone = if (lsposedActive) BadgeTone.Success else BadgeTone.Warning
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "刷新环境状态",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "收起详情" else "展开详情",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    VaultDivider()

                    // 1. Magisk / KernelSU privileged module status
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Magisk / KernelSU 特权模块", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = if (magiskReady) {
                                    "已以 priv-app 安装，通话录制与开机直启权限完整"
                                } else {
                                    "未刷入模块；导出 ZIP 后在 Magisk/KSU 本地安装并重启"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!magiskReady) {
                            Spacer(Modifier.size(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    if (!exporting) {
                                        exporting = true
                                        scope.launch {
                                            val result = MagiskModuleExporter.exportToDownloads(context)
                                            exporting = false
                                            exportMessage = result.fold(
                                                onSuccess = { "已导出到 Downloads/$it" to BadgeTone.Success },
                                                onFailure = { "导出模块失败：${it.message ?: "请检查存储权限"}" to BadgeTone.Error }
                                            )
                                        }
                                    }
                                },
                                enabled = !exporting,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(if (exporting) "导出中…" else "下载模块")
                            }
                        }
                    }

                    exportMessage?.let { (msg, tone) ->
                        InlineStatusBanner(
                            message = msg,
                            icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                            tone = tone
                        )
                    }

                    VaultDivider()

                    // 2. LSPosed 102 framework & checked scope list
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("LSPosed 框架与已勾选应用", style = MaterialTheme.typography.labelLarge)
                            if (lsposed.bound) {
                                Text(
                                    text = "${lsposed.frameworkName} ${lsposed.frameworkVersion}".trim(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!lsposed.bound) {
                            Text(
                                text = if (lsposedActive) {
                                    "已检测到系统框架心跳，但未绑定 LSPosed 102 服务；请升级至支持 libxposed API 101/102 的 LSPosed 以实时读取勾选列表。"
                                } else {
                                    "未检测到 LSPosed 102 服务连接。请在 LSPosed 管理器中启用「回响之石」并勾选系统框架、系统界面及所需通话应用。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            // Highlight core system scope checks first
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                StatusBadge(
                                    label = if (lsposed.hasSystemScope) "系统框架 已勾选" else "系统框架 未勾选",
                                    tone = if (lsposed.hasSystemScope) BadgeTone.Success else BadgeTone.Error
                                )
                                StatusBadge(
                                    label = if (lsposed.hasSystemUiScope) "系统界面 已勾选" else "系统界面 未勾选",
                                    tone = if (lsposed.hasSystemUiScope) BadgeTone.Success else BadgeTone.Warning
                                )
                            }

                            if (lsposed.scopedApps.isEmpty()) {
                                Text(
                                    text = "当前尚未在 LSPosed 中勾选任何应用。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    lsposed.scopedApps.forEach { app ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = app.displayName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = app.packageName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            StatusBadge(
                                                label = when {
                                                    app.running -> "运行中"
                                                    app.isSystemTarget -> "已勾选"
                                                    else -> "通话自动接入"
                                                },
                                                tone = if (app.running) BadgeTone.Success else BadgeTone.Primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDirectoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private suspend fun loadSettingsRootSummary(context: Context): SettingsRootSummary = withContext(Dispatchers.IO) {
    val rules: SceneRules? = runCatching { SceneAutomationEngine(context).load() }.getOrNull()
    val sceneCount = if (rules == null) 0 else {
        (if (rules.bluetooth) 1 else 0) +
            (if (rules.economy) 1 else 0) +
            (if (rules.mapEnabled) 1 else 0) +
            rules.zones.size +
            rules.classes.size +
            listOfNotNull(rules.privateWifi, rules.classroomWifi, rules.classroomDevice).size
    }
    val coldBound = runCatching {
        ColdConfig(StorageTierManager.create(context)).load()?.base?.isNotBlank() == true
    }.getOrDefault(false)
    val obsidianBound = runCatching { MarkdownVaultSync(context).enabled() }.getOrDefault(false)
    SettingsRootSummary(sceneCount, coldBound, obsidianBound)
}
