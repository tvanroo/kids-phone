package app.familyphone

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

private val MAP_CHILD_COLORS = listOf(
    Color(0xFF004541), // Deep Teal
    Color(0xFFC2410C), // Terracotta
    Color(0xFF1D4ED8), // Cobalt
    Color(0xFF7E22CE), // Plum
    Color(0xFFBE123C), // Crimson
    Color(0xFF15803D), // Forest
)

internal data class GpsTrackPoint(
    val atSec: Long,
    val lat: Double,
    val lon: Double,
    val acc: Int,
    val speed: Double,
    val battery: Int,
)

private val mapTileCache = object : LruCache<String, ImageBitmap>(140) {}
private val mapTileInFlight = ConcurrentHashMap.newKeySet<String>()
private val mapTileExecutor = Executors.newFixedThreadPool(4)

@Composable
internal fun NavMapPinIcon(tint: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val pin = Path().apply {
            moveTo(w * 0.50f, h * 0.92f)
            cubicTo(w * 0.22f, h * 0.66f, w * 0.16f, h * 0.48f, w * 0.16f, h * 0.38f)
            cubicTo(w * 0.16f, h * 0.19f, w * 0.31f, h * 0.08f, w * 0.50f, h * 0.08f)
            cubicTo(w * 0.69f, h * 0.08f, w * 0.84f, h * 0.19f, w * 0.84f, h * 0.38f)
            cubicTo(w * 0.84f, h * 0.48f, w * 0.78f, h * 0.66f, w * 0.50f, h * 0.92f)
            close()
        }
        drawPath(pin, color = tint, style = stroke)
        drawCircle(color = tint, radius = w * 0.12f, center = Offset(w * 0.50f, h * 0.38f), style = stroke)
    }
}

private const val SLIPPY_TILE_PX = 256.0

private fun lonToWorldPx(lon: Double, zoom: Int): Double =
    ((lon + 180.0) / 360.0) * SLIPPY_TILE_PX * 2.0.pow(zoom)

private fun latToWorldPx(lat: Double, zoom: Int): Double {
    val clamped = lat.coerceIn(-85.0511, 85.0511)
    val rad = Math.toRadians(clamped)
    return ((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0) * SLIPPY_TILE_PX * 2.0.pow(zoom)
}

private fun worldPxToLon(wx: Double, zoom: Int): Double =
    (wx / (SLIPPY_TILE_PX * 2.0.pow(zoom))) * 360.0 - 180.0

private fun worldPxToLat(wy: Double, zoom: Int): Double {
    val n = PI - (2.0 * PI * wy) / (SLIPPY_TILE_PX * 2.0.pow(zoom))
    return Math.toDegrees(atan(0.5 * (exp(n) - exp(-n))))
}

private fun requestSlippyTile(z: Int, rawX: Int, y: Int, onLoaded: () -> Unit): ImageBitmap? {
    val maxTile = 1 shl z
    if (y < 0 || y >= maxTile) return null
    val x = ((rawX % maxTile) + maxTile) % maxTile
    val key = "$z/$x/$y"
    synchronized(mapTileCache) {
        mapTileCache.get(key)?.let { return it }
    }
    if (!mapTileInFlight.add(key)) return null
    mapTileExecutor.execute {
        try {
            val u = "https://tile.openstreetmap.org/$z/$x/$y.png"
            val bmp: ImageBitmap? = runCatching {
                val con = URL(u).openConnection() as HttpURLConnection
                try {
                    con.connectTimeout = 5000
                    con.readTimeout = 7000
                    con.setRequestProperty("User-Agent", "FamilyPhone/1.0 (+https://familyphone.app)")
                    if (con.responseCode == 200) {
                        con.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
                    } else null
                } finally {
                    con.disconnect()
                }
            }.getOrNull()
            if (bmp != null) {
                synchronized(mapTileCache) {
                    mapTileCache.put(key, bmp)
                }
                Handler(Looper.getMainLooper()).post { onLoaded() }
            }
        } finally {
            mapTileInFlight.remove(key)
        }
    }
    return null
}

private fun interpolateTrack(points: List<GpsTrackPoint>, targetAt: Long): GpsTrackPoint? {
    if (points.isEmpty()) return null
    if (targetAt <= points.first().atSec) return points.first()
    if (targetAt >= points.last().atSec) return points.last()
    var lo = 0
    var hi = points.lastIndex
    while (lo + 1 < hi) {
        val mid = (lo + hi) ushr 1
        if (points[mid].atSec <= targetAt) lo = mid else hi = mid
    }
    val a = points[lo]
    val b = points[hi]
    val span = b.atSec - a.atSec
    if (span <= 0L || span > 2700L) return a
    val t = ((targetAt - a.atSec).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
    return GpsTrackPoint(
        atSec = targetAt,
        lat = a.lat + (b.lat - a.lat) * t,
        lon = a.lon + (b.lon - a.lon) * t,
        acc = (a.acc * (1.0 - t) + b.acc * t).roundToInt(),
        speed = a.speed * (1.0 - t) + b.speed * t,
        battery = if (t < 0.5) a.battery else b.battery,
    )
}

internal fun parseLatestLocations(state: JSONObject?): Map<String, GpsTrackPoint> {
    val obj = state?.optJSONObject("latestLocations") ?: return emptyMap()
    val out = linkedMapOf<String, GpsTrackPoint>()
    for (child in obj.keys()) {
        val row = obj.optJSONObject(child) ?: continue
        val lat = row.optDouble("lat", Double.NaN)
        val lon = row.optDouble("lon", Double.NaN)
        val at = row.optLong("at", 0L)
        if (lat.isFinite() && lon.isFinite() && at > 0L) {
            out[child] = GpsTrackPoint(
                atSec = at,
                lat = lat,
                lon = lon,
                acc = row.optInt("acc", 0),
                speed = row.optDouble("speed", 0.0),
                battery = row.optInt("battery", -1),
            )
        }
    }
    return out
}

private fun parseHistoryTracks(historyObj: JSONObject?): Map<String, List<GpsTrackPoint>> {
    val tracksObj = historyObj?.optJSONObject("tracks") ?: return emptyMap()
    val out = linkedMapOf<String, List<GpsTrackPoint>>()
    for (child in tracksObj.keys()) {
        val arr: JSONArray = tracksObj.optJSONArray(child) ?: continue
        val pts = ArrayList<GpsTrackPoint>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            if (row.length() < 3) continue
            val at = row.optLong(0, 0L)
            val lat = row.optDouble(1, Double.NaN)
            val lon = row.optDouble(2, Double.NaN)
            if (at > 0L && lat.isFinite() && lon.isFinite()) {
                pts += GpsTrackPoint(
                    atSec = at,
                    lat = lat,
                    lon = lon,
                    acc = row.optInt(3, 0),
                    speed = row.optDouble(4, 0.0),
                    battery = row.optInt(5, -1),
                )
            }
        }
        if (pts.isNotEmpty()) out[child] = pts
    }
    return out
}

private fun formatMapTimestamp(epochSec: Long): String {
    if (epochSec <= 0L) return "—"
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochSec * 1000L))
}

@Composable
internal fun NativeFamilyMapTab(
    state: JSONObject?,
    busy: Boolean,
    canEdit: Boolean,
    initialFocusChild: String? = null,
    activeAlerts: List<SchoolAlertItem> = emptyList(),
    schoolZones: Map<String, SchoolZoneConfig> = emptyMap(),
    onDismissAlert: ((String) -> Unit)? = null,
    onConsumeFocusChild: (() -> Unit)? = null,
    onFetchHistory: suspend (Int) -> JSONObject?,
    onLocateNow: (String?) -> Unit,
) {
    val childrenObj = state?.optJSONObject("children")
    val kids = remember(state) { childrenObj?.keys()?.asSequence()?.toList().orEmpty().sorted() }
    val latestMap = remember(state) { parseLatestLocations(state) }

    var rangeHours by remember { mutableIntStateOf(24) }
    var tracks by remember { mutableStateOf<Map<String, List<GpsTrackPoint>>>(emptyMap()) }
    var refreshHistoryTick by remember { mutableIntStateOf(0) }
    var tileTick by remember { mutableIntStateOf(0) }

    var centerLat by remember { mutableStateOf(39.8283) }
    var centerLon by remember { mutableStateOf(-98.5795) }
    var zoom by remember { mutableIntStateOf(4) }
    var hasAutoFramed by remember { mutableStateOf(false) }
    var focusedChild by remember { mutableStateOf<String?>(null) }

    var isLiveMode by remember { mutableStateOf(true) }
    var scrubAtSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var isPlaying by remember { mutableStateOf(false) }
    var playSpeed by remember { mutableIntStateOf(1) }
    var zoomAccumulator by remember { mutableFloatStateOf(1f) }

    fun fitBounds(targetChild: String? = focusedChild) {
        val coords = mutableListOf<Pair<Double, Double>>()
        for (c in kids) {
            if (targetChild != null && c != targetChild) continue
            tracks[c]?.forEach { coords += it.lat to it.lon }
            latestMap[c]?.let { coords += it.lat to it.lon }
        }
        if (coords.isEmpty()) return
        val minLat = coords.minOf { it.first }
        val maxLat = coords.maxOf { it.first }
        val minLon = coords.minOf { it.second }
        val maxLon = coords.maxOf { it.second }
        centerLat = (minLat + maxLat) / 2.0
        centerLon = (minLon + maxLon) / 2.0
        zoom = if (abs(maxLat - minLat) < 0.0008 && abs(maxLon - minLon) < 0.0008) {
            15
        } else {
            var chosen = 15
            for (z in 16 downTo 3) {
                val dx = abs(lonToWorldPx(maxLon, z) - lonToWorldPx(minLon, z))
                val dy = abs(latToWorldPx(minLat, z) - latToWorldPx(maxLat, z))
                if (dx <= 260.0 && dy <= 240.0) {
                    chosen = z
                    break
                }
            }
            chosen
        }
        hasAutoFramed = true
    }

    LaunchedEffect(rangeHours, refreshHistoryTick, state?.optLong("revision", -1L)) {
        val res = withContext(Dispatchers.IO) {
            runCatching { onFetchHistory(rangeHours) }.getOrNull()
        }
        val histObj = res?.optJSONObject("action")?.optJSONObject("locationHistory")
        if (histObj != null) {
            tracks = parseHistoryTracks(histObj)
            if (!hasAutoFramed) fitBounds()
        }
    }

    LaunchedEffect(latestMap) {
        if (!hasAutoFramed && latestMap.isNotEmpty()) {
            fitBounds()
        }
    }

    LaunchedEffect(initialFocusChild) {
        val target = initialFocusChild?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        focusedChild = target
        isPlaying = false
        isLiveMode = true
        val livePt = latestMap[target] ?: tracks[target]?.lastOrNull()
        if (livePt != null) {
            centerLat = livePt.lat
            centerLon = livePt.lon
            zoom = maxOf(zoom, 15)
            hasAutoFramed = true
        } else {
            fitBounds(target)
        }
        if (canEdit) {
            onLocateNow(target)
        }
        refreshHistoryTick++
        onConsumeFocusChild?.invoke()
    }

    val timelineBounds = remember(tracks, rangeHours, latestMap) {
        val nowSec = System.currentTimeMillis() / 1000L
        var minT = Long.MAX_VALUE
        var maxT = Long.MIN_VALUE
        tracks.values.forEach { list ->
            if (list.isNotEmpty()) {
                minT = minOf(minT, list.first().atSec)
                maxT = maxOf(maxT, list.last().atSec)
            }
        }
        latestMap.values.forEach { pt ->
            minT = minOf(minT, pt.atSec)
            maxT = maxOf(maxT, pt.atSec)
        }
        if (minT == Long.MAX_VALUE || maxT == Long.MIN_VALUE) {
            (nowSec - rangeHours * 3600L) to nowSec
        } else {
            minOf(minT, maxT - 300L) to maxOf(maxT, nowSec)
        }
    }

    LaunchedEffect(isPlaying, playSpeed, timelineBounds) {
        if (!isPlaying) return@LaunchedEffect
        val (lo, hi) = timelineBounds
        if (isLiveMode || scrubAtSec >= hi - 5L || scrubAtSec < lo) {
            isLiveMode = false
            scrubAtSec = lo
        }
        val span = (hi - lo).coerceAtLeast(300L)
        while (isPlaying) {
            delay(50L)
            val step = ((span.toDouble() / 22.0) * playSpeed * 0.05).roundToInt().coerceAtLeast(1)
            val next = scrubAtSec + step
            if (next >= hi) {
                scrubAtSec = hi
                isPlaying = false
                break
            } else {
                scrubAtSec = next
            }
        }
    }

    val activePositions = remember(kids, tracks, latestMap, isLiveMode, scrubAtSec) {
        val map = linkedMapOf<String, GpsTrackPoint>()
        for (c in kids) {
            val pts = tracks[c].orEmpty()
            if (isLiveMode) {
                val live = latestMap[c] ?: pts.lastOrNull()
                if (live != null) map[c] = live
            } else {
                val interp = interpolateTrack(pts, scrubAtSec)
                    ?: latestMap[c]?.takeIf { it.atSec <= scrubAtSec }
                if (interp != null) map[c] = interp
            }
        }
        map
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Family Map", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "See where everyone is now — or drag the timeline to look back",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MapStatusPill(if (isLiveMode) "Live GPS" else "Replay", if (isLiveMode) "ok" else "info")
            if (canEdit) {
                Button(
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    onClick = {
                        onLocateNow(focusedChild)
                        refreshHistoryTick++
                    },
                ) { Text("Locate Now", maxLines = 1, softWrap = false) }
            }
        }

        if (activeAlerts.isNotEmpty()) {
            activeAlerts.forEach { alert ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFFFFFBEB),
                    border = BorderStroke(1.5.dp, Color(0xFFD97706)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            formatSchoolAlertTitle(alert),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF78350F),
                        )
                        Text(
                            "Outside School Hours zone · ${formatSchoolAlertDistance(alert.distanceMeters)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF92400E),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB45309)),
                                onClick = {
                                    focusedChild = alert.child
                                    isPlaying = false
                                    isLiveMode = true
                                    val pt = latestMap[alert.child] ?: tracks[alert.child]?.lastOrNull()
                                    if (pt != null) {
                                        centerLat = pt.lat
                                        centerLon = pt.lon
                                        zoom = maxOf(zoom, 15)
                                        hasAutoFramed = true
                                    }
                                    if (canEdit) onLocateNow(alert.child)
                                    refreshHistoryTick++
                                },
                            ) { Text("Locate Now", maxLines = 1, softWrap = false) }
                            if (canEdit && onDismissAlert != null) {
                                OutlinedButton(
                                    enabled = !busy,
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    border = BorderStroke(1.dp, Color(0xFFD97706)),
                                    onClick = { onDismissAlert(alert.id) },
                                ) { Text("Dismiss", color = Color(0xFF92400E), maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column {
                // Toolbar: 6h / 24h / 7d / 30d + Fit All + Zoom
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(6 to "6h", 24 to "24h", 168 to "7d", 720 to "30d").forEach { (hrs, lbl) ->
                            val sel = rangeHours == hrs
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                modifier = Modifier.clickable {
                                    isPlaying = false
                                    rangeHours = hrs
                                },
                            ) {
                                Text(
                                    lbl,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.clickable {
                                focusedChild = null
                                fitBounds(null)
                            },
                        ) {
                            Text(
                                "Fit",
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .size(32.dp)
                                .clickable { zoom = (zoom - 1).coerceAtLeast(3) },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("−", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .size(32.dp)
                                .clickable { zoom = (zoom + 1).coerceAtMost(18) },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("+", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                // Interactive Slippy-Tile Map Canvas
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(275.dp)
                        .clip(RoundedCornerShape(0.dp)),
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(zoom) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    if (pan.x != 0f || pan.y != 0f) {
                                        val scale = density.coerceAtLeast(1f)
                                        val wx = lonToWorldPx(centerLon, zoom) - (pan.x / scale)
                                        val wy = latToWorldPx(centerLat, zoom) - (pan.y / scale)
                                        centerLon = worldPxToLon(wx, zoom)
                                        centerLat = worldPxToLat(wy, zoom).coerceIn(-84.0, 84.0)
                                    }
                                    if (gestureZoom != 1f) {
                                        zoomAccumulator *= gestureZoom
                                        if (zoomAccumulator > 1.35f) {
                                            zoom = (zoom + 1).coerceAtMost(18)
                                            zoomAccumulator = 1f
                                        } else if (zoomAccumulator < 0.72f) {
                                            zoom = (zoom - 1).coerceAtLeast(3)
                                            zoomAccumulator = 1f
                                        }
                                    }
                                }
                            },
                    ) {
                        // Subscribe DrawScope directly to tileTick so Canvas redraws as tiles arrive
                        if (tileTick < 0) return@Canvas
                        drawRect(color = Color(0xFFE8EFED))
                        val densityScale = density.coerceAtLeast(1f)
                        val logicalW = size.width / densityScale
                        val logicalH = size.height / densityScale
                        val centerWx = lonToWorldPx(centerLon, zoom)
                        val centerWy = latToWorldPx(centerLat, zoom)
                        val leftWx = centerWx - logicalW / 2.0
                        val topWy = centerWy - logicalH / 2.0

                        val minTx = floor(leftWx / SLIPPY_TILE_PX).toInt()
                        val maxTx = floor((leftWx + logicalW) / SLIPPY_TILE_PX).toInt()
                        val minTy = floor(topWy / SLIPPY_TILE_PX).toInt()
                        val maxTy = floor((topWy + logicalH) / SLIPPY_TILE_PX).toInt()
                        val tileDrawPx = (SLIPPY_TILE_PX * densityScale).roundToInt()

                        var anyLoaded = false
                        for (tx in minTx..maxTx) {
                            for (ty in minTy..maxTy) {
                                val bmp = requestSlippyTile(zoom, tx, ty) { tileTick++ }
                                val dx = ((tx * SLIPPY_TILE_PX - leftWx) * densityScale).roundToInt()
                                val dy = ((ty * SLIPPY_TILE_PX - topWy) * densityScale).roundToInt()
                                if (bmp != null) {
                                    drawImage(
                                        image = bmp,
                                        dstOffset = IntOffset(dx, dy),
                                        dstSize = IntSize(tileDrawPx + 1, tileDrawPx + 1),
                                    )
                                    anyLoaded = true
                                }
                            }
                        }
                        if (!anyLoaded) {
                            val step = 36.dp.toPx()
                            var gx = 0f
                            while (gx < size.width) {
                                drawLine(Color(0x16004541), Offset(gx, 0f), Offset(gx, size.height), 1f)
                                gx += step
                            }
                            var gy = 0f
                            while (gy < size.height) {
                                drawLine(Color(0x16004541), Offset(0f, gy), Offset(size.width, gy), 1f)
                                gy += step
                            }
                        }

                        fun toScreenOffset(la: Double, lo: Double): Offset = Offset(
                            x = ((lonToWorldPx(lo, zoom) - leftWx) * densityScale).toFloat(),
                            y = ((latToWorldPx(la, zoom) - topWy) * densityScale).toFloat(),
                        )

                        val cutoff = if (isLiveMode) Long.MAX_VALUE else scrubAtSec

                        // 0. Configured School Geofence Circles
                        val schoolLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color(0xFF92400E).toArgb()
                            textAlign = Paint.Align.CENTER
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textSize = 10.dp.toPx()
                        }
                        schoolZones.forEach { (zChild, zone) ->
                            if (!zone.enabled || (zone.lat == 0.0 && zone.lon == 0.0)) return@forEach
                            if (focusedChild != null && focusedChild != zChild) return@forEach
                            val zPt = toScreenOffset(zone.lat, zone.lon)
                            if (zPt.x < -200f || zPt.x > size.width + 200f || zPt.y < -200f || zPt.y > size.height + 200f) {
                                return@forEach
                            }
                            val metersPerLogicalPx = (156543.03392 * cos(Math.toRadians(zone.lat))) / 2.0.pow(zoom)
                            val zRadiusPx = ((zone.radiusMeters / metersPerLogicalPx.coerceAtLeast(0.1)) * densityScale)
                                .toFloat()
                                .coerceIn(14.dp.toPx(), 240.dp.toPx())
                            drawCircle(
                                color = Color(0x22D97706),
                                radius = zRadiusPx,
                                center = zPt,
                            )
                            drawCircle(
                                color = Color(0xFFD97706),
                                radius = zRadiusPx,
                                center = zPt,
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                                ),
                            )
                            drawContext.canvas.nativeCanvas.drawText(
                                zone.label.ifBlank { "School" },
                                zPt.x,
                                zPt.y + zRadiusPx + 12.dp.toPx(),
                                schoolLabelPaint,
                            )
                        }

                        // 1. Historical Movement Polylines
                        kids.forEachIndexed { idx, child ->
                            val pts = tracks[child].orEmpty()
                            if (pts.size >= 2) {
                                val col = MAP_CHILD_COLORS[idx % MAP_CHILD_COLORS.size]
                                if (!isLiveMode) {
                                    val previewPath = Path()
                                    pts.forEachIndexed { i, p ->
                                        val pt = toScreenOffset(p.lat, p.lon)
                                        if (i == 0) previewPath.moveTo(pt.x, pt.y) else previewPath.lineTo(pt.x, pt.y)
                                    }
                                    drawPath(
                                        path = previewPath,
                                        color = col.copy(alpha = 0.25f),
                                        style = Stroke(
                                            width = 2.5.dp.toPx(),
                                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 12f), 0f),
                                        ),
                                    )
                                }
                                val traveled = Path()
                                var started = false
                                for (p in pts) {
                                    if (p.atSec > cutoff) break
                                    val pt = toScreenOffset(p.lat, p.lon)
                                    if (!started) {
                                        traveled.moveTo(pt.x, pt.y)
                                        started = true
                                    } else {
                                        traveled.lineTo(pt.x, pt.y)
                                    }
                                }
                                if (!isLiveMode && started) {
                                    interpolateTrack(pts, scrubAtSec)?.let { cur ->
                                        val pt = toScreenOffset(cur.lat, cur.lon)
                                        traveled.lineTo(pt.x, pt.y)
                                    }
                                }
                                if (started) {
                                    drawPath(
                                        path = traveled,
                                        color = col.copy(alpha = if (focusedChild != null && focusedChild != child) 0.35f else 0.9f),
                                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    )
                                }
                            }
                        }

                        // 2. Child Avatar Markers & Callout Badges
                        val initialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = android.graphics.Color.WHITE
                            textAlign = Paint.Align.CENTER
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textSize = 13.dp.toPx()
                        }
                        val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = android.graphics.Color.WHITE
                            textAlign = Paint.Align.CENTER
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textSize = 11.dp.toPx()
                        }
                        val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color(0xE0141D1C).toArgb()
                        }

                        kids.forEachIndexed { idx, child ->
                            val pos = activePositions[child] ?: return@forEachIndexed
                            val col = MAP_CHILD_COLORS[idx % MAP_CHILD_COLORS.size]
                            val pt = toScreenOffset(pos.lat, pos.lon)
                            if (pt.x < -120f || pt.x > size.width + 120f || pt.y < -120f || pt.y > size.height + 120f) {
                                return@forEachIndexed
                            }
                            if (pos.acc > 0) {
                                val metersPerLogicalPx = (156543.03392 * cos(Math.toRadians(pos.lat))) / 2.0.pow(zoom)
                                val radiusPx = ((pos.acc / metersPerLogicalPx.coerceAtLeast(0.1)) * densityScale)
                                    .toFloat()
                                    .coerceIn(18.dp.toPx(), 84.dp.toPx())
                                drawCircle(color = col.copy(alpha = 0.14f), radius = radiusPx, center = pt)
                            }
                            val pinR = 16.dp.toPx()
                            drawCircle(color = Color.White, radius = pinR + 2.5.dp.toPx(), center = pt)
                            drawCircle(color = col, radius = pinR, center = pt)

                            val batSuffix = if (pos.battery in 0..100) " · ${pos.battery}%" else ""
                            val badgeLabel = "$child · ${formatMapTimestamp(pos.atSec)}$batSuffix"

                            drawContext.canvas.nativeCanvas.apply {
                                val initial = child.take(1).uppercase()
                                drawText(initial, pt.x, pt.y + initialPaint.textSize * 0.35f, initialPaint)

                                val tw = pillTextPaint.measureText(badgeLabel)
                                val padX = 9.dp.toPx()
                                val pillH = 22.dp.toPx()
                                val rect = RectF(
                                    pt.x - tw / 2f - padX,
                                    pt.y - pinR - pillH - 8.dp.toPx(),
                                    pt.x + tw / 2f + padX,
                                    pt.y - pinR - 8.dp.toPx(),
                                )
                                drawRoundRect(rect, 11.dp.toPx(), 11.dp.toPx(), pillBgPaint)
                                drawText(
                                    badgeLabel,
                                    pt.x,
                                    rect.centerY() + pillTextPaint.textSize * 0.34f,
                                    pillTextPaint,
                                )
                            }
                        }
                    }

                    if (activePositions.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White.copy(alpha = 0.95f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "Waiting for first GPS check-in",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    if (kids.isEmpty()) "Add and pair a child’s phone to view live GPS and movement replay."
                                    else "Paired child phones log GPS automatically and upload offline movements on reconnect.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                if (canEdit && kids.isNotEmpty()) {
                                    Button(
                                        enabled = !busy,
                                        onClick = {
                                            onLocateNow(null)
                                            refreshHistoryTick++
                                        },
                                    ) { Text("Request Live GPS Now", maxLines = 1, softWrap = false) }
                                }
                            }
                        }
                    }
                }

                // Video-Scrub Timeline Bar
                val (minT, maxT) = timelineBounds
                val span = (maxT - minT).coerceAtLeast(1L)
                val sliderFraction = if (isLiveMode) {
                    1f
                } else {
                    ((scrubAtSec - minT).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                onClick = { isPlaying = !isPlaying },
                            ) {
                                Text(if (isPlaying) "Pause" else "Replay", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = {
                                    playSpeed = when (playSpeed) {
                                        1 -> 4
                                        4 -> 16
                                        else -> 1
                                    }
                                },
                            ) { Text("${playSpeed}×", maxLines = 1, softWrap = false) }
                        }
                        Text(
                            if (isLiveMode) "Now · Live locations" else formatMapTimestamp(scrubAtSec),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                        OutlinedButton(
                            enabled = !isLiveMode,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            onClick = {
                                isPlaying = false
                                isLiveMode = true
                            },
                        ) { Text("Live", maxLines = 1, softWrap = false) }
                    }

                    Slider(
                        value = sliderFraction,
                        onValueChange = { frac ->
                            isPlaying = false
                            if (frac >= 0.998f) {
                                isLiveMode = true
                            } else {
                                isLiveMode = false
                                scrubAtSec = minT + (frac * span.toFloat()).toLong()
                            }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Per-child focus chips
                    if (kids.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (kids.size > 1) {
                                val allActive = focusedChild == null
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (allActive) Color(0xFFE0F2F0) else Color.White,
                                    border = BorderStroke(
                                        1.dp,
                                        if (allActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    ),
                                    modifier = Modifier.clickable {
                                        focusedChild = null
                                        fitBounds(null)
                                    },
                                ) {
                                    Text(
                                        "All Kids (${kids.size})",
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (allActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                            kids.forEachIndexed { idx, child ->
                                val col = MAP_CHILD_COLORS[idx % MAP_CHILD_COLORS.size]
                                val isSel = focusedChild == child
                                val pos = activePositions[child]
                                val chipText = if (pos != null) {
                                    val bat = if (pos.battery in 0..100) " · ${pos.battery}%" else ""
                                    "$child · ${formatMapTimestamp(pos.atSec)}$bat"
                                } else {
                                    "$child · Waiting for GPS"
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (isSel) Color(0xFFE0F2F0) else Color.White,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    ),
                                    modifier = Modifier.clickable {
                                        focusedChild = if (focusedChild == child) null else child
                                        if (pos != null) {
                                            centerLat = pos.lat
                                            centerLon = pos.lon
                                            zoom = maxOf(zoom, 15)
                                        }
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Surface(color = col, shape = CircleShape, modifier = Modifier.size(9.dp)) {}
                                        Text(
                                            chipText,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun MapStatusPill(text: String, kind: String) {
    val (bg, fg) = when (kind) {
        "ok" -> Color(0xFFDCFCE7) to Color(0xFF14532D)
        "info" -> Color(0xFFDBEAFE) to Color(0xFF1E3A8A)
        else -> Color(0xFFE3ECE9) to Color(0xFF52615E)
    }
    Surface(color = bg, shape = RoundedCornerShape(999.dp)) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}
