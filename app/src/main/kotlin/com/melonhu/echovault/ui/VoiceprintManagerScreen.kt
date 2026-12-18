package com.melonhu.echovault.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.storage.Voice
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun VoiceprintManagerSubpage(
    vm: TimelineViewModel,
    onBack: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var profiles by remember { mutableStateOf<List<Voice>>(emptyList()) }
    var counts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var expandedLabel by remember { mutableStateOf<String?>(null) }
    val boundCache = remember { mutableStateMapOf<String, List<SqlcipherSegmentStore.BoundSpeakerSegment>>() }
    var loadingBoundFor by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Voice?>(null) }
    var feedback by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }

    suspend fun reloadProfiles(refreshLabel: String? = null) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val storage = StorageTierManager.create(context)
                storage.requireCeAvailable()
                SqlcipherSegmentStore(context, storage).use { db ->
                    val list = db.speakers.list().sortedWith(compareByDescending<Voice> { it.self }.thenBy { it.label })
                    val map = db.boundSegmentCountsBySpeaker()
                    val bound = refreshLabel?.let { db.segmentsForSpeaker(it) }
                    Triple(list, map, bound)
                }
            }
        }
        loading = false
        loaded.onSuccess { (list, map, bound) ->
            profiles = list
            counts = map
            if (refreshLabel != null && bound != null) {
                boundCache[refreshLabel] = bound
            }
        }.onFailure {
            feedback = "暂时无法读取加密声纹库" to BadgeTone.Error
        }
    }

    suspend fun loadBoundSegments(label: String) {
        loadingBoundFor = label
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val storage = StorageTierManager.create(context)
                storage.requireCeAvailable()
                SqlcipherSegmentStore(context, storage).use { db ->
                    db.segmentsForSpeaker(label)
                }
            }
        }
        loaded.onSuccess { segments ->
            boundCache[label] = segments
        }.onFailure {
            feedback = "暂时无法读取该声纹绑定的录音" to BadgeTone.Error
        }
        if (loadingBoundFor == label) loadingBoundFor = null
    }

    LaunchedEffect(Unit) { reloadProfiles() }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("删除声纹「${target.label}」？") },
            text = {
                Text("将移除声纹特征并清除说话人标记，原录音与转写保留。")
            },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        if (busy) return@Button
                        confirmDelete = null
                        busy = true
                        scope.launch {
                            try {
                                val removed = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val storage = StorageTierManager.create(context)
                                        storage.requireCeAvailable()
                                        val prefs = context.getSharedPreferences("speaker", 0)
                                        SqlcipherSegmentStore(context, storage).use { db ->
                                            val count = db.speakers.remove(target.label)
                                            val remaining = db.speakers.list()
                                            if (remaining.isEmpty()) {
                                                prefs.edit()
                                                    .putBoolean("knownOnly", false)
                                                    .putBoolean("redactUnenrolledAudio", false)
                                                    .commit()
                                            }
                                            count > 0
                                        }
                                    }.getOrDefault(false)
                                }
                                if (removed) {
                                    boundCache.remove(target.label)
                                    if (expandedLabel == target.label) expandedLabel = null
                                    reloadProfiles()
                                    onChanged()
                                    feedback = "已删除声纹「${target.label}」" to BadgeTone.Success
                                } else {
                                    feedback = "删除声纹失败" to BadgeTone.Error
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }

    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("管理声纹") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    StatusBadge(
                        label = "${profiles.size} 个声纹",
                        tone = if (profiles.isNotEmpty()) BadgeTone.Primary else BadgeTone.Neutral
                    )
                    Spacer(Modifier.size(12.dp))
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
        ) {
            androidx.compose.animation.AnimatedContent(
                targetState = loading && profiles.isEmpty(),
                transitionSpec = {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140))
                },
                modifier = Modifier.fillMaxSize(),
                label = "voiceprintLoading"
            ) { isLoading ->
                if (isLoading) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        com.melonhu.echovault.ui.components.TonalSectionCard(
                            title = "声纹档案",
                            subtitle = "正在读取加密声纹列表",
                            icon = Icons.Outlined.Person
                        ) {
                            com.melonhu.echovault.ui.components.VaultAcousticLoader("正在加载已登记声纹…")
                            com.melonhu.echovault.ui.components.VaultSkeletonLines(lines = 3)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            horizontal = VaultDimens.ScreenHorizontal,
                            vertical = 10.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        feedback?.let { (msg, tone) ->
                            item(key = "feedback") {
                                InlineStatusBanner(
                                    message = msg,
                                    icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                                    tone = tone
                                )
                            }
                        }

                        if (profiles.isEmpty()) {
                            item(key = "empty") {
                                EmptyStateCard(
                                    icon = Icons.Outlined.GraphicEq,
                                    title = "尚未登记声纹",
                            subtitle = "在收藏录音详情页长按 ≥1 秒气泡可登记声纹。"
                        )
                    }
                } else {
                    item(key = "guide") {
                        Text(
                            text = "点按卡片展开绑定录音，可切换「我」或解绑。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(profiles, key = { it.label }) { voice ->
                    val isExpanded = expandedLabel == voice.label
                    val boundCount = counts[voice.label] ?: 0
                    val boundList = boundCache[voice.label]

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (voice.self) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Header row: click to expand bound recordings
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isExpanded) {
                                            expandedLabel = null
                                        } else {
                                            expandedLabel = voice.label
                                            scope.launch { loadBoundSegments(voice.label) }
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SpeakerAvatar(
                                    speaker = if (voice.self) "本人 · ${voice.label}" else "已授权 · ${voice.label}",
                                    isSelf = voice.self
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = voice.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (voice.self) {
                                            StatusBadge(label = "我", icon = Icons.Outlined.Person, tone = BadgeTone.Primary)
                                        }
                                    }
                                    Text(
                                        text = "${voice.count} 条样本 · 绑定 $boundCount 段录音",
                                        style = MaterialTheme.typography.bodySmall.tabular(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = if (isExpanded) "收起绑定音频" else "展开绑定音频",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Action bar: Toggle "我" & Delete voiceprint
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .padding(bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (voice.self) {
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = {
                                            if (busy) return@OutlinedButton
                                            busy = true
                                            scope.launch {
                                                try {
                                                    val ok = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            val storage = StorageTierManager.create(context)
                                                            storage.requireCeAvailable()
                                                            SqlcipherSegmentStore(context, storage).use { db ->
                                                                db.speakers.setSelf(voice.label, false)
                                                            }
                                                        }.getOrDefault(false)
                                                    }
                                                    if (ok) {
                                                        boundCache.clear()
                                                        reloadProfiles(if (isExpanded) voice.label else null)
                                                        onChanged()
                                                        feedback = "已取消「${voice.label}」的本人身份" to BadgeTone.Success
                                                    } else {
                                                        feedback = "更新身份失败" to BadgeTone.Error
                                                    }
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("取消设为「我」")
                                    }
                                } else {
                                    FilledTonalButton(
                                        enabled = !busy,
                                        onClick = {
                                            if (busy) return@FilledTonalButton
                                            busy = true
                                            scope.launch {
                                                try {
                                                    val ok = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            val storage = StorageTierManager.create(context)
                                                            storage.requireCeAvailable()
                                                            SqlcipherSegmentStore(context, storage).use { db ->
                                                                db.speakers.setSelf(voice.label, true)
                                                            }
                                                        }.getOrDefault(false)
                                                    }
                                                    if (ok) {
                                                        boundCache.clear()
                                                        reloadProfiles(if (isExpanded) voice.label else null)
                                                        onChanged()
                                                        feedback = "已将「${voice.label}」设为「我」" to BadgeTone.Success
                                                    } else {
                                                        feedback = "设置本人身份失败" to BadgeTone.Error
                                                    }
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("设为「我」")
                                    }
                                }

                                TextButton(
                                    enabled = !busy,
                                    onClick = { if (!busy) confirmDelete = voice },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.size(4.dp))
                                    Text("删除声纹", color = MaterialTheme.colorScheme.error)
                                }
                            }

                            // Expandable list of bound recordings for this voiceprint
                            AnimatedVisibility(
                                visible = isExpanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp)
                                        .padding(bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    VaultDivider()
                                    if (loadingBoundFor == voice.label && boundList == null) {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
                                    } else if (boundList.isNullOrEmpty()) {
                                        Text(
                                            text = "暂无绑定的历史录音片段（后续转写识别到此人后会自动关联）",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "已绑定的录音（${boundList.size}）· 点击回听或取消绑定",
                                            style = MaterialTheme.typography.labelMedium.tabular(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        boundList.forEach { seg ->
                                            Surface(
                                                onClick = { vm.open(seg.record, seg.firstOffsetMs) },
                                                shape = MaterialTheme.shapes.medium,
                                                color = MaterialTheme.colorScheme.surfaceContainer,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.PlayCircle,
                                                        contentDescription = "播放该录音",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = dateFormat.format(Date(seg.record.startEpochMs)),
                                                                style = MaterialTheme.typography.labelMedium.tabular()
                                                            )
                                                            StatusBadge(
                                                                label = "${sourceDisplayLabel(seg.record.sourceType)} · ${seg.utteranceCount} 句",
                                                                tone = BadgeTone.Secondary
                                                            )
                                                        }
                                                        if (seg.excerpt.isNotBlank()) {
                                                            Text(
                                                                text = seg.excerpt,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    TextButton(
                                                        enabled = !busy,
                                                        onClick = {
                                                            if (busy) return@TextButton
                                                            busy = true
                                                            scope.launch {
                                                                try {
                                                                    val unbound = withContext(Dispatchers.IO) {
                                                                        runCatching {
                                                                            val storage = StorageTierManager.create(context)
                                                                            storage.requireCeAvailable()
                                                                            SqlcipherSegmentStore(context, storage).use { db ->
                                                                                db.unbindSpeakerFromSegment(
                                                                                    seg.record.segmentUuid,
                                                                                    voice.label
                                                                                )
                                                                            }
                                                                        }.getOrDefault(0)
                                                                    }
                                                                    if (unbound > 0) {
                                                                        reloadProfiles(voice.label)
                                                                        onChanged()
                                                                        feedback = "已取消该录音与「${voice.label}」的绑定" to BadgeTone.Success
                                                                    } else {
                                                                        feedback = "取消绑定失败" to BadgeTone.Error
                                                                    }
                                                                } finally {
                                                                    busy = false
                                                                }
                                                            }
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Outlined.LinkOff,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Spacer(Modifier.size(3.dp))
                                                        Text("解绑")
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

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(16.dp))
                }
            }
                }
            }
        }
    }
}
