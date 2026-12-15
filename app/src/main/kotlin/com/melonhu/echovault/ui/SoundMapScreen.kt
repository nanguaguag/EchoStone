package com.melonhu.echovault.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import kotlin.math.abs
import kotlin.math.asinh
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

private object SlippyTileCache {
    private val memory = object : android.util.LruCache<String, ImageBitmap>(48) {}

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

private fun metersPerPixel(lat: Double, zoom: Float): Double =
    156543.03392 * cos(lat * PI / 180.0) / 2.0.pow(zoom.toDouble())

private fun formatScaleLabel(meters: Double): String = when {
    meters >= 1000.0 -> "${"%.1f".format(meters / 1000.0).removeSuffix(".0")} km"
    meters >= 100.0 -> "${(meters / 50.0).roundToInt() * 50} m"
    else -> "${meters.roundToInt().coerceAtLeast(10)} m"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SoundMapScreen(
    keys: List<String>,
    vm: TimelineViewModel,
    filters: SearchFilters,
    onOpenSoundMapSettings: () -> Unit = {}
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
    var useStreetTiles by remember { mutableStateOf(false) }
    var anchorTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(days, anchorTick) {
        val loadedPoints = runCatching { vm.soundMapPoints(days) }.getOrDefault(emptyList())
        points = loadedPoints
        if (key == null || (key !in keys && loadedPoints.none { it.key == key })) {
            key = loadedPoints.firstOrNull()?.key ?: keys.firstOrNull()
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
                if (keys.isNotEmpty()) {
                    StatusBadge(
                        label = "${points.size.coerceAtLeast(keys.size)} 处足迹",
                        tone = BadgeTone.Primary
                    )
                }
            }

            if (keys.isEmpty()) {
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
                val ranges = listOf(1 to "近 1 天", 7 to "近 7 天", 30 to "近 30 天", 0 to "全部")
                for ((n, label) in ranges) {
                    FilterChip(
                        selected = days == n,
                        onClick = { days = n },
                        label = { Text(label) }
                    )
                }
            }

            // Built-in interactive Sound Map canvas (fixed height prevents sheet jumping)
            val displayPoints = remember(points, keys) {
                if (points.isNotEmpty()) points
                else keys.map { k ->
                    SqlcipherSegmentStore.SoundMapPoint(
                        key = k,
                        isWifi = k.startsWith("w"),
                        count = 0,
                        latestEpochMs = 0L,
                        lat = null,
                        lon = null
                    )
                }
            }
            val labelByKey = remember(keys, displayPoints) {
                val ordered = (keys + displayPoints.map { it.key }).distinct()
                ordered.mapIndexed { idx, k ->
                    k to ((if (k.startsWith("w")) "隐私网络 " else "基站区域 ") + (idx + 1))
                }.toMap()
            }

            BuiltInSoundMapCanvas(
                points = displayPoints,
                selectedKey = key,
                labelByKey = labelByKey,
                useStreetTiles = useStreetTiles,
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
                }
            )

            mapHint?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Place selector chips
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                keys.forEach { place ->
                    val count = points.firstOrNull { it.key == place }?.count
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

@Composable
private fun BuiltInSoundMapCanvas(
    points: List<SqlcipherSegmentStore.SoundMapPoint>,
    selectedKey: String?,
    labelByKey: Map<String, String>,
    useStreetTiles: Boolean,
    onToggleStreetTiles: () -> Unit,
    onSelectPoint: (String) -> Unit,
    onAnchorCurrent: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val geoPoints = remember(points) { points.filter { it.lat != null && it.lon != null } }
    val hasGeo = geoPoints.isNotEmpty()

    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var zoom by remember { mutableFloatStateOf(14f) }
    var centerLat by remember { mutableStateOf(31.2304) }
    var centerLon by remember { mutableStateOf(121.4737) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var spatialScale by remember { mutableFloatStateOf(1f) }

    // Center map automatically whenever selected geo point or initial geo set changes.
    LaunchedEffect(geoPoints, selectedKey) {
        val target = geoPoints.firstOrNull { it.key == selectedKey } ?: geoPoints.firstOrNull()
        if (target?.lat != null && target.lon != null) {
            centerLat = target.lat
            centerLon = target.lon
            if (geoPoints.size > 1 && selectedKey == null) {
                val latSpan = (geoPoints.maxOf { it.lat!! } - geoPoints.minOf { it.lat!! }).coerceAtLeast(0.002)
                val lonSpan = (geoPoints.maxOf { it.lon!! } - geoPoints.minOf { it.lon!! }).coerceAtLeast(0.002)
                val maxSpan = maxOf(latSpan, lonSpan)
                zoom = (ln(360.0 / maxSpan) / ln(2.0)).toFloat().coerceIn(5f, 15.5f)
            }
        }
    }

    // Opt-in local-cached OpenStreetMap tiles (loaded off-main on Dispatchers.IO).
    val loadedTiles = remember { mutableStateMapOf<String, ImageBitmap>() }
    val intZoom = zoom.roundToInt().coerceIn(3, 18)
    LaunchedEffect(useStreetTiles, hasGeo, centerLat, centerLon, intZoom, canvasSize) {
        if (!useStreetTiles || !hasGeo || canvasSize.width <= 1) return@LaunchedEffect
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

    fun screenPosFor(point: SqlcipherSegmentStore.SoundMapPoint, index: Int, w: Float, h: Float): Offset {
        if (hasGeo && point.lat != null && point.lon != null) {
            val (cx, cy) = latLonToWorldPx(centerLat, centerLon, zoom)
            val (px, py) = latLonToWorldPx(point.lat, point.lon, zoom)
            return Offset(
                x = w / 2f + (px - cx).toFloat(),
                y = h / 2f + (py - cy).toFloat()
            )
        }
        // Deterministic offline spatial placement for places without GPS coordinates yet.
        val hash = point.key.hashCode()
        val angle = ((index * 137.508 + (hash and 0xFF)) % 360.0) * PI / 180.0
        val radius = (0.18f + (index % 4) * 0.14f) * minOf(w, h) * 0.5f * spatialScale
        return Offset(
            x = w / 2f + panOffset.x + (cos(angle) * radius).toFloat(),
            y = h / 2f + panOffset.y + (kotlin.math.sin(angle) * radius).toFloat()
        )
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = bgColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(MaterialTheme.shapes.large)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(hasGeo, points, zoom, centerLat, centerLon, panOffset, spatialScale) {
                    detectTapGestures { tap ->
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val hit = points.mapIndexed { idx, p ->
                            p to screenPosFor(p, idx, w, h)
                        }.minByOrNull { (_, pos) -> hypot(pos.x - tap.x, pos.y - tap.y) }
                        if (hit != null && hypot(hit.second.x - tap.x, hit.second.y - tap.y) <= 56f) {
                            onSelectPoint(hit.first.key)
                        }
                    }
                }
                .pointerInput(hasGeo) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        if (hasGeo) {
                            val newZoom = (zoom + (ln(gestureZoom.toDouble()) / ln(2.0)).toFloat()).coerceIn(3f, 18f)
                            val (cx, cy) = latLonToWorldPx(centerLat, centerLon, newZoom)
                            val (nLat, nLon) = worldPxToLatLon(cx - pan.x, cy - pan.y, newZoom)
                            zoom = newZoom
                            centerLat = nLat
                            centerLon = nLon
                        } else {
                            spatialScale = (spatialScale * gestureZoom).coerceIn(0.6f, 2.2f)
                            panOffset += pan
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // 1. Optional OSM street tile layer
                if (useStreetTiles && hasGeo) {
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
                } else {
                    // Offline cartographic graticule
                    val step = 44.dp.toPx()
                    var x = (w / 2f) % step
                    while (x < w) {
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                        x += step
                    }
                    var y = (h / 2f) % step
                    while (y < h) {
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                        y += step
                    }
                    if (!hasGeo) {
                        val center = Offset(w / 2f + panOffset.x, h / 2f + panOffset.y)
                        val maxR = minOf(w, h) * 0.45f * spatialScale
                        for (ring in 1..3) {
                            drawCircle(
                                color = gridColor,
                                radius = maxR * ring / 3f,
                                center = center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2f)
                            )
                        }
                    }
                }

                // 2. Chronological dashed path connecting active points
                val screenPoints = points.mapIndexed { idx, p -> p to screenPosFor(p, idx, w, h) }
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

                // 3. Footprint markers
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

            // Top-left active place label + coordinate/mode hint
            val selectedLabel = selectedKey?.let { labelByKey[it] } ?: "未选择地点"
            val selectedPoint = points.firstOrNull { it.key == selectedKey }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = if (selectedPoint?.lat != null && selectedPoint.lon != null) {
                        "$selectedLabel · ${"%.3f".format(selectedPoint.lat)}, ${"%.3f".format(selectedPoint.lon)}"
                    } else {
                        "$selectedLabel · 离线空间视图"
                    },
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }

            // Top-right opt-in street tile switch (only when geo coords exist)
            if (hasGeo) {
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
                        text = if (useStreetTiles) "街道底图 · 开" else "街道底图",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (useStreetTiles) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Bottom-left scale bar (geo mode) or anchor hint (non-geo mode)
            if (hasGeo) {
                val scaleMeters = metersPerPixel(centerLat, zoom) * 72.0
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = "比例尺 ${formatScaleLabel(scaleMeters)}",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            } else {
                Surface(
                    onClick = onAnchorCurrent,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.MyLocation,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "关联当前位置坐标",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Bottom-right map controls (Zoom + / - & Anchor/Locate)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (hasGeo) {
                    MapControlButton(icon = Icons.Outlined.MyLocation, desc = "定位当前坐标", onClick = onAnchorCurrent)
                }
                MapControlButton(
                    icon = Icons.Outlined.Remove,
                    desc = "缩小地图",
                    onClick = {
                        if (hasGeo) zoom = (zoom - 1f).coerceAtLeast(3f)
                        else spatialScale = (spatialScale * 0.82f).coerceAtLeast(0.6f)
                    }
                )
                MapControlButton(
                    icon = Icons.Outlined.Add,
                    desc = "放大地图",
                    onClick = {
                        if (hasGeo) zoom = (zoom + 1f).coerceAtMost(18f)
                        else spatialScale = (spatialScale * 1.22f).coerceAtMost(2.2f)
                    }
                )
            }
        }
    }
}

@Composable
private fun MapControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.size(32.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(16.dp))
        }
    }
}
