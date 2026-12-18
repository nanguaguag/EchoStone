package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.core.ai.AiPipelineState
import com.melonhu.echovault.core.ai.AiTaskStage
import com.melonhu.echovault.core.ai.DownloadState
import com.melonhu.echovault.core.ai.ModelAsset
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.Utterance
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.components.HelpInfoButton
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultAcousticLoader
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSkeletonLines
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.VaultTheme
import com.melonhu.echovault.ui.theme.tabular
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val date = DateTimeFormatter.ofPattern("MM 月 dd 日  HH:mm").withZone(ZoneId.systemDefault())
private fun time(ms: Long) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

internal fun sourceDisplayLabel(tag: String) = when (tag) {
    "bt" -> "蓝牙"
    "amb" -> "现场"
    "call" -> "蜂窝通话"
    "voip" -> "网络通话"
    "sos" -> "求助"
    else -> tag
}

internal fun emotionDisplayLabel(tag: String?) = when (tag?.uppercase()) {
    "HAPPY" -> "开心"
    "SAD" -> "悲伤"
    "ANGRY" -> "冲突/生气"
    "NEUTRAL" -> "平静"
    else -> tag.orEmpty()
}

internal fun slideFadeSpec(forward: Boolean): ContentTransform {
    val dir = if (forward) 1 else -1
    return ContentTransform(
        targetContentEnter = slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { dir * it / 5 } +
            fadeIn(tween(180)),
        initialContentExit = slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -dir * it / 6 } +
            fadeOut(tween(130)),
        sizeTransform = SizeTransform(clip = true)
    )
}

internal fun speakerAvatarGlyph(speaker: String?): String {
    val label = speaker?.trim().orEmpty()
    if (label.isEmpty() || label == "未识别") return "?"
    if (label.startsWith("说话人")) {
        return label.removePrefix("说话人").trim().uppercase().take(2).ifEmpty { "?" }
    }
    if (label.startsWith("本人 · ")) {
        return label.removePrefix("本人 · ").trim().firstOrNull()?.uppercaseChar()?.toString() ?: "我"
    }
    if (label.startsWith("已授权 · ")) {
        return label.removePrefix("已授权 · ").trim().firstOrNull()?.uppercaseChar()?.toString() ?: "✓"
    }
    return label.first().uppercaseChar().toString()
}

internal fun speakerColorIndex(speaker: String?): Int {
    val glyph = speakerAvatarGlyph(speaker)
    if (glyph.length == 1 && glyph[0] in 'A'..'Z') return (glyph[0] - 'A') % 8
    glyph.toIntOrNull()?.let { return (it and 0x7FFFFFFF) % 8 }
    return (speaker.orEmpty().hashCode() and 0x7FFFFFFF) % 8
}

private val speakerLightBg = longArrayOf(
    0xFFD0ECF7, 0xFFDCE1FF, 0xFFFFE5B8, 0xFFFFD8DD,
    0xFFCFF0DC, 0xFFEBDCFF, 0xFFC7F0EE, 0xFFFFDDD0
)
private val speakerLightFg = longArrayOf(
    0xFF0A4B63, 0xFF203578, 0xFF5D3A00, 0xFF6B1E2E,
    0xFF0F4C2E, 0xFF472473, 0xFF0B4947, 0xFF6A2910
)
private val speakerDarkBg = longArrayOf(
    0xFF144B60, 0xFF2A3D78, 0xFF5C3E0B, 0xFF662432,
    0xFF174D32, 0xFF4A2B73, 0xFF114C4A, 0xFF662B16
)
private val speakerDarkFg = longArrayOf(
    0xFFBCE8FA, 0xFFD6DCFF, 0xFFFFDFA6, 0xFFFFD1D8,
    0xFFC3ECD3, 0xFFE5D4FF, 0xFFBAEAE7, 0xFFFFD6C7
)

@Composable
internal fun SpeakerAvatar(speaker: String?, isSelf: Boolean) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val unknown = speaker.isNullOrBlank() || speaker == "未识别"
    val idx = speakerColorIndex(speaker)
    val bg = when {
        isSelf -> MaterialTheme.colorScheme.primaryContainer
        unknown -> MaterialTheme.colorScheme.surfaceContainerHighest
        dark -> Color(speakerDarkBg[idx])
        else -> Color(speakerLightBg[idx])
    }
    val fg = when {
        isSelf -> MaterialTheme.colorScheme.onPrimaryContainer
        unknown -> MaterialTheme.colorScheme.onSurfaceVariant
        dark -> Color(speakerDarkFg[idx])
        else -> Color(speakerLightFg[idx])
    }
    Surface(
        shape = CircleShape,
        color = bg,
        modifier = Modifier.size(32.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = speakerAvatarGlyph(speaker),
                style = MaterialTheme.typography.labelMedium,
                color = fg,
                maxLines = 1
            )
        }
    }
}

internal fun guardianPillStatus(state: DiagnosticsUiState): String = when {
    state.pid <= 0 -> "正在连接录音服务…"
    state.ramActive -> "仅内存回溯 · 运行中"
    state.serviceRunning -> when (state.activeMode) {
        CaptureSourceMode.AMBIENT_GUARDIAN ->
            if (state.ambientSourceTag == "bt") "正在聆听 · 蓝牙麦" else "正在聆听 · 机身麦"
        CaptureSourceMode.CELLULAR_VOICE_CALL -> "正在录制 · 蜂窝通话"
        CaptureSourceMode.VOIP_BYPASS -> "正在录制 · 网络通话"
        CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED -> "外放播放 · 已自动暂停"
        CaptureSourceMode.EXTERNAL_APP_BACKOFF -> "其他应用用麦 · 已退避"
        CaptureSourceMode.PRIVACY_MUTED -> "隐私静音区 · 已暂停"
        CaptureSourceMode.IDLE -> "录音守护 · 待机中"
    }
    state.guardianArmed && !state.privileges.recordAudioGranted -> "缺少麦克风权限"
    state.guardianArmed -> "录音守护已启用 · 待恢复"
    else -> "录音未开启"
}

@Composable
internal fun MemoryScreen(
    vm: TimelineViewModel,
    diagnosticsState: DiagnosticsUiState,
    actions: GuardianActions
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = rememberAppNavigator()
    var sceneTick by rememberSaveable { mutableIntStateOf(0) }
    var confirmShred by remember { mutableStateOf(false) }
    val row = state.selected
    var lastConversationRow by remember { mutableStateOf<SegmentRecord?>(null) }
    val homeListState = rememberLazyListState()
    var homeLastFilters by remember { mutableStateOf<SearchFilters?>(null) }

    LaunchedEffect(row) {
        if (row != null) lastConversationRow = row
    }

    var lastHandledFreezeId by rememberSaveable { mutableStateOf(diagnosticsState.freezeEvent?.id ?: 0L) }
    LaunchedEffect(diagnosticsState.freezeEvent?.id) {
        val evt = diagnosticsState.freezeEvent ?: return@LaunchedEffect
        if (evt.id <= lastHandledFreezeId) return@LaunchedEffect
        lastHandledFreezeId = evt.id
        vm.notifyStatus(freezeStatusMessage(evt.durationMs).first)
        if (evt.durationMs > 0L) {
            vm.refresh()
        }
    }

    LaunchedEffect(navigator.current, navigator.activeTab) {
        vm.dismissStatus()
        actions.onDismissIpcError()
    }

    // Sync vm.open() / vm.jump() segment selection onto the unified back stack.
    LaunchedEffect(row?.id) {
        if (row != null) {
            val top = navigator.current
            if (top !is AppRoute.Evidence && (top !is AppRoute.Conversation || top.segmentId != row.id)) {
                navigator.push(AppRoute.Conversation(row.id))
            }
        } else {
            navigator.removeAllConversationsAndEvidence()
        }
    }

    fun handleBack() {
        val popped = navigator.pop()
        if (popped is AppRoute.Conversation) {
            vm.back()
        }
    }

    // Single centralized BackHandler for the entire Vault — guarantees deterministic step-by-step pop
    // and prevents accidental Activity finish / Memo re-lock from subpages or non-home tabs.
    BackHandler(enabled = navigator.canHandleBack) {
        handleBack()
    }

    if (confirmShred) {
        AlertDialog(
            onDismissRequest = { confirmShred = false },
            icon = {
                Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text("抹除最近 15 分钟？") },
            text = { Text("这 15 分钟内的录音、收藏和文字都会被永久删除，内存回溯也会清空。操作无法撤销。") },
            confirmButton = {
                Button(
                    onClick = { confirmShred = false; vm.shred() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("永久抹除") }
            },
            dismissButton = { TextButton({ confirmShred = false }) { Text("取消") } }
        )
    }

    val navItems = listOf(
        Triple(MainTab.ECHO, stringResource(R.string.timeline), Icons.Outlined.GraphicEq),
        Triple(MainTab.BRIEFING, stringResource(R.string.briefing), Icons.AutoMirrored.Outlined.Article),
        Triple(MainTab.SETTINGS, stringResource(R.string.settings), Icons.Outlined.Settings)
    )
    val navDividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    AnimatedContent(
        targetState = navigator.current,
        transitionSpec = {
            if (targetState is AppRoute.SoundMapFullScreen || initialState is AppRoute.SoundMapFullScreen) {
                ContentTransform(
                    targetContentEnter = scaleIn(
                        animationSpec = tween(240, easing = FastOutSlowInEasing),
                        initialScale = if (targetState is AppRoute.SoundMapFullScreen) 0.94f else 1.03f
                    ) + fadeIn(tween(200)),
                    initialContentExit = scaleOut(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        targetScale = if (targetState is AppRoute.SoundMapFullScreen) 0.96f else 0.94f
                    ) + fadeOut(tween(150)),
                    sizeTransform = SizeTransform(clip = true)
                )
            } else {
                slideFadeSpec(forward = navigator.lastTransitionForward)
            }
        },
        contentKey = { it.key },
        label = "页面栈切换"
    ) { active ->
        when (active) {
            is AppRoute.Evidence -> EvidenceSubpage(
                id = active.segmentId,
                onBack = ::handleBack
            )

            is AppRoute.Conversation -> {
                val displayRow = state.selected?.takeIf { it.id == active.segmentId }
                    ?: row?.takeIf { it.id == active.segmentId }
                    ?: lastConversationRow?.takeIf { it.id == active.segmentId }
                if (displayRow != null) {
                    Conversation(
                        state = state,
                        row = displayRow,
                        vm = vm,
                        onBack = ::handleBack,
                        onOpenEvidence = { navigator.push(AppRoute.Evidence(displayRow.id)) },
                        shred = { confirmShred = true }
                    )
                }
            }

            AppRoute.DeveloperDiagnostics -> DeveloperDiagnosticsSubpage(
                state = diagnosticsState,
                onRunNativeSmoke = actions.onRunNativeSmoke,
                onRunRamFreeze = actions.onRunRamFreeze,
                onRequestPermissions = actions.onRequestPermissions,
                onOpenUsageAccess = actions.onOpenUsageAccess,
                onBack = ::handleBack
            )

            is AppRoute.SceneRules -> SceneRulesSubpage(
                focusSoundMap = active.focusSoundMap,
                stealthMode = diagnosticsState.stealthMode,
                onSaved = {
                    sceneTick++
                    vm.refresh()
                },
                onBack = ::handleBack
            )

            AppRoute.VoiceprintManager -> VoiceprintManagerSubpage(
                vm = vm,
                onBack = ::handleBack,
                onChanged = { vm.refresh() }
            )

            is AppRoute.SoundMapFullScreen -> FullScreenSoundMapSubpage(
                initialKey = active.initialKey,
                initialDays = active.initialDays,
                initialStreetTiles = active.initialStreetTiles,
                keys = state.cells,
                filters = state.filters,
                vm = vm,
                onBack = ::handleBack
            )

            is AppRoute.Settings -> SettingsSubpage(
                route = active.section,
                onBack = ::handleBack,
                onRouteChange = { next ->
                    if (next == SettingsRoute.ROOT) handleBack()
                    else navigator.replaceTop(AppRoute.Settings(next))
                },
                diagnosticsState = diagnosticsState,
                actions = actions,
                timelineState = state,
                timelineVm = vm,
                onRequestShred = { confirmShred = true },
                onOpenSceneRules = { navigator.push(AppRoute.SceneRules(focusSoundMap = false)) },
                onOpenVoiceprintManager = { navigator.push(AppRoute.VoiceprintManager) },
                onOpenDeveloperDiagnostics = { navigator.push(AppRoute.DeveloperDiagnostics) }
            )

            is AppRoute.BriefingDetail -> Briefing(
                vm = vm,
                activeRoute = active.section,
                onOpenSubroute = { sub -> navigator.push(AppRoute.BriefingDetail(sub)) },
                onBack = ::handleBack,
                onOpenModels = { navigator.push(AppRoute.Settings(SettingsRoute.AI_SYNC)) },
                onOpenAppearanceSettings = { navigator.push(AppRoute.Settings(SettingsRoute.APPEARANCE)) }
            )

            AppRoute.ExobrainRag -> ExobrainRagSubpage(
                filters = state.filters,
                vm = vm,
                onBack = ::handleBack
            )

            AppRoute.Root -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 600.dp
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        if (!wide) {
                            NavigationBar(
                                modifier = Modifier.drawBehind {
                                    drawLine(
                                        color = navDividerColor,
                                        start = Offset(0f, 0f),
                                        end = Offset(size.width, 0f),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 0.dp
                            ) {
                                navItems.forEach { (tabItem, label, icon) ->
                                    NavigationBarItem(
                                        selected = navigator.activeTab == tabItem,
                                        onClick = { navigator.selectTab(tabItem) },
                                        icon = { Icon(icon, contentDescription = null) },
                                        label = { Text(label, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }
                    }
                ) { padding ->
                    Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        if (wide) {
                            NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Spacer(Modifier.height(12.dp))
                                navItems.forEach { (tabItem, label, icon) ->
                                    NavigationRailItem(
                                        selected = navigator.activeTab == tabItem,
                                        onClick = { navigator.selectTab(tabItem) },
                                        icon = { Icon(icon, contentDescription = null) },
                                        label = { Text(label, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                            VerticalDivider(thickness = 1.dp, color = navDividerColor)
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            AnimatedContent(
                                targetState = navigator.activeTab,
                                transitionSpec = { slideFadeSpec(forward = targetState.ordinal >= initialState.ordinal) },
                                label = "主导航切换"
                            ) { page ->
                                when (page) {
                                    MainTab.ECHO -> EchoHome(
                                        state = state,
                                        vm = vm,
                                        diagnostics = diagnosticsState,
                                        actions = actions,
                                        listState = homeListState,
                                        lastScrolledFilters = homeLastFilters,
                                        onUpdateLastScrolledFilters = { homeLastFilters = it },
                                        onRequestShred = { confirmShred = true },
                                        onOpenRag = { navigator.push(AppRoute.ExobrainRag) },
                                        onOpenSoundMapSettings = { navigator.push(AppRoute.SceneRules(focusSoundMap = true)) },
                                        onOpenFullScreenMap = { selectedKey, days, streetTiles ->
                                            navigator.push(AppRoute.SoundMapFullScreen(selectedKey, days, streetTiles))
                                        },
                                        onOpenCaptureSettings = { navigator.push(AppRoute.Settings(SettingsRoute.CAPTURE)) },
                                        onOpenModelSettings = { navigator.push(AppRoute.Settings(SettingsRoute.AI_SYNC)) }
                                    )
                                    MainTab.BRIEFING -> Briefing(
                                        vm = vm,
                                        activeRoute = BriefingRoute.HOME,
                                        onOpenSubroute = { sub -> navigator.push(AppRoute.BriefingDetail(sub)) },
                                        onBack = ::handleBack,
                                        onOpenModels = { navigator.push(AppRoute.Settings(SettingsRoute.AI_SYNC)) },
                                        onOpenAppearanceSettings = { navigator.push(AppRoute.Settings(SettingsRoute.APPEARANCE)) }
                                    )
                                    MainTab.SETTINGS -> SettingsRootScreen(
                                        sceneTick = sceneTick,
                                        diagnosticsState = diagnosticsState,
                                        actions = actions,
                                        timelineState = state,
                                        timelineVm = vm,
                                        onNavigate = { section ->
                                            if (section != SettingsRoute.ROOT) {
                                                navigator.push(AppRoute.Settings(section))
                                            }
                                        }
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EchoHome(
    state: TimelineState,
    vm: TimelineViewModel,
    diagnostics: DiagnosticsUiState,
    actions: GuardianActions,
    listState: LazyListState,
    lastScrolledFilters: SearchFilters?,
    onUpdateLastScrolledFilters: (SearchFilters) -> Unit,
    onRequestShred: () -> Unit,
    onOpenRag: () -> Unit,
    onOpenSoundMapSettings: () -> Unit,
    onOpenFullScreenMap: (selectedKey: String?, days: Int, streetTiles: Boolean) -> Unit,
    onOpenCaptureSettings: () -> Unit,
    onOpenModelSettings: () -> Unit
) {
    val f = state.filters
    var showFilterSheet by remember { mutableStateOf(false) }
    var showQuickControl by remember { mutableStateOf(false) }
    var showAiPipelineSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refresh(userInitiated = false) }

    val otherFiltersActive = listOfNotNull(f.source, f.emotion, f.speaker, f.anchor, f.cell).isNotEmpty() ||
        f.inspirationOnly || f.pinnedOnly
    val activeFilterCount = listOfNotNull(f.source, f.emotion, f.speaker, f.anchor, f.cell).size +
        (if (f.inspirationOnly) 1 else 0) + (if (f.pinnedOnly) 1 else 0) +
        (if (f.term.isNotBlank() && !f.hybrid) 1 else 0) + (if (f.minTokens != 2) 1 else 0)

    if (showFilterSheet) {
        TimelineFilterSheet(
            filters = f,
            speakers = state.speakers,
            anchors = state.anchors,
            onUpdate = vm::filters,
            onDismiss = { showFilterSheet = false }
        )
    }

    if (showQuickControl) {
        GuardianQuickControlSheet(
            state = diagnostics,
            actions = actions,
            onRequestShred = {
                showQuickControl = false
                onRequestShred()
            },
            onOpenCaptureSettings = {
                showQuickControl = false
                onOpenCaptureSettings()
            },
            onDismiss = { showQuickControl = false }
        )
    }

    if (showAiPipelineSheet) {
        AiPipelineStatusSheet(
            pipeline = state.aiPipeline,
            onStartAll = { vm.startManualAi(null) },
            onStartStage = { stage -> vm.startManualAi(stage) },
            onPause = vm::pauseAi,
            onRefresh = vm::refreshAiPipeline,
            onOpenModels = {
                showAiPipelineSheet = false
                onOpenModelSettings()
            },
            onDismiss = { showAiPipelineSheet = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = VaultDimens.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f, fill = false)) {
                LiveGuardianPill(
                    state = diagnostics,
                    onOpenQuickSheet = { showQuickControl = true }
                )
            }
            Spacer(Modifier.width(8.dp))
            AiStatusPill(
                pipeline = state.aiPipeline,
                onClick = {
                    vm.refreshAiPipeline()
                    showAiPipelineSheet = true
                }
            )
        }

        // Block 2: Search bar + 3 disciplined utility pills (Ask / Place / Filter)
        OutlinedTextField(
            value = f.term,
            onValueChange = { vm.filters(f.copy(term = it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_placeholder)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            shape = MaterialTheme.shapes.large,
            trailingIcon = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(end = 6.dp)
                ) {
                    val hybridEffective = f.hybrid && !otherFiltersActive
                    Surface(
                        onClick = { vm.filters(f.copy(hybrid = !f.hybrid)) },
                        enabled = !otherFiltersActive,
                        shape = MaterialTheme.shapes.small,
                        color = if (hybridEffective) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (hybridEffective) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = when {
                                    !f.hybrid -> "字面"
                                    otherFiltersActive -> "精确·筛选"
                                    else -> "语义"
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    if (f.term.isNotBlank()) {
                        IconButton({ vm.filters(f.copy(term = "")) }) { Icon(Icons.Outlined.Close, "清空") }
                    }
                }
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ExobrainRagChip(onClick = onOpenRag)
            SoundMapScreen(
                keys = state.cells,
                vm = vm,
                filters = f,
                onOpenSoundMapSettings = onOpenSoundMapSettings,
                onOpenFullScreenMap = onOpenFullScreenMap
            )
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = activeFilterCount > 0,
                onClick = { showFilterSheet = true },
                label = {
                    Text(
                        if (activeFilterCount > 0) "筛选($activeFilterCount)" else "筛选",
                        style = MaterialTheme.typography.labelLarge.tabular()
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(16.dp)) }
            )
        }

        if (state.status.isNotBlank() && ("暂时" in state.status || "失败" in state.status ||
                "不足" in state.status || "无法" in state.status ||
                "未完成" in state.status || "不可用" in state.status ||
                "内存回溯" in state.status || "已保存" in state.status)
        ) {
            val tone = when {
                "已保存" in state.status -> BadgeTone.Success
                "缓冲为空" in state.status || "暂无法" in state.status -> BadgeTone.Warning
                else -> BadgeTone.Error
            }
            InlineStatusBanner(
                message = state.status,
                icon = Icons.Outlined.Info,
                tone = tone,
                onDismiss = vm::dismissStatus
            )
        }
        diagnostics.ipcError?.let { err ->
            InlineStatusBanner(
                message = err,
                icon = Icons.Outlined.Info,
                tone = BadgeTone.Error,
                onDismiss = actions.onDismissIpcError
            )
        }

        // Block 3: Clean breathing memory timeline (pull-to-refresh)
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { vm.refresh(userInitiated = true) },
            modifier = Modifier.weight(1f)
        ) {
            val timelineViewMode = when {
                !state.initialLoaded && state.hits.isEmpty() -> "loading"
                state.hits.isEmpty() -> "empty"
                else -> "list"
            }
            AnimatedContent(
                targetState = timelineViewMode,
                transitionSpec = {
                    fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(140))
                },
                label = "echoHomeTimelineState"
            ) { mode ->
                when (mode) {
                    "loading" -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(androidx.compose.ui.graphics.RectangleShape),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TonalSectionCard(
                            title = "时间线",
                            subtitle = "正在读取加密声学记忆",
                            icon = Icons.Outlined.GraphicEq
                        ) {
                            VaultAcousticLoader("正在加载近期记忆…")
                            VaultSkeletonLines(lines = 2)
                        }
                        repeat(6) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                            ) {
                                Box(Modifier.padding(VaultDimens.CardPadding)) {
                                    VaultSkeletonLines(lines = 3)
                                }
                            }
                        }
                    }
                    "empty" -> {
                        val hasHiddenRecordings = f == SearchFilters() && state.totalSegments > 0L
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyStateCard(
                                icon = Icons.Outlined.GraphicEq,
                                title = when {
                                    hasHiddenRecordings -> "暂无可展示的转写片段"
                                    f == SearchFilters() -> "还没有录音记忆"
                                    else -> "没有找到匹配的片段"
                                },
                                subtitle = when {
                                    hasHiddenRecordings ->
                                        "共有 ${state.totalSegments} 条录音未转写或不足 2 字"
                                    f == SearchFilters() -> "点按左上角即可开启录音"
                                    else -> "可更换关键词或清除筛选"
                                },
                                action = when {
                                    hasHiddenRecordings -> {
                                        { FilledTonalButton({ vm.filters(f.copy(minTokens = 0)) }) { Text("显示全部录音") } }
                                    }
                                    f != SearchFilters() -> {
                                        { FilledTonalButton({ vm.filters(SearchFilters()) }) { Text("清除筛选") } }
                                    }
                                    else -> null
                                }
                            )
                        }
                    }
                    else -> {
                        LaunchedEffect(f) {
                            if (lastScrolledFilters != null && lastScrolledFilters != f &&
                                (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
                            ) {
                                listState.scrollToItem(0)
                            }
                            onUpdateLastScrolledFilters(f)
                        }
                        LaunchedEffect(listState, state.hasMore, state.loadingMore, state.hits.size) {
                            snapshotFlow {
                                val info = listState.layoutInfo
                                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                                info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 6
                            }.distinctUntilChanged().collect { nearBottom ->
                                if (nearBottom && state.hasMore && !state.loadingMore) {
                                    vm.loadMore()
                                }
                            }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(top = 2.dp, bottom = VaultDimens.BottomNavClearance)
                        ) {
                            itemsIndexed(
                                state.hits,
                                key = { index, (row, _, offset) -> "${row.segmentUuid}:$offset:$index" }
                            ) { _, (row, text, offset) ->
                                SegmentTimelineCard(
                                    row = row,
                                    excerpt = text,
                                    offsetMs = offset,
                                    hasConflict = row.segmentUuid in state.conflicts,
                                    onClick = { vm.open(row, offset) }
                                )
                            }
                            if (state.loadingMore || state.hasMore || state.hits.size >= 15) {
                                item(key = "timeline_load_more_footer") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        when {
                                            state.loadingMore -> Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp
                                                )
                                                Text(
                                                    text = "正在加载…",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            state.hasMore -> TextButton(onClick = vm::loadMore) {
                                                Text("加载更多")
                                            }
                                            else -> Text(
                                                text = "已显示全部 ${state.hits.size} 条",
                                                style = MaterialTheme.typography.labelSmall.tabular(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun AiStatusPill(
    pipeline: AiPipelineState,
    onClick: () -> Unit
) {
    val isRunning = pipeline.running
    val pendingCount = pipeline.totalPendingInstalled
    val progressFraction = pipeline.overallFraction
    val label = when {
        pipeline.manualBackground && pipeline.running -> "后台处理中"
        isRunning -> when (pipeline.activeStage) {
            AiTaskStage.ASR -> "正在离线转录"
            AiTaskStage.SPEAKER -> "正在提取声纹"
            AiTaskStage.HEALTH -> "正在分析健康"
            AiTaskStage.VECTOR -> "正在建立索引"
            AiTaskStage.DIGEST -> "正在生成简报"
            null -> "正在离线处理"
        }
        pipeline.paused && pendingCount > 0 -> "离线已暂停"
        pendingCount > 0 -> "待离线处理"
        else -> "离线已完成"
    }
    val containerColor = when {
        isRunning -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f)
        pendingCount > 0 -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        isRunning -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.semantics { contentDescription = "离线模型处理状态" }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when {
                isRunning -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                pipeline.paused && pendingCount > 0 -> Icon(
                    imageVector = Icons.Outlined.PauseCircle,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                pendingCount > 0 -> CircularProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )
                else -> Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = VaultTheme.semanticColors.success
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiPipelineStatusSheet(
    pipeline: AiPipelineState,
    onStartAll: () -> Unit,
    onStartStage: (AiTaskStage) -> Unit,
    onPause: () -> Unit,
    onRefresh: () -> Unit,
    onOpenModels: () -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(Unit) { onRefresh() }
    val isRunning = pipeline.running
    val anyInstalled = pipeline.stages.any { it.installed }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("离线模型进度", style = MaterialTheme.typography.headlineSmall)
                StatusBadge(
                    label = when {
                        pipeline.manualBackground && pipeline.running -> "后台持续运行"
                        isRunning -> "前台运行中"
                        pipeline.paused -> "已暂停"
                        pipeline.totalPendingInstalled == 0 -> "全部完成"
                        else -> "待处理"
                    },
                    tone = when {
                        isRunning -> BadgeTone.Primary
                        pipeline.paused -> BadgeTone.Warning
                        pipeline.totalPendingInstalled == 0 -> BadgeTone.Success
                        else -> BadgeTone.Neutral
                    }
                )
            }

            Text(
                text = "设为后台持续运行，切至后台不暂停。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStartAll,
                    enabled = anyInstalled && !pipeline.manualBackground,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (pipeline.paused) "继续全部" else "手动开始全部")
                }
                FilledTonalButton(
                    onClick = onPause,
                    enabled = isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Pause, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("暂停")
                }
            }

            if (pipeline.statusMessage.isNotBlank()) {
                val guardTone = when {
                    "过热" in pipeline.statusMessage || "过低" in pipeline.statusMessage ||
                        "低于" in pipeline.statusMessage || "限制" in pipeline.statusMessage ||
                        "受限" in pipeline.statusMessage || "中断" in pipeline.statusMessage ||
                        "已暂停" in pipeline.statusMessage -> BadgeTone.Warning
                    else -> BadgeTone.Primary
                }
                InlineStatusBanner(
                    message = pipeline.statusMessage,
                    icon = Icons.Outlined.Info,
                    tone = guardTone
                )
            }

            TonalSectionCard(contentPadding = 14.dp, contentSpacing = 10.dp) {
                pipeline.stages.forEachIndexed { idx, item ->
                    if (idx > 0) VaultDivider()
                    val stageRunning = item.running
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${item.stage.title} · ${item.stage.modelLabel}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = if (item.installed && item.total > 0) {
                                        "${item.note} (${item.done}/${item.total})"
                                    } else {
                                        item.note
                                    },
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            when {
                                !item.installed -> TextButton(
                                    onClick = onOpenModels,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) { Text("去下载") }
                                stageRunning -> FilledTonalButton(
                                    onClick = onPause,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) { Text("暂停") }
                                item.pending > 0 -> FilledTonalButton(
                                    onClick = { onStartStage(item.stage) },
                                    enabled = !pipeline.manualBackground,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) { Text("开始") }
                                item.stage == AiTaskStage.DIGEST && item.total > 0 -> TextButton(
                                    onClick = { onStartStage(item.stage) },
                                    enabled = !pipeline.manualBackground,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) { Text("重新生成") }
                                else -> StatusBadge("已完成", icon = Icons.Outlined.Check, tone = BadgeTone.Success)
                            }
                        }
                        if (item.installed) {
                            if (stageRunning && item.total <= 0) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(
                                    progress = { item.fraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveGuardianPill(
    state: DiagnosticsUiState,
    onOpenQuickSheet: () -> Unit
) {
    val active = state.serviceRunning
    val dotColor = if (active) VaultTheme.semanticColors.success else MaterialTheme.colorScheme.outline
    val pulse = if (active) {
        rememberInfiniteTransition(label = "pillPulse").animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
            label = "dot"
        ).value
    } else 1f

    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onOpenQuickSheet)
            .semantics { contentDescription = "录音守护" },
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(Modifier.size(9.dp)) {
                if (active) {
                    drawCircle(color = dotColor.copy(alpha = 0.25f * pulse), radius = size.minDimension / 2f)
                }
                drawCircle(color = dotColor, radius = size.minDimension * 0.36f)
            }
            Text(
                text = guardianPillStatus(state),
                style = MaterialTheme.typography.labelMedium,
                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuardianQuickControlSheet(
    state: DiagnosticsUiState,
    actions: GuardianActions,
    onRequestShred: () -> Unit,
    onOpenCaptureSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val armed = state.serviceRunning || state.guardianArmed
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("录音快控", style = MaterialTheme.typography.headlineSmall)
            InlineStatusBanner(
                message = guardianPillStatus(state),
                icon = Icons.Outlined.GraphicEq,
                tone = if (state.serviceRunning) BadgeTone.Success else BadgeTone.Neutral
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { actions.onToggleGuardian(!armed) },
                    enabled = state.pid > 0,
                    modifier = Modifier.weight(1f)
                ) { Text(if (armed) "暂停录音守护" else "开启录音守护") }
                if (state.dashcam || state.ramActive) {
                    FilledTonalButton(
                        onClick = { actions.onFreeze(); onDismiss() },
                        enabled = state.ramActive,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (state.ramActive) "保存内存回溯" else "回溯待采集中") }
                }
            }
            VaultDivider()
            OutlinedButton(
                onClick = onRequestShred,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.size(8.dp))
                Text("抹除最近 15 分钟录音", color = MaterialTheme.colorScheme.error)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onDismiss(); actions.onOpenSos() },
                    modifier = Modifier.weight(1f)
                ) { Text("应急求助 (SOS)") }
                TextButton(
                    onClick = onOpenCaptureSettings,
                    modifier = Modifier.weight(1f)
                ) { Text("采集与场景设置 ›") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentTimelineCard(
    row: SegmentRecord,
    excerpt: String,
    offsetMs: Long,
    hasConflict: Boolean,
    onClick: () -> Unit
) {
    val isPinned = row.flags and SegmentRecord.FLAG_PINNED != 0
    val isInspiration = row.flags and SegmentRecord.FLAG_INSPIRATION != 0
    val isFlashback = row.flags and SegmentRecord.FLAG_RAM_FLASHBACK != 0

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(VaultDimens.CardPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${date.format(Instant.ofEpochMilli(row.startEpochMs))} · ${sourceDisplayLabel(row.sourceType)}",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (offsetMs > 0L) "${time(offsetMs)} / ${time(row.durationMs)}" else time(row.durationMs),
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = excerpt.ifBlank {
                        when (row.asrStatus) {
                            0 -> "等待离线转录，可直接点击收听"
                            2 -> "未识别出文字，可直接收听"
                            else -> "暂无文字内容，可直接收听"
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (excerpt.isNotBlank()) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val asrBadge = when {
                    row.asrStatus == 0 -> "待转录" to BadgeTone.Warning
                    excerpt.isNotBlank() -> "已转写" to BadgeTone.Success
                    else -> "无文字" to BadgeTone.Neutral
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusBadge(asrBadge.first, tone = asrBadge.second)
                    if (isFlashback) StatusBadge("内存回溯", tone = BadgeTone.Secondary)
                    if (isInspiration) StatusBadge("灵感", icon = Icons.Outlined.Lightbulb, tone = BadgeTone.Highlight)
                    if (isPinned) StatusBadge("收藏", icon = Icons.Outlined.Star, tone = BadgeTone.Primary)
                    if (hasConflict) StatusBadge("冲突", icon = Icons.Outlined.Whatshot, tone = BadgeTone.Error)
                }
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayCircle,
                    contentDescription = "播放",
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimelineFilterSheet(
    filters: SearchFilters,
    speakers: List<String>,
    anchors: List<String>,
    onUpdate: (SearchFilters) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("筛选记忆", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = { onUpdate(SearchFilters(term = filters.term)); onDismiss() }) {
                    Text("重置")
                }
            }

            Text("快捷标记与检索", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = filters.pinnedOnly,
                    onClick = { onUpdate(filters.copy(pinnedOnly = !filters.pinnedOnly)) },
                    label = { Text("仅看收藏") },
                    leadingIcon = {
                        Icon(
                            if (filters.pinnedOnly) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            null,
                            Modifier.size(16.dp)
                        )
                    }
                )
                FilterChip(
                    selected = filters.inspirationOnly,
                    onClick = { onUpdate(filters.copy(inspirationOnly = !filters.inspirationOnly)) },
                    label = { Text("仅看灵感") },
                    leadingIcon = { Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp)) }
                )
                val sheetHasOtherFilters = listOfNotNull(
                    filters.source, filters.emotion, filters.speaker, filters.anchor, filters.cell
                ).isNotEmpty() || filters.inspirationOnly || filters.pinnedOnly
                FilterChip(
                    selected = filters.hybrid && !sheetHasOtherFilters,
                    enabled = !sheetHasOtherFilters,
                    onClick = { onUpdate(filters.copy(hybrid = !filters.hybrid)) },
                    label = { Text(if (sheetHasOtherFilters) "仅关键词（含条件筛选）" else "开启语义关联") }
                )
            }

            Text("最少字词数（不含标点）", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tokenOptions = listOf(
                    0 to "全部",
                    2 to "≥ 2 字/词 (默认)",
                    4 to "≥ 4 字/词",
                    8 to "≥ 8 字/词"
                )
                for ((threshold, label) in tokenOptions) {
                    FilterChip(
                        selected = filters.minTokens == threshold,
                        onClick = { onUpdate(filters.copy(minTokens = threshold)) },
                        label = { Text(label) }
                    )
                }
            }

            Text("来源", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tag in listOf("amb", "call", "voip", "bt", "sos")) {
                    FilterChip(
                        selected = filters.source == tag,
                        onClick = { onUpdate(filters.copy(source = tag.takeUnless { it == filters.source })) },
                        label = { Text(sourceDisplayLabel(tag)) }
                    )
                }
            }

            Text("情绪", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((tag, label) in listOf("ANGRY" to "冲突/生气", "HAPPY" to "开心", "SAD" to "悲伤", "NEUTRAL" to "平静")) {
                    FilterChip(
                        selected = filters.emotion == tag,
                        onClick = { onUpdate(filters.copy(emotion = tag.takeUnless { it == filters.emotion })) },
                        label = { Text(label) },
                        leadingIcon = if (tag == "ANGRY") {
                            { Icon(Icons.Outlined.Whatshot, null, Modifier.size(16.dp)) }
                        } else null
                    )
                }
            }

            if (speakers.isNotEmpty()) {
                Text("说话人", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (name in speakers) {
                        FilterChip(
                            selected = filters.speaker == name,
                            onClick = { onUpdate(filters.copy(speaker = name.takeUnless { it == filters.speaker })) },
                            label = { Text(name) }
                        )
                    }
                }
            }

            if (anchors.isNotEmpty()) {
                Text("场景锚点", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (anchor in anchors) {
                        FilterChip(
                            selected = filters.anchor == anchor,
                            onClick = { onUpdate(filters.copy(anchor = anchor.takeUnless { it == filters.anchor })) },
                            label = { Text(anchor) }
                        )
                    }
                }
            }

            // Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("查看结果") }
        }
    }
}

internal fun waveformBars(bins: FloatArray?) = bins ?: FloatArray(64) { .12f }

@Composable
private fun WaveformBar(
    bins: FloatArray?, progress: Float, enabled: Boolean, preview: (Float?) -> Unit, seek: (Float) -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val bars = remember(bins) { waveformBars(bins) }
    val onSeek by rememberUpdatedState(seek)
    val onPreview by rememberUpdatedState(preview)
    val gestureModifier = if (enabled) {
        Modifier.pointerInput(Unit) {
            detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) }
        }.pointerInput(Unit) {
            var fraction = 0f
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    fraction = (offset.x / size.width).coerceIn(0f, 1f)
                    onPreview(fraction)
                },
                onDragEnd = { onSeek(fraction) },
                onDragCancel = { onPreview(null) }
            ) { change, _ ->
                fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                onPreview(fraction)
            }
        }
    } else Modifier
    Canvas(Modifier.fillMaxWidth().height(44.dp).then(gestureModifier)) {
        val step = size.width / bars.size
        val barWidth = (step * 0.58f).coerceAtLeast(2f)
        val clamped = progress.coerceIn(0f, 1f)
        for (i in bars.indices) {
            val h = size.height * bars[i]
            val top = (size.height - h) / 2f
            val x = i * step + (step - barWidth) / 2f
            val color = if (i.toFloat() / bars.size <= clamped) activeColor else inactiveColor
            drawRoundRect(
                color = color,
                topLeft = Offset(x, top),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun Conversation(
    state: TimelineState,
    row: SegmentRecord,
    vm: TimelineViewModel,
    onBack: () -> Unit,
    onOpenEvidence: () -> Unit,
    shred: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    val position = dragging?.toLong() ?: state.positionMs
    val isPinned = row.flags and SegmentRecord.FLAG_PINNED != 0
    val isInspiration = row.flags and SegmentRecord.FLAG_INSPIRATION != 0
    val isSleep = row.flags and SegmentRecord.FLAG_SLEEP != 0
    val isFlashback = row.flags and SegmentRecord.FLAG_RAM_FLASHBACK != 0
    val isRedacted = row.flags and SegmentRecord.FLAG_REDACTED != 0

    var showMenu by remember { mutableStateOf(false) }
    var enrollTurn by remember(row.id) { mutableStateOf<Utterance?>(null) }
    var metaExpanded by remember(row.id) { mutableStateOf(false) }

    val activeEnrollTurn = enrollTurn
    if (activeEnrollTurn != null) {
        var name by remember(activeEnrollTurn.index) { mutableStateOf("") }
        var self by remember(activeEnrollTurn.index) { mutableStateOf(false) }
        val durSec = ((activeEnrollTurn.endMs - activeEnrollTurn.startMs) / 100L) / 10.0
        AlertDialog(
            onDismissRequest = { enrollTurn = null },
            title = { Text("登记声纹") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "${time(activeEnrollTurn.startMs)}–${time(activeEnrollTurn.endMs)} · ${"%.1f".format(durSec)} 秒",
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = activeEnrollTurn.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = if (isPinned) "确认已获授权后提取声纹并更新说话人。"
                        else "确认已获授权后收藏录音、提取声纹并更新说话人。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(32) },
                        label = { Text("称呼") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { self = !self },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(self, { self = it })
                        Text(
                            "这是我的声音（勾选后标记为「本人」并靠右）",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.enroll(name, self, activeEnrollTurn.startMs, activeEnrollTurn.endMs)
                        enrollTurn = null
                    },
                    enabled = name.isNotBlank()
                ) {
                    Text("确认登记")
                }
            },
            dismissButton = { TextButton({ enrollTurn = null }) { Text("取消") } }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(sourceDisplayLabel(row.sourceType), style = MaterialTheme.typography.titleLarge)
                        Text(
                            date.format(Instant.ofEpochMilli(row.startEpochMs)),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = vm::pin) {
                        Icon(
                            imageVector = if (isPinned) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            contentDescription = if (isPinned) "取消收藏" else "收藏",
                            tint = if (isPinned) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("用最新声纹重新识别说话人") },
                                enabled = state.turns.isNotEmpty(),
                                onClick = { showMenu = false; vm.relabelCurrentSegment() }
                            )
                            DropdownMenuItem(
                                text = { Text(if (isPinned) "时间戳存证" else "时间戳存证（需先收藏）") },
                                enabled = isPinned,
                                onClick = { showMenu = false; onOpenEvidence() }
                            )
                            DropdownMenuItem(
                                text = { Text("抹除近 15 分钟", color = MaterialTheme.colorScheme.error) },
                                onClick = { showMenu = false; shred() }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.selectedNeedsColdUnlock && !state.playing) {
                        RecoveryButton(vm)
                    }
                    if (state.status.isNotBlank()) {
                        val isErrorOrWarn = state.status.contains("无法") || state.status.contains("请先") ||
                            state.status.contains("失败") || state.status.contains("不足") ||
                            state.status.contains("未完成") || state.status.contains("不可用")
                        InlineStatusBanner(
                            message = state.status,
                            icon = Icons.Outlined.Info,
                            tone = if (isErrorOrWarn) BadgeTone.Warning else BadgeTone.Primary,
                            onDismiss = vm::dismissStatus
                        )
                    }
                    val maxDuration = row.durationMs.coerceAtLeast(1L)
                    WaveformBar(
                        bins = state.bins,
                        progress = position.toFloat() / maxDuration,
                        enabled = row.durationMs > 0L,
                        preview = { dragging = it?.times(maxDuration) },
                        seek = { vm.seekTo((it * maxDuration).toLong()); dragging = null }
                    )
                    Slider(
                        value = position.coerceIn(0L, maxDuration).toFloat(),
                        onValueChange = { dragging = it },
                        valueRange = 0f..maxDuration.toFloat(),
                        enabled = row.durationMs > 0L,
                        onValueChangeFinished = { vm.seekTo(position); dragging = null }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = time(position),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledIconButton(
                            onClick = { if (state.playing) vm.pause() else vm.seekTo(position) },
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(
                                imageVector = if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.playing) "暂停" else "播放",
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            text = time(row.durationMs),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = VaultDimens.ScreenHorizontal),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Collapsible full metadata & flags strip (keeps details accessible without cluttering playback)
            Surface(
                onClick = { metaExpanded = !metaExpanded },
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "来源与标记 · ${row.sampleRateHz / 1000} kHz ${if (row.channels == 2) "双声道" else "单声道"}",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (metaExpanded) "收起" else "展开详情",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (metaExpanded) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusBadge(
                                label = when (row.asrStatus) {
                                    1 -> "已完成转写"
                                    2 -> "已跳过转写"
                                    else -> "待夜间转写"
                                },
                                tone = if (row.asrStatus == 1) BadgeTone.Success else BadgeTone.Neutral
                            )
                            if (isPinned) StatusBadge("已收藏", icon = Icons.Outlined.Star, tone = BadgeTone.Primary)
                            if (isInspiration) StatusBadge("灵感", icon = Icons.Outlined.Lightbulb, tone = BadgeTone.Highlight)
                            if (isSleep) StatusBadge("睡眠时段", tone = BadgeTone.Tertiary)
                            if (isFlashback) StatusBadge("内存转存", tone = BadgeTone.Secondary)
                            if (isRedacted) StatusBadge("已路人抹除", tone = BadgeTone.Success)
                            if (row.coldArchiveKey != null) {
                                StatusBadge("已云端归档", icon = Icons.Outlined.CloudDone, tone = BadgeTone.Neutral)
                            }
                            if (!row.btDeviceName.isNullOrBlank()) {
                                StatusBadge("蓝牙：${row.btDeviceName}", tone = BadgeTone.Secondary)
                            }
                            if (!row.peerDisplayRedacted.isNullOrBlank()) {
                                StatusBadge("通话：${row.peerDisplayRedacted}", tone = BadgeTone.Secondary)
                            }
                            if (!row.foregroundAppPkg.isNullOrBlank()) {
                                StatusBadge("应用：${row.foregroundAppPkg}", tone = BadgeTone.Neutral)
                            }
                            if (!row.wifiSsid.isNullOrBlank()) {
                                StatusBadge("网络分组", icon = Icons.Outlined.LocationOn, tone = BadgeTone.Neutral)
                            }
                            if (!row.cellId.isNullOrBlank()) {
                                StatusBadge("地点区域", icon = Icons.Outlined.LocationOn, tone = BadgeTone.Neutral)
                            }
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
            ) {
                if (state.turns.isEmpty()) {
                    item {
                        if (state.detailLoading) {
                            TonalSectionCard(
                                title = "对话转写",
                                subtitle = "正在解密本地转写记录",
                                icon = Icons.Outlined.GraphicEq
                            ) {
                                VaultAcousticLoader("正在加载语音转写…")
                                VaultSkeletonLines(lines = 4)
                            }
                        } else {
                            EmptyStateCard(
                                icon = Icons.Outlined.GraphicEq,
                                title = "暂无文字转写",
                                subtitle = "拖动波形或点击播放即可收听。"
                            )
                        }
                    }
                } else {
                    item {
                        Text(
                            text = "长按 ≥1 秒气泡可登记声纹",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
                items(state.turns, key = { it.index }) { turn ->
                    val active = position in turn.startMs until turn.endMs
                    val right = selfBubble(turn.speaker)
                    val speakerLabel = turn.speaker?.takeIf { it.isNotBlank() } ?: "未识别"
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (right) Arrangement.End else Arrangement.Start,
                        verticalAlignment = Alignment.Top
                    ) {
                        if (!right) {
                            SpeakerAvatar(turn.speaker, isSelf = false)
                            Spacer(Modifier.width(8.dp))
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth(.82f)
                                .clip(MaterialTheme.shapes.large)
                                .combinedClickable(
                                    onClick = { vm.seekTo(turn.startMs) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val durMs = turn.endMs - turn.startMs
                                        if (durMs < 1000L) {
                                            vm.notifyStatus("该时段不足 1 秒，请长按至少 1 秒的清晰人声时段登记声纹")
                                        } else {
                                            enrollTurn = turn
                                        }
                                    }
                                ),
                            shape = MaterialTheme.shapes.large,
                            color = when {
                                active -> MaterialTheme.colorScheme.primaryContainer
                                right -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = if (active) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        "${time(turn.startMs)} · $speakerLabel",
                                        style = MaterialTheme.typography.labelMedium.tabular(),
                                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val mood = emotionDisplayLabel(turn.emotion)
                                    if (mood.isNotEmpty()) {
                                        StatusBadge(
                                            label = mood,
                                            icon = if (turn.emotion == "ANGRY") Icons.Outlined.Whatshot else null,
                                            tone = if (turn.emotion == "ANGRY") BadgeTone.Error else BadgeTone.Neutral
                                        )
                                    }
                                    if (!turn.events.isNullOrBlank()) {
                                        StatusBadge(turn.events, tone = BadgeTone.Tertiary)
                                    }
                                }
                                Text(turn.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (right) {
                            Spacer(Modifier.width(8.dp))
                            SpeakerAvatar(turn.speaker, isSelf = true)
                        }
                    }
                }
            }
        }
    }
}

internal data class ModelCapabilityGroup(
    val id: String,
    val title: String,
    val description: String,
    val constraintHint: String,
    val assets: List<ModelAsset>
)

internal val modelCapabilityGroups: List<ModelCapabilityGroup> = listOf(
    ModelCapabilityGroup(
        id = "asr",
        title = "语音转写与情绪",
        description = "多语种离线转写、情绪与课堂字幕。",
        constraintHint = "SenseVoice · 离线转写与字幕",
        assets = listOf(ModelManager.sense, ModelManager.tokens)
    ),
    ModelCapabilityGroup(
        id = "rag",
        title = "中文语义理解",
        description = "语义检索与外挂大脑问答。",
        constraintHint = "BGE-small-zh · 本地向量索引",
        assets = listOf(ModelManager.bge, ModelManager.vocab)
    ),
    ModelCapabilityGroup(
        id = "llm",
        title = "每日简报与本地问答",
        description = "每日简报、待办与课堂提纲。",
        constraintHint = "Qwen 3B · 需 ≥8 GB 内存",
        assets = listOf(ModelManager.qwen)
    ),
    ModelCapabilityGroup(
        id = "health",
        title = "睡眠与声音健康",
        description = "夜间鼾声、磨牙、咳嗽与呼吸间隔。",
        constraintHint = "CED AudioSet · 仅作趋势参考",
        assets = listOf(ModelManager.ced, ModelManager.labels)
    ),
    ModelCapabilityGroup(
        id = "speaker",
        title = "说话人识别与路人脱敏",
        description = "区分本人与他人，可抹除路人原声。",
        constraintHint = "CAM++ · 需先登记声纹",
        assets = listOf(ModelManager.camp)
    ),
    ModelCapabilityGroup(
        id = "vad",
        title = "精准人声过滤",
        description = "过滤静默与底噪，减少无效存储。",
        constraintHint = "Silero VAD · 可选精准过滤",
        assets = listOf(ModelManager.silero)
    ),
    ModelCapabilityGroup(
        id = "kws",
        title = "灵感语音唤醒词",
        description = "说出短语自动打标「灵感」并收藏。",
        constraintHint = "WenetSpeech KWS · 32.7 MB",
        assets = ModelManager.kws
    )
)

private fun officialModelUrl(asset: ModelAsset): String =
    com.melonhu.echovault.core.ai.ModelDownloadManager.source(asset)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelsSection(
    state: TimelineState,
    vm: TimelineViewModel,
    liveKwsActive: Boolean = false,
    liveKwsError: String? = null,
    header: (@Composable () -> Unit)? = null,
    syncFooter: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val wifi = state.wifiOnlyDownload
    val busy = state.downloads.values.any { it.running }
    val presets = listOf("记个想法", "记个灵感")
    var lastEnabledPhrase by rememberSaveable { mutableStateOf("记个想法") }
    LaunchedEffect(state.kwsPhrase) {
        if (state.kwsPhrase.isNotBlank()) lastEnabledPhrase = state.kwsPhrase
    }
    var customPhrase by remember(state.kwsPhrase) {
        mutableStateOf(if (state.kwsPhrase in presets || state.kwsPhrase.isBlank()) "" else state.kwsPhrase)
    }
    var expandedGroups by remember { mutableStateOf(setOf("asr")) }
    LaunchedEffect(Unit) { vm.verifyModelsOnFirstOpen() }

    val totalAssets = ModelManager.assets.size
    val verifiedAssets = ModelManager.assets.count { state.models[it.name] == true }
    val readyGroups = modelCapabilityGroups.count { g -> g.assets.all { state.models[it.name] == true } }
    val kwsReady = ModelManager.kws.all { state.models[it.name] == true }
    val kwsEnabled = state.kwsPhrase.isNotBlank()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = VaultDimens.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap),
        contentPadding = PaddingValues(top = 8.dp, bottom = VaultDimens.BottomNavClearance)
    ) {
        item {
            TonalSectionCard(
                title = "离线语音与摘要引擎",
                subtitle = "全部模型本地运行，不上传语音。",
                icon = Icons.Outlined.Memory,
                tone = VaultSurfaceTone.Primary,
                action = {
                    HelpInfoButton(
                        title = "模型与安全校验",
                        body = "下载与导入均校验 SHA-256 指纹并存放在本机加密目录；云端归档严格限制在充电、熄屏与 Wi-Fi 下上传。"
                    )
                    IconButton(onClick = { vm.models() }, enabled = !busy) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "重新校验全部模型")
                    }
                }
            ) {
                LinearProgressIndicator(
                    progress = { verifiedAssets.toFloat() / totalAssets.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "已就绪 $readyGroups / ${modelCapabilityGroups.size} 项能力",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        "$verifiedAssets / $totalAssets 文件",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SettingSwitchRow(
                        title = "仅在连接 Wi-Fi 时下载",
                        subtitle = "节省移动流量，支持断点续传",
                        blockerReason = if (busy) "下载进行中，暂停或完成后可修改" else null,
                        checked = wifi,
                        onCheckedChange = vm::setWifiOnlyDownload,
                        switchContentDescription = "仅在非计费 Wi-Fi 下下载",
                        enabled = !busy,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (state.status.isNotBlank()) {
            item {
                val isError = "失败" in state.status || "无法" in state.status || "不足" in state.status
                InlineStatusBanner(
                    message = state.status,
                    icon = if (isError) Icons.Outlined.Info else Icons.Outlined.Check,
                    tone = if (isError) BadgeTone.Error else BadgeTone.Success,
                    onDismiss = vm::dismissStatus
                )
            }
        }

        if (header != null) {
            item { header() }
        }

        item {
            TonalSectionCard(
                title = "灵感唤醒词",
                subtitle = "说出唤醒词自动打标并收藏。",
                icon = Icons.Outlined.Lightbulb,
                badge = if (!kwsReady) {
                    { StatusBadge(label = "需先下载唤醒包", tone = BadgeTone.Warning) }
                } else if (kwsEnabled) {
                    { StatusBadge(label = state.kwsPhrase, tone = BadgeTone.Highlight) }
                } else null,
                action = if (kwsReady) {
                    {
                        Switch(
                            checked = kwsEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) vm.keyword(lastEnabledPhrase.ifBlank { "记个想法" })
                                else vm.keyword("")
                            },
                            modifier = Modifier.semantics { contentDescription = "启用灵感唤醒词" }
                        )
                    }
                } else null
            ) {
                if (!kwsReady) {
                    InlineStatusBanner(
                        message = "请先在下方下载「灵感语音唤醒词」模型组。",
                        icon = Icons.Outlined.Info,
                        tone = BadgeTone.Warning
                    )
                } else {
                    if (kwsEnabled && liveKwsError != null) {
                        InlineStatusBanner(
                            message = liveKwsError,
                            icon = Icons.Outlined.Info,
                            tone = BadgeTone.Error
                        )
                    } else if (kwsEnabled && liveKwsActive) {
                        InlineStatusBanner(
                            message = "后台唤醒已激活",
                            icon = Icons.Outlined.Check,
                            tone = BadgeTone.Success
                        )
                    }
                    AnimatedVisibility(
                        visible = kwsEnabled,
                        enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(130))
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (word in presets) {
                                    val selected = state.kwsPhrase == word
                                    FilterChip(
                                        selected = selected,
                                        onClick = { vm.keyword(word) },
                                        label = { Text(word) },
                                        leadingIcon = if (selected) {
                                            { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }
                                        } else null
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = customPhrase,
                                    onValueChange = { customPhrase = it.take(24) },
                                    label = { Text("自定义唤醒词") },
                                    supportingText = {
                                        Text(
                                            if (state.kwsPhrase.isNotBlank() && state.kwsPhrase !in presets)
                                                "当前生效：${state.kwsPhrase}"
                                            else "最多 24 字中文短语 · 自动匹配拼音音素"
                                        )
                                    },
                                    singleLine = true,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = { vm.keyword(customPhrase) },
                                    enabled = customPhrase.isNotBlank() && customPhrase.trim() != state.kwsPhrase,
                                    modifier = Modifier.padding(top = 8.dp)
                                ) { Text("保存") }
                            }
                        }
                    }
                }
            }
        }

        items(modelCapabilityGroups, key = { it.id }) { group ->
            val groupVerified = group.assets.count { state.models[it.name] == true }
            val groupComplete = groupVerified == group.assets.size
            val groupDownloading = group.assets.any { state.downloads[it.name]?.running == true }
            val expanded = group.id in expandedGroups || groupDownloading
            val totalSizeLabel = Formatter.formatShortFileSize(context, group.assets.sumOf { it.size })

            TonalSectionCard(
                title = group.title,
                subtitle = group.description,
                badge = {
                    StatusBadge(
                        label = if (groupComplete) "已就绪" else "$groupVerified/${group.assets.size}",
                        icon = if (groupComplete) Icons.Outlined.Check else null,
                        tone = when {
                            groupComplete -> BadgeTone.Success
                            groupDownloading -> BadgeTone.Primary
                            else -> BadgeTone.Neutral
                        }
                    )
                },
                action = {
                    TextButton(
                        onClick = {
                            expandedGroups = if (expanded) expandedGroups - group.id else expandedGroups + group.id
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(if (expanded) "收起" else totalSizeLabel, style = MaterialTheme.typography.labelMedium.tabular())
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = if (expanded) "收起" else "展开",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            ) {
                Text(
                    group.constraintHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(130))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        group.assets.forEachIndexed { idx, asset ->
                            if (idx > 0) VaultDivider()
                            ModelAssetItem(
                                asset = asset,
                                verified = state.models[asset.name] == true,
                                transfer = state.downloads[asset.name],
                                busy = busy,
                                wifiOnly = wifi,
                                onDownload = { vm.download(asset, wifi) },
                                onPause = vm::pauseDownload,
                                onCancel = { vm.cancelDownload(asset) },
                                onOpenSource = {
                                    gate?.suppressNextStopLock()
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(officialModelUrl(asset))))
                                    }.onFailure { gate?.clearSuppressedStopLock() }
                                },
                                onImport = { uri -> vm.models(asset, uri) },
                                onDelete = { vm.models(asset, delete = true) },
                                beforePicker = { gate?.suppressNextStopLockForSaf() },
                                onPickerLaunchFailed = { gate?.clearSuppressedStopLock() },
                                onPickerResult = { gate?.markSafCallback() }
                            )
                        }
                    }
                }
            }
        }

        if (syncFooter != null) {
            item { syncFooter() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelAssetItem(
    asset: ModelAsset,
    verified: Boolean,
    transfer: DownloadState?,
    busy: Boolean,
    wifiOnly: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onOpenSource: () -> Unit,
    onImport: (Uri) -> Unit,
    onDelete: () -> Unit,
    beforePicker: () -> Unit,
    onPickerLaunchFailed: () -> Unit = {},
    onPickerResult: () -> Unit = {}
) {
    val context = LocalContext.current
    var confirmDelete by remember(asset.name) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        onPickerResult()
        if (uri != null) onImport(uri)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = asset.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${Formatter.formatFileSize(context, asset.size)} · ${asset.sha256.take(10)}…",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusBadge(
                label = if (verified) "已就绪" else "未安装",
                icon = if (verified) Icons.Outlined.Check else null,
                tone = if (verified) BadgeTone.Success else BadgeTone.Warning
            )
        }
        if (transfer != null) {
            val fraction = (transfer.bytes.toFloat() / transfer.total.coerceAtLeast(1L)).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                "${transfer.label} · ${Formatter.formatFileSize(context, transfer.bytes)} / ${Formatter.formatFileSize(context, transfer.total)} (${(fraction * 100).toInt()}%)",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (transfer?.running == true) {
                FilledTonalButton(
                    onClick = onPause,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) { Text("暂停") }
            } else {
                FilledTonalButton(
                    onClick = onDownload,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        when {
                            transfer != null && transfer.bytes < transfer.total -> "继续下载"
                            verified -> "重新下载"
                            wifiOnly -> "Wi-Fi 下载"
                            else -> "下载"
                        }
                    )
                }
            }
            if (transfer != null && transfer.label != "已验证") {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = transfer.running || !busy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) { Text("取消") }
            }
            TextButton(
                onClick = onOpenSource,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) { Text("官方源") }
            TextButton(
                onClick = {
                    beforePicker()
                    runCatching { picker.launch(arrayOf("*/*")) }
                        .onFailure { onPickerLaunchFailed() }
                },
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) { Text("本地导入") }
            TextButton(
                onClick = { if (asset.size >= 10_000_000L && verified) confirmDelete = true else onDelete() },
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) { Text("删除", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("确认删除模型？") },
            text = { Text("将移除 ${asset.name}（${Formatter.formatFileSize(context, asset.size)}），需要重新下载或导入才能使用。") },
            confirmButton = {
                Button(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            }
        )
    }
}
