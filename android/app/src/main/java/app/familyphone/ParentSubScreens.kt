package app.familyphone

import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

internal val BLOCKED_STORE_PKGS = setOf(
    "com.android.vending",
    "com.sec.android.app.samsungapps",
    "com.amazon.venezia",
    "com.huawei.appmarket",
    "com.xiaomi.mipicks",
    "org.fdroid.fdroid",
)

internal val STARTER_COMMON_APPS = linkedMapOf(
    "com.google.android.dialer" to "Phone",
    "com.samsung.android.dialer" to "Phone (Samsung)",
    "com.google.android.apps.messaging" to "Messages",
    "com.samsung.android.messaging" to "Samsung Messages",
    "com.google.android.deskclock" to "Clock",
    "com.sec.android.app.clockpackage" to "Clock (Samsung)",
    "com.google.android.calculator" to "Calculator",
    "com.sec.android.app.popupcalculator" to "Calculator (Samsung)",
    "com.google.android.contacts" to "Contacts",
    "com.samsung.android.app.contacts" to "Samsung Contacts",
    "com.google.android.calendar" to "Calendar",
    "com.samsung.android.calendar" to "Samsung Calendar",
    "com.google.android.GoogleCamera" to "Camera",
    "com.sec.android.app.camera" to "Camera (Samsung)",
    "com.google.android.apps.photos" to "Photos",
    "com.sec.android.gallery3d" to "Gallery",
    "com.android.chrome" to "Chrome",
    "com.sec.android.app.sbrowser" to "Browser",
    "com.google.android.gm" to "Gmail",
)

internal data class WeeklyWindowModel(
    val days: List<Int>, // 0=Sun..6=Sat
    val start: String,
    val end: String,
)

internal data class WeeklyPolicyModel(
    val id: String,
    val name: String,
    val color: String,
    val isDefault: Boolean,
    val apps: List<String>,
    val windows: List<WeeklyWindowModel>,
)

internal fun parseWeeklyPolicies(state: JSONObject?, child: String): List<WeeklyPolicyModel> {
    val arr = state?.optJSONObject("weeklyPolicies")?.optJSONArray(child) ?: return emptyList()
    val out = mutableListOf<WeeklyPolicyModel>()
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val appsArr = obj.optJSONArray("apps") ?: JSONArray()
        val apps = buildList {
            for (j in 0 until appsArr.length()) {
                appsArr.optString(j).takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
        val winArr = obj.optJSONArray("windows") ?: JSONArray()
        val windows = buildList {
            for (w in 0 until winArr.length()) {
                val wObj = winArr.optJSONObject(w) ?: continue
                val dArr = wObj.optJSONArray("days") ?: JSONArray()
                val days = buildList {
                    for (k in 0 until dArr.length()) {
                        val d = dArr.optInt(k, -1)
                        if (d in 0..6) add(d)
                    }
                }
                val s = wObj.optString("start", "08:00")
                val e = wObj.optString("end", "15:00")
                if (days.isNotEmpty()) add(WeeklyWindowModel(days, s, e))
            }
        }
        out += WeeklyPolicyModel(
            id = obj.optString("id", "pol-$i"),
            name = obj.optString("name", "Policy"),
            color = obj.optString("color", "teal"),
            isDefault = obj.optBoolean("isDefault", false),
            apps = apps,
            windows = windows,
        )
    }
    return out
}

internal fun serializeWeeklyPolicies(list: List<WeeklyPolicyModel>): JSONArray {
    val arr = JSONArray()
    for (pol in list) {
        val obj = JSONObject()
            .put("id", pol.id)
            .put("name", pol.name)
            .put("color", pol.color)
            .put("isDefault", pol.isDefault)
            .put("apps", JSONArray(pol.apps))
        val wArr = JSONArray()
        for (w in pol.windows) {
            wArr.put(
                JSONObject()
                    .put("days", JSONArray(w.days.sorted()))
                    .put("start", w.start)
                    .put("end", w.end),
            )
        }
        obj.put("windows", wArr)
        arr.put(obj)
    }
    return arr
}

internal fun policyAccentColor(colorName: String): Color = when (colorName) {
    "amber" -> Color(0xFFD97706)
    "blue" -> Color(0xFF2563EB)
    "purple" -> Color(0xFF7C3AED)
    "slate" -> Color(0xFF475569)
    else -> Color(0xFF004541)
}

internal fun policyBlockColor(colorName: String): Color = when (colorName) {
    "amber" -> Color(0xFFFDE68A)
    "blue" -> Color(0xFFBFDBFE)
    "purple" -> Color(0xFFE9D5FF)
    "slate" -> Color(0xFFCBD5E1)
    else -> Color(0xFFA7F3D0)
}

internal fun policyPillColors(colorName: String): Pair<Color, Color> = when (colorName) {
    "amber" -> Color(0xFFFEF3C7) to Color(0xFF92400E)
    "blue" -> Color(0xFFDBEAFE) to Color(0xFF1E40AF)
    "purple" -> Color(0xFFF3E8FF) to Color(0xFF6B21A8)
    "slate" -> Color(0xFFE2E8F0) to Color(0xFF334155)
    else -> Color(0xFFDCFCE7) to Color(0xFF065F46)
}

internal fun formatPolicyClockUi(hhmm: String, is24h: Boolean): String {
    if (is24h) return hhmm
    val parts = hhmm.split(":")
    if (parts.size != 2) return hhmm
    val h = parts[0].toIntOrNull() ?: return hhmm
    val suffix = if (h >= 12) "PM" else "AM"
    val h12 = if (h % 12 == 0) 12 else h % 12
    return "$h12:${parts[1]} $suffix"
}

internal fun formatPolicyDaysUi(days: List<Int>): String {
    val sorted = days.distinct().sorted()
    return when (sorted) {
        listOf(1, 2, 3, 4, 5) -> "Mon–Fri"
        listOf(0, 6) -> "Sat–Sun"
        listOf(0, 1, 2, 3, 4) -> "Sun–Thu"
        listOf(5, 6) -> "Fri–Sat"
        listOf(0, 1, 2, 3, 4, 5, 6) -> "Every day"
        else -> {
            val names = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
            sorted.mapNotNull { names.getOrNull(it) }.joinToString(", ")
        }
    }
}

internal fun activePolicyAtHour(policies: List<WeeklyPolicyModel>, day: Int, hour: Int): WeeklyPolicyModel? {
    if (policies.isEmpty()) return null
    val probe = "%02d:30".format(hour)
    val prevDay = (day + 6) % 7
    val fallback = policies.firstOrNull { it.isDefault } ?: policies.first()
    for (pol in policies) {
        if (pol.isDefault) continue
        for (win in pol.windows) {
            val s = win.start
            val e = win.end
            val hasToday = day in win.days
            val hasPrev = prevDay in win.days
            val hit = if (s < e) {
                hasToday && probe >= s && probe < e
            } else {
                (hasToday && probe >= s) || (hasPrev && probe < e)
            }
            if (hit) return pol
        }
    }
    return fallback
}

internal fun cleanAppTitle(raw: String): String =
    raw.replace(Regex("\\s*\\((Google|Samsung)\\)$", RegexOption.IGNORE_CASE), "").trim().ifBlank { raw }

internal fun loadLocalAppIconBitmap(ctx: Context, pkg: String): Bitmap? = runCatching {
    val drawable = ctx.packageManager.getApplicationIcon(pkg)
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return@runCatching drawable.bitmap
    }
    val w = drawable.intrinsicWidth.coerceAtLeast(64).coerceAtMost(128)
    val h = drawable.intrinsicHeight.coerceAtLeast(64).coerceAtMost(128)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    bmp
}.getOrNull()

@Composable
internal fun AppGlyphIcon(
    pkg: String,
    label: String,
    size: Dp = 38.dp,
    highlighted: Boolean = true,
) {
    val ctx = LocalContext.current
    val bmp = remember(pkg) { loadLocalAppIconBitmap(ctx, pkg) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.26f)),
        )
    } else {
        Surface(
            modifier = Modifier.size(size),
            shape = RoundedCornerShape(size * 0.26f),
            color = if (highlighted) Color(0xFFE0F2F0) else Color(0xFFE4EAE8),
            border = BorderStroke(1.dp, Color(0xFFD0DBD8)),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    label.take(1).uppercase(),
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.40f).sp,
                    color = if (highlighted) Color(0xFF004541) else Color(0xFF52615E),
                )
            }
        }
    }
}

/* Crisp Vector Navigation Icons (zero unicode glyph hacks) */
@Composable
internal fun NavShieldIcon(tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    ComposeCanvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.10f)
            lineTo(w * 0.84f, h * 0.24f)
            lineTo(w * 0.84f, h * 0.52f)
            cubicTo(w * 0.84f, h * 0.74f, w * 0.68f, h * 0.86f, w * 0.5f, h * 0.92f)
            cubicTo(w * 0.32f, h * 0.86f, w * 0.16f, h * 0.74f, w * 0.16f, h * 0.52f)
            lineTo(w * 0.16f, h * 0.24f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = w * 0.09f, join = StrokeJoin.Round))
    }
}

@Composable
internal fun NavInboxIcon(tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    ComposeCanvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.20f),
            size = Size(w * 0.72f, h * 0.62f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = stroke,
        )
        val tray = Path().apply {
            moveTo(w * 0.15f, h * 0.54f)
            lineTo(w * 0.36f, h * 0.54f)
            lineTo(w * 0.43f, h * 0.64f)
            lineTo(w * 0.57f, h * 0.64f)
            lineTo(w * 0.64f, h * 0.54f)
            lineTo(w * 0.85f, h * 0.54f)
        }
        drawPath(tray, color = tint, style = stroke)
    }
}

@Composable
internal fun NavSlidersIcon(tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    ComposeCanvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.09f
        drawLine(tint, Offset(w * 0.18f, h * 0.28f), Offset(w * 0.82f, h * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
        drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.38f, h * 0.28f))
        drawLine(tint, Offset(w * 0.18f, h * 0.52f), Offset(w * 0.82f, h * 0.52f), strokeWidth = sw, cap = StrokeCap.Round)
        drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.66f, h * 0.52f))
        drawLine(tint, Offset(w * 0.18f, h * 0.76f), Offset(w * 0.82f, h * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
        drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.44f, h * 0.76f))
    }
}

/* Centered Single-Line Screen Header Bar (never pushes title off-center or wraps onto 2 lines) */
@Composable
internal fun CleanTopSheetBar(
    backLabel: String,
    title: String,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                TextButton(
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    Text(backLabel, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 96.dp),
                )
                Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                    trailing()
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        }
    }
}

/* Screen 2 Left: Native Child Detail Screen (Policies & 7-Day Visual Schedule + 3-Row Controls) */
@Composable
internal fun NativeChildDetailScreen(
    child: String,
    profile: String,
    pillText: String,
    pillKind: String,
    is24h: Boolean,
    busy: Boolean,
    canEdit: Boolean,
    policies: List<WeeklyPolicyModel>,
    installedMap: Map<String, String>,
    catalog: Map<String, String>,
    playStoreQuarantine: Boolean,
    dnsSummary: String,
    onBack: () -> Unit,
    onOpenPhoneHealth: () -> Unit,
    onOpenEditChild: () -> Unit,
    onOpenPolicyEditor: (WeeklyPolicyModel?) -> Unit,
    onTogglePlayStore: (Boolean) -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenHomePreview: () -> Unit,
) {
    val hasInstalled = installedMap.isNotEmpty()
    fun countVisibleApps(pol: WeeklyPolicyModel): Int {
        val seen = mutableSetOf<String>()
        for (pkg in pol.apps) {
            if (pkg in BLOCKED_STORE_PKGS) continue
            if (hasInstalled && pkg !in installedMap) continue
            val raw = installedMap[pkg] ?: catalog[pkg] ?: pkg.substringAfterLast('.')
            seen += cleanAppTitle(raw).lowercase()
        }
        return seen.size
    }

    val defaultPol = policies.firstOrNull { it.isDefault } ?: policies.firstOrNull()
    val defaultVisibleCount = if (defaultPol != null) countVisibleApps(defaultPol) else 0
    val dayOrder = listOf(1, 2, 3, 4, 5, 6, 0) // Mon..Sun
    val dayHeaders = listOf("M", "T", "W", "T", "F", "S", "S")

    Column(modifier = Modifier.fillMaxSize()) {
        CleanTopSheetBar(
            backLabel = "‹ Kids",
            title = child,
            onBack = onBack,
            trailing = {
                val (bg, fg) = when (pillKind) {
                    "ok" -> Color(0xFFDCFCE7) to Color(0xFF14532D)
                    "warn" -> Color(0xFFFEF3C7) to Color(0xFF78350F)
                    else -> Color(0xFFE3ECE9) to Color(0xFF52615E)
                }
                Surface(color = bg, shape = RoundedCornerShape(999.dp)) {
                    Text(
                        pillText,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Clean Action Toolbar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    profile,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    onClick = onOpenPhoneHealth,
                ) { Text("Phone", maxLines = 1, softWrap = false) }
                if (canEdit) {
                    OutlinedButton(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        onClick = onOpenEditChild,
                    ) { Text("Edit", maxLines = 1, softWrap = false) }
                    Button(
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        onClick = { onOpenPolicyEditor(null) },
                    ) { Text("+ Policy", maxLines = 1, softWrap = false) }
                }
            }

            // Card 1: Policies & 7-Day Visual Weekly Schedule
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Policies & Weekly Schedule",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )

                    // Wrapped policy legend pills (never slices a pill in half at the card edge)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        policies.forEach { pol ->
                            val (pBg, pFg) = policyPillColors(pol.color)
                            val count = countVisibleApps(pol)
                            Surface(
                                color = pBg,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.clickable(enabled = canEdit) { onOpenPolicyEditor(pol) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(policyAccentColor(pol.color)),
                                    )
                                    Text(
                                        "${pol.name} · $count apps",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = pFg,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }

                    // 7-Day Visual Weekly Schedule Grid (Mon–Sun, 7 AM–10 PM)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Spacer(Modifier.width(34.dp))
                            dayHeaders.forEach { hdr ->
                                Text(
                                    hdr,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        for (hour in 7..22) {
                            val showHour = hour in setOf(7, 10, 13, 16, 19, 22)
                            val hourText = if (!showHour) "" else if (is24h) "%02d".format(hour) else {
                                val h12 = if (hour % 12 == 0) 12 else hour % 12
                                val ampm = if (hour < 12) "a" else "p"
                                "$h12$ampm"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    hourText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.width(34.dp).padding(end = 4.dp),
                                )
                                dayOrder.forEach { day ->
                                    val activePol = activePolicyAtHour(policies, day, hour)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(16.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(policyBlockColor(activePol?.color ?: "teal"))
                                            .clickable(enabled = canEdit && activePol != null) {
                                                if (activePol != null) onOpenPolicyEditor(activePol)
                                            },
                                    )
                                }
                            }
                        }
                    }

                    // Clean Clickable Policy List Rows
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                        color = Color.White,
                    ) {
                        Column {
                            policies.forEachIndexed { idx, pol ->
                                val count = countVisibleApps(pol)
                                val sub = if (pol.isDefault) {
                                    "Default · $count apps"
                                } else {
                                    val wins = pol.windows.joinToString(", ") { w ->
                                        "${formatPolicyDaysUi(w.days)} ${formatPolicyClockUi(w.start, is24h)}–${formatPolicyClockUi(w.end, is24h)}"
                                    }
                                    "$wins · $count apps"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = canEdit) { onOpenPolicyEditor(pol) }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(policyAccentColor(pol.color)),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            pol.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text("›", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (idx < policies.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                                }
                            }
                        }
                    }
                }
            }

            // Card 2: Compact 3-Row Controls Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column {
                    // Row 1: Google Play Store Auto-Quarantine
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Google Play Store", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (playStoreQuarantine) "Allowed · Auto-Quarantine downloads" else "Blocked in Kids Mode",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = playStoreQuarantine,
                            enabled = !busy && canEdit,
                            onCheckedChange = onTogglePlayStore,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

                    // Row 2: Web & DNS Safety
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canEdit) { onOpenDnsSettings() }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Web & DNS Safety", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                dnsSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            "Change ›",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

                    // Row 3: Preview Home Screen
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenHomePreview() }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Preview Home Screen",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "$defaultVisibleCount approved apps visible",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "Preview ›",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/* Screen 3: Full-Screen Native Policy Editor (ZERO tiny popup / ZERO nested scroll window!) */
@Composable
internal fun NativePolicyEditorScreen(
    child: String,
    existing: WeeklyPolicyModel?,
    is24h: Boolean,
    busy: Boolean,
    installedMap: Map<String, String>,
    catalog: Map<String, String>,
    onCancel: () -> Unit,
    onSave: (WeeklyPolicyModel) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isNew = existing == null
    var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
    var color by remember(existing) { mutableStateOf(existing?.color ?: "amber") }
    val isDefault = existing?.isDefault == true
    var selectedApps by remember(existing) {
        mutableStateOf(
            existing?.apps?.toSet() ?: setOf(
                "com.samsung.android.dialer",
                "com.google.android.dialer",
                "com.sec.android.app.clockpackage",
                "com.google.android.deskclock",
            ),
        )
    }
    var selectedDays by remember(existing) {
        mutableStateOf(existing?.windows?.firstOrNull()?.days?.toSet() ?: setOf(1, 2, 3, 4, 5))
    }
    var startTime by remember(existing) { mutableStateOf(existing?.windows?.firstOrNull()?.start ?: "08:00") }
    var endTime by remember(existing) { mutableStateOf(existing?.windows?.firstOrNull()?.end ?: "15:00") }
    var appFilter by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    val allApps = remember(installedMap, catalog, existing) {
        val map = linkedMapOf<String, String>()
        if (installedMap.isNotEmpty()) {
            for ((pkg, title) in installedMap) {
                if (pkg !in BLOCKED_STORE_PKGS) map[pkg] = cleanAppTitle(title)
            }
        } else {
            for ((pkg, title) in STARTER_COMMON_APPS) {
                if (pkg !in BLOCKED_STORE_PKGS) map[pkg] = cleanAppTitle(title)
            }
        }
        existing?.apps?.forEach { pkg ->
            if (pkg !in BLOCKED_STORE_PKGS && pkg !in map) {
                if (installedMap.isEmpty()) {
                    map[pkg] = cleanAppTitle(catalog[pkg] ?: pkg.substringAfterLast('.'))
                }
            }
        }
        map.entries.sortedWith(compareBy({ it.value.lowercase() }, { it.key }))
    }

    val filteredApps = remember(allApps, appFilter) {
        val q = appFilter.trim().lowercase()
        if (q.isEmpty()) allApps else allApps.filter { it.value.lowercase().contains(q) }
    }

    fun pickTime(initial: String, onPicked: (String) -> Unit) {
        val parts = initial.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        TimePickerDialog(
            ctx,
            { _, hourOfDay, minute ->
                onPicked("%02d:%02d".format(hourOfDay, minute))
            },
            h,
            m,
            is24h,
        ).show()
    }

    val handleSave: () -> Unit = save@{
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            localError = "Enter a policy name."
            return@save
        }
        if (!isDefault) {
            if (selectedDays.isEmpty()) {
                localError = "Pick at least one day of the week."
                return@save
            }
            if (startTime == endTime) {
                localError = "Start and end times must be different."
                return@save
            }
        }
        localError = ""
        val windows = if (isDefault) {
            emptyList()
        } else {
            listOf(WeeklyWindowModel(selectedDays.sorted(), startTime, endTime))
        }
        onSave(
            WeeklyPolicyModel(
                id = existing?.id ?: ("pol-" + (System.currentTimeMillis() % 1_000_000L)),
                name = trimmed,
                color = color,
                isDefault = isDefault,
                apps = selectedApps.take(80),
                windows = windows,
            ),
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        CleanTopSheetBar(
            backLabel = "Cancel",
            title = if (isNew) "Add Policy" else "Edit Policy",
            onBack = onCancel,
            trailing = {
                Button(
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    onClick = handleSave,
                ) {
                    Text("Save", maxLines = 1, softWrap = false)
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (localError.isNotBlank()) {
                Surface(
                    color = Color(0xFFFFDAD6),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        localError,
                        color = Color(0xFF93000A),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Section 1: Policy Name & Color
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Policy Name") },
                        placeholder = { Text("School Hours") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Color", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf("teal", "amber", "blue", "purple", "slate").forEach { c ->
                            val selected = color == c
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(policyAccentColor(c))
                                    .then(
                                        if (selected) Modifier.border(2.5.dp, Color(0xFF141D1C), CircleShape)
                                        else Modifier,
                                    )
                                    .clickable { color = c },
                            ) {
                                if (selected) {
                                    Text("✓", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                }
                            }
                        }
                    }
                }
            }

            // Section 2:When It Applies (Put right below Name/Color so time controls are immediately reachable, followed by the full expanded App Grid!)
            if (isDefault) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("When It Applies", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Default fallback policy — active whenever no other scheduled policy applies.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("When It Applies", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val dayPairs = listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 0 to "S")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            dayPairs.forEach { (d, lbl) ->
                                val on = d in selectedDays
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(if (on) policyAccentColor(color) else Color(0xFFEFF4F2))
                                        .border(
                                            1.dp,
                                            if (on) policyAccentColor(color) else MaterialTheme.colorScheme.outline,
                                            CircleShape,
                                        )
                                        .clickable {
                                            selectedDays = if (on) selectedDays - d else selectedDays + d
                                        },
                                ) {
                                    Text(
                                        lbl,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                onClick = { pickTime(startTime) { startTime = it } },
                            ) {
                                Text(
                                    "Starts · ${formatPolicyClockUi(startTime, is24h)}",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                onClick = { pickTime(endTime) { endTime = it } },
                            ) {
                                Text(
                                    "Ends · ${formatPolicyClockUi(endTime, is24h)}",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            "Automatically switches back to Everyday at ${formatPolicyClockUi(endTime, is24h)}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Section 3: Full Non-Nested Allowed Apps Grid
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Allowed Apps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Tap apps $child can use during ${name.ifBlank { "this policy" }}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (allApps.size > 8) {
                        OutlinedTextField(
                            value = appFilter,
                            onValueChange = { appFilter = it },
                            label = { Text("Search apps") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val rows = filteredApps.chunked(3)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                rowItems.forEach { (pkg, title) ->
                                    val allowed = pkg in selectedApps
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                selectedApps = if (allowed) selectedApps - pkg else selectedApps + pkg
                                            },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (allowed) Color(0xFFECFDF5) else Color(0xFFF8FAF9),
                                        border = BorderStroke(
                                            width = if (allowed) 1.5.dp else 1.dp,
                                            color = if (allowed) Color(0xFF004541) else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                        ),
                                    ) {
                                        Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                AppGlyphIcon(pkg = pkg, label = title, size = 40.dp, highlighted = allowed)
                                                Text(
                                                    title,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (allowed) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (allowed) Color(0xFF004541) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                            if (allowed) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .size(18.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(0xFF15803D)),
                                                ) {
                                                    Text("✓", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                                repeat(3 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            if (!isNew && !isDefault && onDelete != null) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(
                        enabled = !busy,
                        onClick = { confirmDelete = true },
                    ) {
                        Text("Delete Policy", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing?.name ?: "policy"}?") },
            text = { Text("Removes this scheduled policy from $child’s weekly calendar.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

/* Native Edit Child Dialog (Name, Profile, Phone, Email, Address + Tucked Delete Child) */
@Composable
internal fun NativeEditChildDialog(
    child: String,
    initialProfile: String,
    profiles: List<String>,
    initialNumber: String,
    initialEmail: String,
    initialAddress: String,
    isOwner: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, profile: String, number: String, email: String, address: String) -> Unit,
    onDeleteChild: () -> Unit,
) {
    var name by remember { mutableStateOf(child) }
    var profile by remember { mutableStateOf(initialProfile) }
    var number by remember { mutableStateOf(initialNumber) }
    var email by remember { mutableStateOf(initialEmail) }
    var address by remember { mutableStateOf(initialAddress) }
    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete $child?") },
            text = { Text("Permanently removes $child’s profile and schedules. Paired phones disconnect without wiping the device.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmDelete = false
                        onDeleteChild()
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Child") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("First name") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Age Profile", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    profiles.forEach { p ->
                        val selected = profile == p
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { profile = p },
                        ) {
                            Text(
                                p,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = number,
                    onValueChange = { number = it },
                    label = { Text("Phone (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Address (optional)") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (!busy && name.trim().isNotBlank()) {
                                onSave(name.trim(), profile, number.trim(), email.trim(), address.trim())
                            }
                        },
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isOwner) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text("Delete Child Profile", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && name.trim().isNotBlank(),
                onClick = { onSave(name.trim(), profile, number.trim(), email.trim(), address.trim()) },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/* Native Web & DNS Safety Dialog (NO tiny WebView modal!) */
@Composable
internal fun NativeDnsSafetyDialog(
    child: String,
    currentDns: String,
    hasOverride: Boolean,
    currentVpn: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (inherit: Boolean, dns: String, vpn: String) -> Unit,
) {
    val presetOptions = listOf(
        "" to "Cloudflare Families (Default · Malware & adult)",
        "security.cloudflare-dns.com" to "Cloudflare Security (Malware only)",
        "one.one.one.one" to "Standard DNS (No content filter)",
        "custom" to "Custom DNS Hostname",
    )
    var selectedMode by remember {
        mutableStateOf(
            when {
                !hasOverride || currentDns == "family.cloudflare-dns.com" || currentDns.isBlank() -> ""
                presetOptions.any { it.first == currentDns && it.first.isNotEmpty() } -> currentDns
                else -> "custom"
            },
        )
    }
    var customHost by remember { mutableStateOf(if (selectedMode == "custom") currentDns else "") }
    var vpnPkg by remember { mutableStateOf(currentVpn) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Web & DNS Safety") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Choose DNS filtering for $child’s phones.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                presetOptions.forEach { (key, label) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selectedMode == key) Color(0xFFE0F2F0) else Color(0xFFF8FAF9),
                        border = BorderStroke(
                            1.dp,
                            if (selectedMode == key) Color(0xFF004541) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedMode = key },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selectedMode == key) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            if (selectedMode == key) {
                                Text("✓", color = Color(0xFF004541), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                if (selectedMode == "custom") {
                    OutlinedTextField(
                        value = customHost,
                        onValueChange = { customHost = it },
                        label = { Text("DNS-over-TLS hostname") },
                        placeholder = { Text("dns.example.org") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (selectedMode.isNotEmpty()) {
                    OutlinedTextField(
                        value = vpnPkg,
                        onValueChange = { vpnPkg = it },
                        label = { Text("VPN package (optional)") },
                        placeholder = { Text("org.example.filter") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && (selectedMode != "custom" || customHost.trim().contains('.')),
                onClick = {
                    if (selectedMode.isEmpty()) {
                        onSave(true, "", "")
                    } else {
                        val dns = if (selectedMode == "custom") customHost.trim().lowercase() else selectedMode
                        onSave(false, dns, vpnPkg.trim())
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
