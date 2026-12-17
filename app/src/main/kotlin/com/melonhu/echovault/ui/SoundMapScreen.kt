package com.melonhu.echovault.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.audio.PlaceSampler
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.EmptyStateCard
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

private const val TILE_SIZE_PX = 256.0
internal const val DEFAULT_SOUND_MAP_ZOOM = 17f
internal const val DEFAULT_SOUND_MAP_STREET_TILES = true
private val SOUND_MAP_RANGES = listOf(1 to "近 1 天", 7 to "近 7 天", 30 to "近 30 天", 0 to "全部")

internal object SlippyTileCache {
    private val memory = object : android.util.LruCache<String, ImageBitmap>(64) {}

    fun clearMemory() = memory.evictAll()

    fun getCached(z: Int, x: Int, y: Int): ImageBitmap? = memory.get("$z/$x/$y")

    suspend fun load(context: Context, z: Int, x: Int, y: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$z/$x/$y"
        memory.get(key)?.let { return@withContext it }
        val dir = File(context.cacheDir, "osm_tiles").apply { mkdirs() }
        val file = File(dir, "${z}_${x}_${y}.png")
        val bmp: Bitmap? = if (file.isFile && file.length() > 100L) {
            runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
        } else {
            runCatching {
                val conn = (URL("https://tile.openstreetmap.org/$z/$x/$y.png").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "EchoStone/0.4 (+https://github.com/nanguaguag/EchoStone)")
                }
                try {
                    if (conn.responseCode == 200) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        if (bytes.size in 100..512_000) {
                            file.writeBytes(bytes)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        } else null
                    } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
        bmp?.asImageBitmap()?.also { memory.put(key, it) }
    }
}

internal fun latLonToWorldPx(lat: Double, lon: Double, zoom: Float): Pair<Double, Double> {
    val scale = TILE_SIZE_PX * 2.0.pow(zoom.toDouble())
    val clampedLat = lat.coerceIn(-85.0511, 85.0511)
    val rad = clampedLat * PI / 180.0
    val x = (lon + 180.0) / 360.0 * scale
    val y = (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * scale
    return x to y
}

internal fun worldPxToLatLon(wx: Double, wy: Double, zoom: Float): Pair<Double, Double> {
    val scale = TILE_SIZE_PX * 2.0.pow(zoom.toDouble())
    val lon = (wx / scale) * 360.0 - 180.0
    val n = PI - 2.0 * PI * (wy / scale)
    val lat = (180.0 / PI) * atan(sinh(n))
    return lat.coerceIn(-85.0511, 85.0511) to lon.coerceIn(-180.0, 180.0)
}

internal fun soundMapMetersPerPixel(lat: Double, zoom: Float): Double =
    156543.03392 * cos(lat * PI / 180.0) / 2.0.pow(zoom.toDouble())

internal fun formatSoundMapScale(meters: Double): String = when {
    meters >= 1000.0 -> "${"%.1f".format(meters / 1000.0).removeSuffix(".0")} km"
    meters >= 100.0 -> "${(meters / 50.0).roundToInt() * 50} m"
    else -> "${meters.roundToInt().coerceAtLeast(10)} m"
}

private fun buildPlaceLabels(
    keys: List<String>,
    points: List<SqlcipherSegmentStore.SoundMapPoint>
): Map<String, String> {
    val ordered = (points.filter { it.lat != null && it.lon != null }.map { it.key } + keys + points.map { it.key }).distinct()
    return ordered.mapIndexed { idx, k ->
        k to ((if (k.startsWith("w")) "隐私网络 " else "地点足迹 ") + (idx + 1))
    }.toMap()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SoundMapScreen(
    keys: List<String>,
    vm: TimelineViewModel,
    filters: SearchFilters,
    onOpenSoundMapSettings: () -> Unit = {},
    onOpenFullScreenMap: (selectedKey: String?, days: Int, streetTiles: Boolean) -> Unit = { _, _, _ -> }
) {
    var show by remember { mutableStateOf(false) }

    if (filters.cell != null) {
        InputChip(
            selected = true,
            onClick = { show = true },
            label = { Text("地点 · 已选") },
            leadingIcon = { Icon(Icons.Outlined.LocationOn, null, Modifier.size(16.dp)) },
            trailingIcon = {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable { vm.filters(filters.atPlace(null)) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "清除地点筛选",
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        )
    } else {
        AssistChip(
            onClick = { show = true },
            label = { Text("地点") },
            leadingIcon = { Icon(Icons.Outlined.LocationOn, null, Modifier.size(16.dp)) }
        )
    }

    if (!show) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var key by remember(keys) { mutableStateOf(filters.cell?.takeIf { it in keys } ?: keys.firstOrNull()) }
    var days by remember { mutableIntStateOf(7) }
    var points by remember { mutableStateOf<List<SqlcipherSegmentStore.SoundMapPoint>>(emptyList()) }
    // Keep previous rows across key/days transitions to avoid bottom-sheet height collapse flicker.
    var rows by remember { mutableStateOf<List<SegmentRecord>>(emptyList()) }
    var initialized by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var mapHint by remember { mutableStateOf<String?>(null) }
    var useStreetTiles by remember { mutableStateOf(DEFAULT_SOUND_MAP_STREET_TILES) }
    var anchorTick by remember { mutableIntStateOf(0) }

    val geoPoints = remember(points) { points.filter { it.lat != null && it.lon != null } }

    LaunchedEffect(days, anchorTick) {
        val loadedPoints = runCatching { vm.soundMapPoints(days) }.getOrDefault(emptyList())
        points = loadedPoints
        val loadedGeo = loadedPoints.filter { it.lat != null && it.lon != null }
        if (key == null || (key !in keys && loadedPoints.none { it.key == key })) {
            key = loadedGeo.firstOrNull()?.key ?: loadedPoints.firstOrNull()?.key ?: keys.firstOrNull()
        } else if (filters.cell == null && loadedGeo.isNotEmpty() && loadedGeo.none { it.key == key }) {
            // Prefer focusing a geo-tagged footprint when no explicit place filter is active.
            key = loadedGeo.first().key
        }
    }

    LaunchedEffect(key, days) {
        val selected = key
        if (selected == null) {
            rows = emptyList()
            loading = false
            initialized = true
            return@LaunchedEffect
        }
        loading = true
        failed = false
        try {
            rows = vm.places(selected, days)
            initialized = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = { show = false },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VaultDimens.ScreenHorizontal)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("声音地图", style = MaterialTheme.typography.headlineSmall)
                if (keys.isNotEmpty() || geoPoints.isNotEmpty()) {
                    StatusBadge(
                        label = if (geoPoints.isNotEmpty()) "${geoPoints.size} 处地图足迹" else "暂无坐标足迹",
                        tone = if (geoPoints.isNotEmpty()) BadgeTone.Primary else BadgeTone.Neutral
                    )
                }
            }

            if (keys.isEmpty() && points.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.LocationOn,
                    title = "还没有地点足迹",
                    subtitle = "点击下方按钮将直达「声音地图与位置授权」，开启开关并授权后即可按地点与时间范围查看声学地图。",
                    action = {
                        Button(onClick = {
                            show = false
                            onOpenSoundMapSettings()
                        }) { Text("前往开启") }
                    }
                )
                return@Column
            }

            // Time range selector (applies to both map pins and list)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for ((n, label) in SOUND_MAP_RANGES) {
                    FilterChip(
                        selected = days == n,
                        onClick = { days = n },
                        label = { Text(label) }
                    )
                }
            }

            val labelByKey = remember(keys, points) { buildPlaceLabels(keys, points) }

            // Built-in interactive Sound Map canvas (only plots real geo-tagged points; never legacy hashed cells)
            BuiltInSoundMapCanvas(
                geoPoints = geoPoints,
                selectedKey = key,
                labelByKey = labelByKey,
                useStreetTiles = useStreetTiles,
                isFullscreen = false,
                onToggleStreetTiles = { useStreetTiles = !useStreetTiles },
                onSelectPoint = { selectedKey -> key = selectedKey },
                onAnchorCurrent = {
                    val target = key ?: return@BuiltInSoundMapCanvas
                    scope.launch {
                        val anchored = vm.anchorPlaceToCurrentLocation(target)
                        if (anchored != null) {
                            mapHint = "已将「${labelByKey[target] ?: "此地点"}」锚定到当前位置"
                            anchorTick++
                        } else {
                            mapHint = "暂未获取到当前位置，请确认已开启定位权限与系统定位"
                        }
                    }
                },
                onToggleFullscreen = {
                    show = false
                    onOpenFullScreenMap(key, days, useStreetTiles)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
            )

            mapHint?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Geo-tagged places first; legacy cell/Wi-Fi places remain filterable below without fake map pins.
            val chipKeys = remember(geoPoints, keys) {
                (geoPoints.map { it.key } + keys).distinct()
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                chipKeys.forEach { place ->
                    val pt = points.firstOrNull { it.key == place }
                    val count = pt?.count
                    val baseLabel = labelByKey[place] ?: place
                    FilterChip(
                        selected = place == key,
                        onClick = { key = place },
                        label = {
                            Text(
                                text = if (count != null && count > 0) "$baseLabel · $count" else baseLabel,
                                style = MaterialTheme.typography.labelLarge.tabular()
                            )
                        }
                    )
                }
            }

            val isApplied = key != null && key == filters.cell
            if (isApplied) {
                OutlinedButton(
                    onClick = {
                        vm.filters(filters.atPlace(null))
                        show = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("取消地点筛选") }
            } else {
                Button(
                    onClick = {
                        vm.filters(filters.atPlace(key))
                        show = false
                    },
                    enabled = key != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("筛选此地点") }
            }

            // Steady-height list section with non-collapsing loading bar (eliminates flicker)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(216.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (loading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    } else {
                        Spacer(Modifier.height(2.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    when {
                        failed -> InlineStatusBanner("无法读取加密索引", icon = Icons.Outlined.Info, tone = BadgeTone.Error)
                        !initialized -> Box(Modifier.fillMaxSize())
                        rows.isEmpty() -> EmptyStateCard(
                            icon = Icons.Outlined.LocationOn,
                            title = if (days > 0) "近 $days 天在此地点暂无录音" else "此地点暂无录音",
                            subtitle = "可切换更长时间范围或在地图上点选其他地点足迹。"
                        )
                        else -> {
                            Text(
                                text = "最近 ${rows.size} 条记录 · 点选回听",
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                            val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 4.dp)
                            ) {
                                items(rows, key = { it.segmentUuid }) { row ->
                                    Surface(
                                        onClick = { show = false; vm.open(row, 0L) },
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(
                                                    format.format(Date(row.startEpochMs)),
                                                    style = MaterialTheme.typography.bodyMedium.tabular()
                                                )
                                                StatusBadge(sourceDisplayLabel(row.sourceType), tone = BadgeTone.Secondary)
                                            }
                                            Icon(
                                                Icons.Outlined.PlayCircle,
                                                contentDescription = "播放",
                                                tint = MaterialTheme.colorScheme.primary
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenSoundMapSubpage(
    initialKey: String?,
    initialDays: Int,
    initialStreetTiles: Boolean,
    keys: List<String>,
    filters: SearchFilters,
    vm: TimelineViewModel,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var key by remember(initialKey) { mutableStateOf(initialKey ?: filters.cell ?: keys.firstOrNull()) }
    var days by remember(initialDays) { mutableIntStateOf(initialDays) }
    var useStreetTiles by remember(initialStreetTiles) { mutableStateOf(initialStreetTiles) }
    var points by remember { mutableStateOf<List<SqlcipherSegmentStore.SoundMapPoint>>(emptyList()) }
    var rows by remember { mutableStateOf<List<SegmentRecord>>(emptyList()) }
    var loadingRows by remember { mutableStateOf(false) }
    var expandList by remember { mutableStateOf(false) }
    var mapHint by remember { mutableStateOf<String?>(null) }
    var anchorTick by remember { mutableIntStateOf(0) }

    val geoPoints = remember(points) { points.filter { it.lat != null && it.lon != null } }
    val labelByKey = remember(keys, points) { buildPlaceLabels(keys, points) }

    LaunchedEffect(days, anchorTick) {
        val loaded = runCatching { vm.soundMapPoints(days) }.getOrDefault(emptyList())
        points = loaded
        val loadedGeo = loaded.filter { it.lat != null && it.lon != null }
        if (key == null || (key !in keys && loaded.none { it.key == key })) {
            key = loadedGeo.firstOrNull()?.key ?: loaded.firstOrNull()?.key ?: keys.firstOrNull()
        }
    }

    LaunchedEffect(key, days) {
        val selected = key
        if (selected == null) {
            rows = emptyList()
            loadingRows = false
            return@LaunchedEffect
        }
        loadingRows = true
        rows = runCatching { vm.places(selected, days) }.getOrDefault(emptyList())
        loadingRows = false
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("声音地图") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    StatusBadge(
                        label = if (geoPoints.isNotEmpty()) "${geoPoints.size} 处足迹" else "无坐标足迹",
                        tone = if (geoPoints.isNotEmpty()) BadgeTone.Primary else BadgeTone.Neutral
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
            // Compact time range strip above the full-bleed map
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for ((n, label) in SOUND_MAP_RANGES) {
                    FilterChip(
                        selected = days == n,
                        onClick = { days = n },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors()
                    )
                }
            }

            // Full-bleed map area filling all remaining screen height
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                BuiltInSoundMapCanvas(
                    geoPoints = geoPoints,
                    selectedKey = key,
                    labelByKey = labelByKey,
                    useStreetTiles = useStreetTiles,
                    isFullscreen = true,
                    onToggleStreetTiles = { useStreetTiles = !useStreetTiles },
                    onSelectPoint = { selectedKey -> key = selectedKey },
                    onAnchorCurrent = {
                        val target = key ?: return@BuiltInSoundMapCanvas
                        scope.launch {
                            val anchored = vm.anchorPlaceToCurrentLocation(target)
                            if (anchored != null) {
                                mapHint = "已将「${labelByKey[target] ?: "此地点"}」锚定到当前位置"
                                anchorTick++
                            } else {
                                mapHint = "暂未获取到当前位置，请确认已开启定位权限与系统定位"
                            }
                        }
                    },
                    onToggleFullscreen = onBack,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Clean bottom summary & action bar for the active place
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    mapHint?.let { hint ->
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = rows.isNotEmpty()) { expandList = !expandList },
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = key?.let { labelByKey[it] } ?: "未选择足迹",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (rows.isNotEmpty()) {
                                    Icon(
                                        imageVector = if (expandList) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                                        contentDescription = if (expandList) "收起录音列表" else "展开录音列表",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = when {
                                    loadingRows -> "正在加载该地点录音…"
                                    rows.isEmpty() -> "所选时间范围内暂无录音"
                                    else -> "共 ${rows.size} 条录音 · 点击展开回听"
                                },
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val isApplied = key != null && key == filters.cell
                        if (isApplied) {
                            OutlinedButton(onClick = {
                                vm.filters(filters.atPlace(null))
                                onBack()
                            }) { Text("取消筛选") }
                        } else {
                            Button(
                                onClick = {
                                    vm.filters(filters.atPlace(key))
                                    onBack()
                                },
                                enabled = key != null
                            ) { Text("筛选此地点") }
                        }
                    }

                    AnimatedVisibility(
                        visible = expandList && rows.isNotEmpty(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(rows, key = { it.segmentUuid }) { row ->
                                Surface(
                                    onClick = { vm.open(row, 0L) },
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            format.format(Date(row.startEpochMs)),
                                            style = MaterialTheme.typography.bodySmall.tabular(),
                                            modifier = Modifier.weight(1f)
                                        )
                                        StatusBadge(sourceDisplayLabel(row.sourceType), tone = BadgeTone.Secondary)
                                        Icon(
                                            Icons.Outlined.PlayCircle,
                                            contentDescription = "播放",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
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

@Composable
private fun BuiltInSoundMapCanvas(
    geoPoints: List<SqlcipherSegmentStore.SoundMapPoint>,
    selectedKey: String?,
    labelByKey: Map<String, String>,
    useStreetTiles: Boolean,
    isFullscreen: Boolean,
    onToggleStreetTiles: () -> Unit,
    onSelectPoint: (String) -> Unit,
    onAnchorCurrent: () -> Unit,
    onToggleFullscreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val hasGeo = geoPoints.isNotEmpty()

    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var zoom by remember { mutableFloatStateOf(DEFAULT_SOUND_MAP_ZOOM) }
    var centerLat by remember { mutableStateOf(31.2304) }
    var centerLon by remember { mutableStateOf(121.4737) }

    // If no geo points exist yet, try centering the street map on last-known device location off-main.
    LaunchedEffect(hasGeo) {
        if (!hasGeo) {
            val coords = withContext(Dispatchers.IO) {
                runCatching { PlaceSampler(context).currentLastKnownCoords() }.getOrNull()
            }
            if (coords != null) {
                centerLat = coords.first / 100_000.0
                centerLon = coords.second / 100_000.0
            }
        }
    }

    // Center map onto the selected geo-tagged footprint while preserving the 74 m (zoom 17) default scale.
    LaunchedEffect(geoPoints, selectedKey) {
        val target = geoPoints.firstOrNull { it.key == selectedKey } ?: geoPoints.firstOrNull()
        if (target?.lat != null && target.lon != null) {
            centerLat = target.lat
            centerLon = target.lon
        }
    }

    // Local-cached OpenStreetMap street tiles (loaded off-main on Dispatchers.IO).
    val loadedTiles = remember { mutableStateMapOf<String, ImageBitmap>() }
    val intZoom = zoom.roundToInt().coerceIn(3, 18)
    LaunchedEffect(useStreetTiles, centerLat, centerLon, intZoom, canvasSize) {
        if (!useStreetTiles || canvasSize.width <= 1) return@LaunchedEffect
        val (cx, cy) = latLonToWorldPx(centerLat, centerLon, intZoom.toFloat())
        val minTx = floor((cx - canvasSize.width / 2.0) / TILE_SIZE_PX).toInt()
        val maxTx = floor((cx + canvasSize.width / 2.0) / TILE_SIZE_PX).toInt()
        val minTy = floor((cy - canvasSize.height / 2.0) / TILE_SIZE_PX).toInt()
        val maxTy = floor((cy + canvasSize.height / 2.0) / TILE_SIZE_PX).toInt()
        val maxIdx = (1 shl intZoom) - 1
        for (tx in minTx..maxTx) {
            val wrappedX = ((tx % (maxIdx + 1)) + (maxIdx + 1)) % (maxIdx + 1)
            for (ty in minTy..maxTy) {
                if (ty !in 0..maxIdx) continue
                val tileKey = "$intZoom/$wrappedX/$ty"
                if (tileKey in loadedTiles) continue
                SlippyTileCache.getCached(intZoom, wrappedX, ty)?.let {
                    loadedTiles[tileKey] = it
                    continue
                }
                launch {
                    SlippyTileCache.load(context, intZoom, wrappedX, ty)?.let { img ->
                        loadedTiles[tileKey] = img
                    }
                }
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val bgColor = if (isDark) Color(0xFF14191F) else Color(0xFFEEF3F7)
    val pathColor = primaryColor.copy(alpha = 0.55f)
    val darkTileFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 235f,
                    0f, -0.88f, 0f, 0f, 235f,
                    0f, 0f, -0.88f, 0f, 240f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    fun screenPosFor(point: SqlcipherSegmentStore.SoundMapPoint, w: Float, h: Float): Offset? {
        val lat = point.lat ?: return null
        val lon = point.lon ?: return null
        val (cx, cy) = latLonToWorldPx(centerLat, centerLon, zoom)
        val (px, py) = latLonToWorldPx(lat, lon, zoom)
        return Offset(
            x = w / 2f + (px - cx).toFloat(),
            y = h / 2f + (py - cy).toFloat()
        )
    }

    val shape = if (isFullscreen) RectangleShape else MaterialTheme.shapes.large
    val border = if (isFullscreen) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

    Surface(
        shape = shape,
        color = bgColor,
        border = border,
        modifier = modifier.clip(shape)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(geoPoints, zoom, centerLat, centerLon) {
                    detectTapGestures { tap ->
                        if (geoPoints.isEmpty()) return@detectTapGestures
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val hit = geoPoints.mapNotNull { p ->
                            screenPosFor(p, w, h)?.let { pos -> p to pos }
                        }.minByOrNull { (_, pos) -> hypot(pos.x - tap.x, pos.y - tap.y) }
                        if (hit != null && hypot(hit.second.x - tap.x, hit.second.y - tap.y) <= 56f) {
                            onSelectPoint(hit.first.key)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val newZoom = (zoom + (ln(gestureZoom.toDouble()) / ln(2.0)).toFloat()).coerceIn(3f, 18f)
                        val (cx, cy) = latLonToWorldPx(centerLat, centerLon, newZoom)
                        val (nLat, nLon) = worldPxToLatLon(cx - pan.x, cy - pan.y, newZoom)
                        zoom = newZoom
                        centerLat = nLat
                        centerLon = nLon
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // 1. Offline cartographic grid fallback (always visible under tiles while loading)
                val step = 44.dp.toPx()
                var gx = (w / 2f) % step
                while (gx < w) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
                    gx += step
                }
                var gy = (h / 2f) % step
                while (gy < h) {
                    drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    gy += step
                }

                // 2. OpenStreetMap street tile layer (ON by default)
                if (useStreetTiles) {
                    val (cx, cy) = latLonToWorldPx(centerLat, centerLon, intZoom.toFloat())
                    val minTx = floor((cx - w / 2.0) / TILE_SIZE_PX).toInt()
                    val maxTx = floor((cx + w / 2.0) / TILE_SIZE_PX).toInt()
                    val minTy = floor((cy - h / 2.0) / TILE_SIZE_PX).toInt()
                    val maxTy = floor((cy + h / 2.0) / TILE_SIZE_PX).toInt()
                    val maxIdx = (1 shl intZoom) - 1
                    val scaleFactor = 2.0.pow((zoom - intZoom).toDouble())
                    val tileDrawSize = (TILE_SIZE_PX * scaleFactor).roundToInt().coerceAtLeast(1)
                    val (zCx, zCy) = latLonToWorldPx(centerLat, centerLon, zoom)
                    for (tx in minTx..maxTx) {
                        val wrappedX = ((tx % (maxIdx + 1)) + (maxIdx + 1)) % (maxIdx + 1)
                        for (ty in minTy..maxTy) {
                            if (ty !in 0..maxIdx) continue
                            val img = loadedTiles["$intZoom/$wrappedX/$ty"] ?: continue
                            val left = (w / 2.0 + (tx * TILE_SIZE_PX * scaleFactor - zCx)).roundToInt()
                            val top = (h / 2.0 + (ty * TILE_SIZE_PX * scaleFactor - zCy)).roundToInt()
                            drawImage(
                                image = img,
                                dstOffset = IntOffset(left, top),
                                dstSize = IntSize(tileDrawSize + 1, tileDrawSize + 1),
                                colorFilter = if (isDark) darkTileFilter else null
                            )
                        }
                    }
                }

                // 3. Real geo-tagged footprint markers & chronological dashed trajectory ONLY
                // (Legacy encrypted cell/Wi-Fi hashes without real coordinates are intentionally omitted.)
                val screenPoints = geoPoints.mapNotNull { p -> screenPosFor(p, w, h)?.let { pos -> p to pos } }
                if (screenPoints.size >= 2) {
                    val ordered = screenPoints.sortedBy { it.first.latestEpochMs }
                    for (i in 0 until ordered.lastIndex) {
                        drawLine(
                            color = pathColor,
                            start = ordered[i].second,
                            end = ordered[i + 1].second,
                            strokeWidth = 3f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                        )
                    }
                }

                for ((p, pos) in screenPoints) {
                    val selected = p.key == selectedKey
                    val baseR = (8.dp.toPx() + (p.count.coerceAtMost(12) * 0.6f).dp.toPx())
                    val pinColor = if (p.isWifi) secondaryColor else primaryColor
                    if (selected) {
                        drawCircle(pinColor.copy(alpha = 0.24f), radius = baseR * 1.9f, center = pos)
                        drawCircle(Color.White.copy(alpha = 0.9f), radius = baseR + 2.5.dp.toPx(), center = pos)
                    } else {
                        drawCircle(pinColor.copy(alpha = 0.16f), radius = baseR * 1.35f, center = pos)
                    }
                    drawCircle(pinColor, radius = baseR, center = pos)
                }
            }

            // Top-left active geo footprint badge (or clear empty hint when only legacy non-geo hashes exist)
            val selectedGeo = geoPoints.firstOrNull { it.key == selectedKey }
            val selectedLabel = selectedKey?.let { labelByKey[it] } ?: "未选择地点"
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = when {
                        selectedGeo?.lat != null && selectedGeo.lon != null ->
                            "$selectedLabel · ${"%.4f".format(selectedGeo.lat)}, ${"%.4f".format(selectedGeo.lon)}"
                        hasGeo -> "点选地图足迹查看坐标"
                        else -> "暂无带坐标的录音足迹"
                    },
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }

            // Top-right street tile toggle (ON by default)
            Surface(
                onClick = onToggleStreetTiles,
                shape = CircleShape,
                color = if (useStreetTiles) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f)
                else MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            ) {
                Text(
                    text = if (useStreetTiles) "街道底图 · 开" else "街道底图 · 关",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (useStreetTiles) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }

            // Bottom-left scale bar (default ~74 m at zoom 17)
            val scaleMeters = soundMapMetersPerPixel(centerLat, zoom) * 72.0
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = "比例尺 ${formatSoundMapScale(scaleMeters)}",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }

            // Bottom-right map controls: Anchor/Locate, Zoom - / +, and Fullscreen toggle at bottom-rightmost
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedKey != null) {
                    MapControlButton(
                        icon = Icons.Outlined.MyLocation,
                        desc = "关联当前位置坐标",
                        onClick = onAnchorCurrent
                    )
                }
                MapControlButton(
                    icon = Icons.Outlined.Remove,
                    desc = "缩小地图",
                    onClick = { zoom = (zoom - 1f).coerceAtLeast(3f) }
                )
                MapControlButton(
                    icon = Icons.Outlined.Add,
                    desc = "放大地图",
                    onClick = { zoom = (zoom + 1f).coerceAtMost(18f) }
                )
                if (onToggleFullscreen != null) {
                    MapControlButton(
                        icon = if (isFullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        desc = if (isFullscreen) "退出全屏地图" else "全屏查看地图",
                        highlighted = !isFullscreen,
                        onClick = onToggleFullscreen
                    )
                }
            }
        }
    }
}

@Composable
private fun MapControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
        else MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.size(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
