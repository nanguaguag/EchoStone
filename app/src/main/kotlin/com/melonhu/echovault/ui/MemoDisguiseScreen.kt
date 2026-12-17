package com.melonhu.echovault.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal data class MemoNote(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val body: String = "",
    val category: String = "日常",
    val pinned: Boolean = false,
    val checklistMode: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

internal object MemoStore {
    private const val FILE_NAME = "memo_notes.json"
    private val fileLock = Any()
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val categories = listOf("日常", "工作", "灵感", "清单")

    private fun parseNotes(file: File): List<MemoNote>? {
        if (!file.isFile) return null
        return runCatching {
            val array = JSONArray(file.readText())
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                MemoNote(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    title = o.optString("title"),
                    body = o.optString("body"),
                    category = o.optString("category", "日常").ifBlank { "日常" },
                    pinned = o.optBoolean("pinned", false),
                    checklistMode = o.optBoolean("checklist", false),
                    updatedAtMs = o.optLong("updated", System.currentTimeMillis())
                )
            }.sortedWith(compareByDescending<MemoNote> { it.pinned }.thenByDescending { it.updatedAtMs })
        }.getOrNull()
    }

    fun load(context: Context): List<MemoNote> = synchronized(fileLock) {
        val dir = context.filesDir ?: return emptyList()
        val file = File(dir, FILE_NAME)
        val backup = File(dir, "$FILE_NAME.bak")
        if (file.isFile) {
            parseNotes(file)?.let { return it }
            // Preserve the corrupted JSON without clobbering the healthy backup.
            val corrupt = File(dir, "$FILE_NAME.corrupt")
            runCatching {
                Files.move(
                    file.toPath(),
                    corrupt.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        }
        val restored = parseNotes(backup)
        if (restored != null) {
            runCatching {
                Files.copy(backup.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return restored
        }
        return emptyList()
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val dir = target.parentFile ?: return
        Files.createDirectories(dir.toPath())
        val tmp = File(dir, "${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Exception) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    fun save(context: Context, notes: List<MemoNote>) = synchronized(fileLock) {
        runCatching {
            val dir = context.filesDir ?: return@synchronized
            val array = JSONArray()
            notes.forEach { n ->
                array.put(
                    JSONObject()
                        .put("id", n.id)
                        .put("title", n.title)
                        .put("body", n.body)
                        .put("category", n.category)
                        .put("pinned", n.pinned)
                        .put("checklist", n.checklistMode)
                        .put("updated", n.updatedAtMs)
                )
            }
            val bytes = array.toString().toByteArray(Charsets.UTF_8)
            val target = File(dir, FILE_NAME)
            if (target.isFile && parseNotes(target) != null) {
                writeAtomically(File(dir, "$FILE_NAME.bak"), target.readBytes())
            }
            writeAtomically(target, bytes)
        }
    }

    fun persistAsync(context: Context, notes: List<MemoNote>) {
        val appContext = context.applicationContext
        val snapshot = notes.toList()
        persistScope.launch { save(appContext, snapshot) }
    }

    fun wipe(context: Context): Boolean = synchronized(fileLock) {
        var ok = true
        val filesDir = context.filesDir ?: return true
        filesDir.listFiles()
            ?.filter {
                it.isFile && (it.name == FILE_NAME || it.name.startsWith("$FILE_NAME."))
            }
            ?.forEach { file ->
                if (runCatching { com.melonhu.echovault.storage.RecentAudioShredder.wipe(file) }.isFailure) {
                    ok = false
                }
            }
        return ok
    }
}

private val memoTimeFmt = DateTimeFormatter.ofPattern("MM 月 dd 日 HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun MemoDisguiseScreen(
    decoyOnly: Boolean,
    onEnterVault: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var notes by remember(decoyOnly) { mutableStateOf<List<MemoNote>>(emptyList()) }
    var editing by remember(decoyOnly) { mutableStateOf<MemoNote?>(null) }
    var searchFocused by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("全部") }

    BackHandler(enabled = editing == null && (query.isNotEmpty() || searchFocused)) {
        query = ""
        searchFocused = false
        focusManager.clearFocus()
    }

    LaunchedEffect(decoyOnly) {
        if (!decoyOnly) {
            notes = withContext(Dispatchers.IO) { MemoStore.load(context) }
        }
    }

    fun persist(next: List<MemoNote>) {
        val sorted = next.sortedWith(compareByDescending<MemoNote> { it.pinned }.thenByDescending { it.updatedAtMs })
        notes = sorted
        if (!decoyOnly) {
            MemoStore.persistAsync(context, sorted)
        }
    }

    fun upsertNote(note: MemoNote) {
        val cleanTitle = note.title.trim()
        val cleanBody = note.body.trimEnd()
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) {
            persist(notes.filterNot { it.id == note.id })
        } else {
            val stamped = note.copy(title = cleanTitle, body = cleanBody, updatedAtMs = System.currentTimeMillis())
            persist(notes.filterNot { it.id == stamped.id } + stamped)
        }
    }

    AnimatedContent(
        targetState = editing,
        transitionSpec = { slideFadeSpec(forward = targetState != null) },
        contentKey = { it?.id ?: "memo_list" },
        label = "备忘录页面切换"
    ) { activeNote ->
        if (activeNote != null) {
            MemoEditorScreen(
                initial = activeNote,
                onAutoSave = { draft -> upsertNote(draft) },
                onSaveAndBack = { updated ->
                    upsertNote(updated)
                    editing = null
                },
                onDelete = { id ->
                    persist(notes.filterNot { it.id == id })
                    editing = null
                }
            )
        } else {
            val filtered = remember(notes, query, selectedFilter) {
                val q = query.trim().lowercase()
                notes.filter { note ->
                    val filterOk = when (selectedFilter) {
                        "全部" -> true
                        "置顶" -> note.pinned
                        else -> note.category == selectedFilter
                    }
                    val queryOk = q.isEmpty() ||
                        note.title.lowercase().contains(q) ||
                        note.body.lowercase().contains(q)
                    filterOk && queryOk
                }
            }

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("备忘录", style = MaterialTheme.typography.headlineSmall)
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = "${notes.size} 条",
                                        style = MaterialTheme.typography.labelSmall.tabular(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    )
                },
                floatingActionButton = {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shadowElevation = 6.dp,
                        tonalElevation = 3.dp,
                        modifier = Modifier
                            .navigationBarsPadding()
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .combinedClickable(
                                role = Role.Button,
                                onClick = {
                                    editing = MemoNote(
                                        category = if (selectedFilter in MemoStore.categories) selectedFilter else "日常",
                                        checklistMode = selectedFilter == "清单"
                                    )
                                },
                                onLongClick = {
                                    if (!decoyOnly) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onEnterVault()
                                    }
                                }
                            )
                            .semantics { contentDescription = "新建备忘录" }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(26.dp))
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
                    val searchBorderColor by animateColorAsState(
                        targetValue = if (searchFocused) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        },
                        label = "memoSearchBorder"
                    )
                    val searchContainerColor by animateColorAsState(
                        targetValue = if (searchFocused) {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        label = "memoSearchContainer"
                    )
                    Surface(
                        shape = CircleShape,
                        color = searchContainerColor,
                        border = BorderStroke(1.dp, searchBorderColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (searchFocused || query.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        query = ""
                                        searchFocused = false
                                        focusManager.clearFocus()
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = "退出搜索",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                Icon(
                                    Icons.Outlined.Search,
                                    contentDescription = null,
                                    modifier = Modifier.padding(start = 4.dp).size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = "搜索备忘录…",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                        maxLines = 1
                                    )
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { searchFocused = it.isFocused }
                                )
                            }
                            AnimatedVisibility(
                                visible = query.isNotEmpty(),
                                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                                exit = fadeOut() + scaleOut(targetScale = 0.85f)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${filtered.size}",
                                        style = MaterialTheme.typography.labelSmall.tabular(),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    IconButton(
                                        onClick = { query = "" },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "清空搜索",
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val filters = listOf("全部", "置顶") + MemoStore.categories
                        filters.forEach { tag ->
                            FilterChip(
                                selected = selectedFilter == tag,
                                onClick = { selectedFilter = tag },
                                label = { Text(tag) }
                            )
                        }
                    }

                    if (filtered.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            EmptyStateCard(
                                icon = Icons.Outlined.EditNote,
                                title = if (notes.isEmpty()) "还没有备忘录" else "没有匹配的笔记",
                                subtitle = if (notes.isEmpty()) "轻点右下角「+」记录想法、待办或随手记。"
                                else "尝试更换关键词或切换到「全部」分类。"
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(top = 2.dp, bottom = 96.dp)
                        ) {
                            items(filtered, key = { it.id }) { note ->
                                MemoNoteCard(
                                    note = note,
                                    onClick = { editing = note },
                                    onTogglePin = {
                                        persist(notes.map {
                                            if (it.id == note.id) it.copy(pinned = !it.pinned) else it
                                        })
                                    },
                                    modifier = Modifier.animateItem()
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
private fun MemoNoteCard(
    note: MemoNote,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when (note.category) {
        "工作" -> MaterialTheme.colorScheme.primary
        "灵感" -> MaterialTheme.colorScheme.tertiary
        "清单" -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outline
    }
    val preview = remember(note.body, note.checklistMode) {
        if (!note.checklistMode) note.body
        else note.body.lines().filter { it.isNotBlank() }.take(3).joinToString("\n") { line ->
            when {
                line.startsWith("[x] ") -> "✓ ${line.removePrefix("[x] ")}"
                line.startsWith("[ ] ") -> "○ ${line.removePrefix("[ ] ")}"
                else -> "○ $line"
            }
        }
    }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (note.pinned) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (note.pinned) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(VaultDimens.CardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                    Text(
                        text = note.title.ifBlank { note.body.lineSequence().firstOrNull { it.isNotBlank() } ?: "无标题备忘录" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onTogglePin, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (note.pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (note.pinned) "取消置顶" else "置顶",
                        modifier = Modifier.size(18.dp),
                        tint = if (note.pinned) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (preview.isNotBlank()) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = note.category + if (note.checklistMode) " · 清单" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent
                )
                Text(
                    text = memoTimeFmt.format(Instant.ofEpochMilli(note.updatedAtMs)),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemoEditorScreen(
    initial: MemoNote,
    onAutoSave: (MemoNote) -> Unit,
    onSaveAndBack: (MemoNote) -> Unit,
    onDelete: (String) -> Unit
) {
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var body by remember(initial.id) { mutableStateOf(initial.body) }
    var category by remember(initial.id) { mutableStateOf(initial.category) }
    var pinned by remember(initial.id) { mutableStateOf(initial.pinned) }
    var checklistMode by remember(initial.id) { mutableStateOf(initial.checklistMode) }
    var newCheckItem by remember(initial.id) { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    fun currentDraft(): MemoNote {
        val mergedBody = if (checklistMode && newCheckItem.isNotBlank()) {
            (if (body.isBlank()) "" else "$body\n") + "[ ] ${newCheckItem.trim()}"
        } else body
        return initial.copy(
            title = title,
            body = mergedBody,
            category = category,
            pinned = pinned,
            checklistMode = checklistMode
        )
    }

    LaunchedEffect(initial.id, title, body, category, pinned, checklistMode) {
        val draft = initial.copy(
            title = title,
            body = body,
            category = category,
            pinned = pinned,
            checklistMode = checklistMode
        )
        if (draft != initial && (draft.title.isNotBlank() || draft.body.isNotBlank())) {
            delay(600)
            onAutoSave(draft)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        val draft = currentDraft()
        if (draft != initial && (draft.title.isNotBlank() || draft.body.isNotBlank())) {
            onAutoSave(draft)
        }
    }

    fun saveAndExit() {
        onSaveAndBack(currentDraft())
    }

    BackHandler(onBack = ::saveAndExit)

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这条备忘录？") },
            text = { Text("删除后无法恢复。") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        onDelete(initial.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(if (initial.title.isBlank() && initial.body.isBlank()) "新建备忘录" else "编辑备忘录") },
                navigationIcon = {
                    IconButton(onClick = ::saveAndExit) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "保存并返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        checklistMode = !checklistMode
                        if (checklistMode) {
                            body = body.lines().filter { it.isNotBlank() }.joinToString("\n") { line ->
                                if (line.startsWith("[x] ") || line.startsWith("[ ] ")) line else "[ ] $line"
                            }
                        } else {
                            body = body.lines().joinToString("\n") { line ->
                                line.removePrefix("[x] ").removePrefix("[ ] ")
                            }
                        }
                    }) {
                        Icon(
                            Icons.Outlined.CheckBox,
                            contentDescription = "切换清单模式",
                            tint = if (checklistMode) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { pinned = !pinned }) {
                        Icon(
                            if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            contentDescription = if (pinned) "取消置顶" else "置顶",
                            tint = if (pinned) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "删除")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MemoStore.categories.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat) }
                    )
                }
            }

            BasicTextField(
                value = title,
                onValueChange = { title = it.take(80) },
                textStyle = MaterialTheme.typography.headlineSmall.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
                decorationBox = { inner ->
                    if (title.isEmpty()) {
                        Text(
                            "标题",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                    inner()
                },
                modifier = Modifier.fillMaxWidth()
            )

            if (checklistMode) {
                val lines = body.lines().filter { it.isNotBlank() }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    lines.forEachIndexed { idx, line ->
                        val checked = line.startsWith("[x] ")
                        val text = line.removePrefix("[x] ").removePrefix("[ ] ")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { next ->
                                    val updated = lines.toMutableList()
                                    updated[idx] = (if (next) "[x] " else "[ ] ") + text
                                    body = updated.joinToString("\n")
                                }
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyLarge,
                                textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                val updated = lines.toMutableList()
                                updated.removeAt(idx)
                                body = updated.joinToString("\n")
                            }) {
                                Icon(Icons.Outlined.Close, contentDescription = "移除", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = newCheckItem,
                            onValueChange = { newCheckItem = it.take(120) },
                            placeholder = { Text("添加待办项…") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val item = newCheckItem.trim()
                                if (item.isNotEmpty()) {
                                    body = (if (body.isBlank()) "" else "$body\n") + "[ ] $item"
                                    newCheckItem = ""
                                }
                            },
                            enabled = newCheckItem.isNotBlank()
                        ) { Text("添加") }
                    }
                }
            } else {
                BasicTextField(
                    value = body,
                    onValueChange = { body = it },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        if (body.isEmpty()) {
                            Text(
                                "写点什么…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        }
                        inner()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
