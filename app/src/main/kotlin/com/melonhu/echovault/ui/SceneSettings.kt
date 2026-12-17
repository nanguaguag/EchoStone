package com.melonhu.echovault.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.melonhu.echovault.audio.SceneAutomationEngine
import com.melonhu.echovault.audio.SceneRules
import com.melonhu.echovault.audio.WeeklyClass
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.SettingSwitchRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.VaultDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun sceneRulesSummary(rules: SceneRules?): String {
    if (rules == null) return ""
    val parts = buildList {
        if (rules.bluetooth) add("蓝牙优先")
        if (rules.automatic) add("自动场景")
        if (rules.economy) add("省电")
        if (rules.mapEnabled) add("声音地图")
        if (rules.zones.isNotEmpty()) add("${rules.zones.size} 隐私区")
        if (rules.classes.isNotEmpty()) add("${rules.classes.size} 课程")
        val named = listOfNotNull(rules.privateWifi, rules.classroomWifi, rules.classroomDevice).size
        if (named > 0) add("$named 摘要规则")
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SceneRulesSubpage(
    focusSoundMap: Boolean = false,
    stealthMode: Boolean = false,
    onSaved: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val engine = remember { SceneAutomationEngine(context) }
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<SceneRules?>(null) }
    var privacy by remember { mutableStateOf("") }
    var classroom by remember { mutableStateOf("") }
    var accessory by remember { mutableStateOf("") }
    var schedule by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var hasFineLocation by remember { mutableStateOf(false) }
    var hasCoarseLocation by remember { mutableStateOf(false) }
    var hasBgLocation by remember { mutableStateOf(false) }

    fun refreshLocationGrants() {
        hasCoarseLocation = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        hasFineLocation = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        hasBgLocation = context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        gate?.markSafCallback()
        refreshLocationGrants()
        feedback = when {
            hasFineLocation && hasBgLocation -> "精确位置与后台位置已就绪，开启声音地图并保存即可生效" to BadgeTone.Success
            hasFineLocation -> "已授予前台精确位置；如需熄屏持续记录地点，请再点击授权选择「始终允许」" to BadgeTone.Warning
            else -> "未授予位置权限，隐私区与网络规则将保持保守静音" to BadgeTone.Warning
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshLocationGrants() }

    LaunchedEffect(Unit) {
        refreshLocationGrants()
        rules = withContext(Dispatchers.IO) { runCatching { engine.load() }.getOrNull() }
        schedule = rules?.classes.orEmpty().joinToString("\n")
        if (rules == null) feedback = "暂时无法读取场景配置" to BadgeTone.Error
    }

    val current = rules
    val locationReady = hasFineLocation && hasCoarseLocation && hasBgLocation

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("录音场景与静音区") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        bottomBar = {
            if (current != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("取消") }
                        Button(
                            onClick = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            fun hash(value: String, previous: ByteArray?) =
                                                if (value.isBlank()) previous else engine.hash(value)
                                            engine.save(current.copy(
                                                classes = schedule.lines().filter(String::isNotBlank).map(WeeklyClass::parse),
                                                privateWifi = hash(privacy, current.privateWifi),
                                                classroomWifi = hash(classroom, current.classroomWifi),
                                                classroomDevice = hash(accessory, current.classroomDevice)
                                            ))
                                            runCatching {
                                                com.melonhu.echovault.ipc.GuardianControlClient(context)
                                                    .call { it.notifyScenesUpdated() }
                                            }
                                        }.isSuccess
                                    }
                                    if (ok) {
                                        onSaved()
                                        onBack()
                                    } else {
                                        feedback = "保存失败，请检查课表格式（如 1 08:00-09:30）" to BadgeTone.Error
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("保存配置") }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            if (focusSoundMap) {
                InlineStatusBanner(
                    message = "开启「声音地图」开关，授予「始终允许精确位置」，并点击底部「保存配置」，新录音即可自动按地点分组。",
                    icon = Icons.Outlined.LocationOn,
                    tone = BadgeTone.Primary
                )
            }

            Text(
                "所有规则与位置坐标均保存在本地加密区；开启声音地图后仅在非隐身状态下复用系统被动位置用于地图展示，隐私基站区与课表规则按加密摘要离线匹配。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            feedback?.let { (msg, tone) ->
                InlineStatusBanner(
                    message = msg,
                    icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                    tone = tone
                )
            }

            if (current != null) {
                if (focusSoundMap) {
                    TonalSectionCard(
                        title = "声音地图与位置授权",
                        subtitle = "开启后按地点与被动位置坐标记录足迹，隐身模式开启时会暂停记录。",
                        icon = Icons.Outlined.LocationOn,
                        tone = VaultSurfaceTone.Primary,
                        badge = {
                            StatusBadge(
                                label = if (current.mapEnabled && locationReady) "已就绪" else "待配置",
                                tone = if (current.mapEnabled && locationReady) BadgeTone.Success else BadgeTone.Warning
                            )
                        }
                    ) {
                        SettingSwitchRow(
                            title = "声音地图（隐身时停用）",
                            subtitle = "记录地点分组与本地加密坐标以便在声音地图中按时间回溯",
                            checked = current.mapEnabled,
                            onCheckedChange = { rules = current.copy(mapEnabled = it) },
                            switchContentDescription = "声音地图"
                        )
                        if (stealthMode && current.mapEnabled) {
                            InlineStatusBanner(
                                message = "当前已开启「隐藏自身绿点」，声音地图将暂不记录地点。",
                                icon = Icons.Outlined.Info,
                                tone = BadgeTone.Warning
                            )
                        }
                        VaultDivider()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusBadge(
                                label = if (hasFineLocation && hasCoarseLocation) "前台定位：已授权" else "前台定位：未授权",
                                tone = if (hasFineLocation && hasCoarseLocation) BadgeTone.Success else BadgeTone.Warning
                            )
                            StatusBadge(
                                label = if (hasBgLocation) "后台定位：已授权" else "后台定位：未授权",
                                tone = if (hasBgLocation) BadgeTone.Success else BadgeTone.Warning
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                gate?.suppressNextStopLockForSaf()
                                val toRequest = if (hasFineLocation && hasCoarseLocation) {
                                    arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                } else {
                                    arrayOf(
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    )
                                }
                                runCatching { grant.launch(toRequest) }
                                    .onFailure { gate?.clearSuppressedStopLock() }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (hasFineLocation && hasCoarseLocation && !hasBgLocation) {
                                    "授权后台位置（始终允许）"
                                } else {
                                    "授权系统识别 Wi-Fi 与基站"
                                }
                            )
                        }
                    }
                }

                TonalSectionCard(title = "自动化策略") {
                    SettingSwitchRow(
                        title = "优先使用蓝牙麦克风",
                        subtitle = "确认可用蓝牙输入路由时优先接入，否则回退本机麦",
                        checked = current.bluetooth,
                        onCheckedChange = { rules = current.copy(bluetooth = it) },
                        switchContentDescription = "优先使用蓝牙麦克风"
                    )
                    VaultDivider()
                    SettingSwitchRow(
                        title = "会议与夜间自动调节",
                        subtitle = "会议 32 kbps / 充电熄屏 22:00–07:00 自动标记睡眠段",
                        checked = current.automatic,
                        onCheckedChange = { rules = current.copy(automatic = it) },
                        switchContentDescription = "会议与夜间自动调节"
                    )
                    VaultDivider()
                    SettingSwitchRow(
                        title = "日常省电模式",
                        subtitle = "普通环境音默认降至 16 kbps VBR",
                        checked = current.economy,
                        onCheckedChange = { rules = current.copy(economy = it) },
                        switchContentDescription = "日常省电模式"
                    )
                    if (!focusSoundMap) {
                        VaultDivider()
                        SettingSwitchRow(
                            title = "声音地图（隐身时停用）",
                            subtitle = "记录地点分组与本地加密坐标以便在声音地图中按时间回溯",
                            checked = current.mapEnabled,
                            onCheckedChange = { rules = current.copy(mapEnabled = it) },
                            switchContentDescription = "声音地图"
                        )
                        if (stealthMode && current.mapEnabled) {
                            InlineStatusBanner(
                                message = "当前已开启隐藏自身绿点，声音地图将暂不记录地点。",
                                icon = Icons.Outlined.Info,
                                tone = BadgeTone.Warning
                            )
                        }
                    }
                }

                TonalSectionCard(
                    title = "隐私基站区与权限",
                    subtitle = "隐私区按基站估算，无法识别时默认保守暂停环境录音。",
                    icon = Icons.Outlined.LocationOn,
                    badge = {
                        StatusBadge(
                            label = "${current.zones.size} / 32",
                            tone = if (current.zones.isNotEmpty()) BadgeTone.Primary else BadgeTone.Neutral
                        )
                    }
                ) {
                    if (!focusSoundMap) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusBadge(
                                label = if (hasFineLocation && hasCoarseLocation) "前台定位：已授权" else "前台定位：未授权",
                                tone = if (hasFineLocation && hasCoarseLocation) BadgeTone.Success else BadgeTone.Warning
                            )
                            StatusBadge(
                                label = if (hasBgLocation) "后台定位：已授权" else "后台定位：未授权",
                                tone = if (hasBgLocation) BadgeTone.Success else BadgeTone.Warning
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    val cell = withContext(Dispatchers.IO) { runCatching { engine.currentCell() }.getOrNull() }
                                    if (cell == null) {
                                        feedback = "无法识别当前基站，请先授权精确与后台位置" to BadgeTone.Error
                                    } else {
                                        rules = rules?.let { it.copy(zones = it.zones + cell) }
                                        feedback = "已将当前基站加入待保存隐私区列表" to BadgeTone.Success
                                    }
                                }
                            },
                            enabled = current.zones.size < 32
                        ) { Text("将当前基站设为隐私区") }
                        if (current.zones.isNotEmpty()) {
                            OutlinedButton(onClick = { rules = current.copy(zones = emptySet()) }) {
                                Text("清除全部隐私区（${current.zones.size}）")
                            }
                        }
                        if (!focusSoundMap) {
                            TextButton(onClick = {
                                gate?.suppressNextStopLockForSaf()
                                val toRequest = if (hasFineLocation && hasCoarseLocation) {
                                    arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                } else {
                                    arrayOf(
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    )
                                }
                                runCatching { grant.launch(toRequest) }
                                    .onFailure { gate?.clearSuppressedStopLock() }
                            }) { Text("授权系统识别 Wi-Fi 与基站") }
                        }
                    }
                }

                TonalSectionCard(
                    title = "每周课表与加密名称摘要",
                    subtitle = "课表时段优先切换至 32 kbps 课堂清晰模式；名称字段仅存 SHA-256 摘要，留空保留现有规则。"
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusBadge(
                            label = if (current.privateWifi != null) "隐私 Wi-Fi：已设" else "隐私 Wi-Fi：未设",
                            tone = if (current.privateWifi != null) BadgeTone.Primary else BadgeTone.Neutral
                        )
                        StatusBadge(
                            label = if (current.classroomWifi != null) "课堂 Wi-Fi：已设" else "课堂 Wi-Fi：未设",
                            tone = if (current.classroomWifi != null) BadgeTone.Secondary else BadgeTone.Neutral
                        )
                        StatusBadge(
                            label = if (current.classroomDevice != null) "课堂蓝牙：已设" else "课堂蓝牙：未设",
                            tone = if (current.classroomDevice != null) BadgeTone.Secondary else BadgeTone.Neutral
                        )
                    }
                    OutlinedTextField(
                        value = schedule,
                        onValueChange = { schedule = it },
                        label = { Text("每周课表 · 最多 32 行") },
                        supportingText = { Text("周一到周日用 1–7，每行如 1 08:00-09:30") },
                        minLines = 2,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = privacy,
                        onValueChange = { privacy = it },
                        label = { Text("隐私 Wi-Fi（留空保持现有摘要）") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = classroom,
                        onValueChange = { classroom = it },
                        label = { Text("课堂 Wi-Fi（留空保持现有摘要）") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = accessory,
                        onValueChange = { accessory = it },
                        label = { Text("课堂蓝牙设备（留空保持现有摘要）") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (current.privateWifi != null || current.classroomWifi != null || current.classroomDevice != null) {
                        TextButton(onClick = {
                            rules = current.copy(privateWifi = null, classroomWifi = null, classroomDevice = null)
                            feedback = "已标记清除名称摘要，点击保存后生效" to BadgeTone.Warning
                        }) { Text("清除已保存的名称摘要") }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
