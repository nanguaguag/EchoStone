package com.melonhu.echovault.ui

import android.content.Context
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.ui.theme.AppearancePrefs
import com.melonhu.echovault.ui.theme.VaultAccentColor
import com.melonhu.echovault.ui.theme.VaultThemeMode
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

internal enum class SettingsRoute { ROOT, APPEARANCE, CAPTURE, SECURITY, AI_SYNC, SYSTEM, ABOUT }

internal data class GuardianActions(
    val onToggleGuardian: (Boolean) -> Unit,
    val onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    val onToggleMinimalNotification: (Boolean) -> Unit,
    val onToggleHideNotification: (Boolean) -> Unit = {},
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
    val onDisguiseModeChanged: (Boolean) -> Unit = {},
    val onDismissIpcError: () -> Unit = {}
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
        timelineVm.refreshModelPresence()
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
    onOpenVoiceprintManager: () -> Unit,
    onOpenDeveloperDiagnostics: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate

    when (route) {
        SettingsRoute.ROOT -> Unit

        SettingsRoute.APPEARANCE -> AppearanceSettingsSubpage(onBack = onBack)

        SettingsRoute.CAPTURE -> {
            LaunchedEffect(Unit) { timelineVm.refreshModelPresence() }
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
                        onToggleHideNotification = actions.onToggleHideNotification,
                        onPreferHotword = actions.onPreferHotword,
                        onToggleStealthMode = actions.onToggleStealthMode,
                        navigate = { target ->
                            when (target) {
                                2 -> onRouteChange(SettingsRoute.SECURITY)
                                3 -> onRouteChange(SettingsRoute.AI_SYNC)
                                else -> onRouteChange(SettingsRoute.SYSTEM)
                            }
                        },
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
                        onOpenVoiceprintManager = onOpenVoiceprintManager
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
                        liveKwsActive = diagnosticsState.liveKwsActive,
                        liveKwsError = diagnosticsState.liveKwsError,
                        header = {
                            val policy = timelineState.transcriptionSettings
                            TonalSectionCard(
                                title = "转录与运行策略",
                                subtitle = "支持按习惯配置离线转写时机",
                                icon = Icons.Outlined.Tune
                            ) {
                                SettingSwitchRow(
                                    title = "插电时自动转录",
                                    subtitle = "不限时段与 Wi-Fi",
                                    checked = policy.transcribeOnCharging,
                                    onCheckedChange = {
                                        timelineVm.updateTranscriptionSettings(policy.copy(transcribeOnCharging = it))
                                    },
                                    switchContentDescription = "插电时自动转录"
                                )
                                VaultDivider()
                                SettingSwitchRow(
                                    title = "插电时仅熄屏后运行",
                                    subtitle = "避免边充边用发热卡顿",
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
                                    subtitle = "前台运行，切后台自动暂停",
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
                                        text = "未充电时电量达标即自动运行。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        syncFooter = {
                            BriefingSync(syncItems) { gate?.suppressNextStopLockForSaf() }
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
    val context = LocalContext.current.applicationContext
    val appearance by AppearancePrefs.observe(context).collectAsStateWithLifecycle()

    val appearanceSubtitle = buildString {
        append(appearance.themeMode.label)
        append(" · ")
        append(
            if (appearance.effectiveDynamicColor()) "Monet 动态取色"
            else appearance.accentColor.label
        )
        append(" · ${appearance.enabledBriefingModules.size}/${appearance.briefingModules.size} 洞察模块")
    }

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
                        icon = Icons.Outlined.Palette,
                        title = "主题与外观",
                        subtitle = appearanceSubtitle,
                        onClick = { onNavigate(SettingsRoute.APPEARANCE) }
                    )
                    VaultDivider(Modifier.padding(horizontal = 16.dp))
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
                                    "系统特权就绪，通话录制与自启完整"
                                } else {
                                    "未刷入模块，导出 ZIP 后在 Magisk/KSU 安装"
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
                                    "未绑定 LSPosed 102 服务，请更新 LSPosed 以读取作用域。"
                                } else {
                                    "未连接 LSPosed 102，请在管理器启用模块并勾选系统框架、系统界面及通话应用。"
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
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    lsposed.scopedApps.forEach { app ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = app.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.size(8.dp))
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettingsSubpage(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val appearance by AppearancePrefs.observe(context).collectAsStateWithLifecycle()
    val supportsMonet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val monetActive = appearance.effectiveDynamicColor()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("主题与外观") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置")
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
            contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            item {
                TonalSectionCard(
                    title = "主题模式",
                    subtitle = "切换浅色、深色或跟随系统外观",
                    icon = Icons.Outlined.DarkMode
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VaultThemeMode.entries.forEach { mode ->
                            val selected = appearance.themeMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    AppearancePrefs.update(context) { it.copy(themeMode = mode) }
                                },
                                label = { Text(mode.label) },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }
                                } else null
                            )
                        }
                    }
                }
            }

            item {
                TonalSectionCard(
                    title = "色彩与 Monet 取色",
                    subtitle = "Monet 动态取色与自定义主题色二选一",
                    icon = Icons.Outlined.Palette
                ) {
                    SettingSwitchRow(
                        title = "Monet 动态取色",
                        subtitle = if (supportsMonet) "跟随系统壁纸生成 Material You 配色" else "当前系统低于 Android 12，不可用",
                        blockerReason = if (!supportsMonet) "需要 Android 12 及以上系统" else null,
                        checked = monetActive,
                        enabled = supportsMonet,
                        onCheckedChange = { enabled ->
                            AppearancePrefs.update(context) { it.withDynamicColor(enabled) }
                        },
                        switchContentDescription = "Monet 动态取色"
                    )
                    VaultDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "自定义主题色",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (monetActive) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (monetActive) "已由 Monet 接管" else appearance.accentColor.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (monetActive) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary
                            )
                        }
                        if (monetActive) {
                            Text(
                                text = "已开启 Monet 动态取色（二者不能同时开启）；关闭上方开关后可选下方主题色。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.alpha(if (monetActive) 0.48f else 1f)
                        ) {
                            VaultAccentColor.entries.forEach { preset ->
                                val selected = !monetActive && appearance.accentColor == preset
                                val swatchColor = Color(preset.previewHex)
                                Surface(
                                    onClick = {
                                        if (!monetActive) {
                                            AppearancePrefs.update(context) { it.withAccentColor(preset) }
                                        }
                                    },
                                    enabled = !monetActive,
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .background(swatchColor)
                                                .border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                                    shape = CircleShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                val modules = appearance.briefingModules
                TonalSectionCard(
                    title = "洞察页面模块与顺序",
                    subtitle = "自定义洞察页显示哪些卡片及其上下顺序",
                    icon = Icons.Outlined.ViewAgenda,
                    action = {
                        TextButton(
                            onClick = { AppearancePrefs.update(context) { it.resetModules() } },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("恢复默认") }
                    }
                ) {
                    modules.forEachIndexed { idx, item ->
                        if (idx > 0) VaultDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.module.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (item.enabled) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = item.module.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    AppearancePrefs.update(context) { it.moveModule(idx, -1) }
                                },
                                enabled = idx > 0
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ArrowUpward,
                                    contentDescription = "上移${item.module.label}"
                                )
                            }
                            IconButton(
                                onClick = {
                                    AppearancePrefs.update(context) { it.moveModule(idx, 1) }
                                },
                                enabled = idx < modules.lastIndex
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ArrowDownward,
                                    contentDescription = "下移${item.module.label}"
                                )
                            }
                            Switch(
                                checked = item.enabled,
                                onCheckedChange = { checked ->
                                    AppearancePrefs.update(context) { it.withModuleEnabled(item.module, checked) }
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "启用${item.module.label}"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
