package com.melonhu.echovault.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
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
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.melonhu.echovault.core.ai.MarkdownVaultSync
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.TranscriptionPrefs
import com.melonhu.echovault.core.sync.ColdConfig
import com.melonhu.echovault.storage.ActionItem
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.SettingSwitchRow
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
        onNavigate = onNavigate
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSubpage(
    route: SettingsRoute,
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
    val onBack = { onRouteChange(SettingsRoute.ROOT) }
    BackHandler(onBack = onBack)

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
                        onDisguiseModeChanged = actions.onDisguiseModeChanged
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
                    item { VoipHookPanel(context) }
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

@Composable
private fun SettingsRootDirectory(
    diagnosticsState: DiagnosticsUiState,
    timelineState: TimelineState,
    appLockEnabled: Boolean,
    summary: SettingsRootSummary,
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
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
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
