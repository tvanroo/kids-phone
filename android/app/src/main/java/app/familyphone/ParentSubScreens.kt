package app.familyphone

import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.UserManager
import android.provider.Settings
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import org.kidsphone.agent.Admin
import org.kidsphone.agent.KioskGuards
import org.kidsphone.agent.KioskSupervisor
import org.kidsphone.agent.NetworkPolicy
import org.kidsphone.agent.active as agentActive
import org.kidsphone.agent.alarmSettings as agentAlarmSettings
import org.kidsphone.agent.childLocationGrantState as agentChildLocationGrantState
import org.kidsphone.agent.enableFullProtection as agentEnableFullProtection
import org.kidsphone.agent.ensureKioskEnabled as agentEnsureKioskEnabled
import org.kidsphone.agent.owner as agentOwner
import org.kidsphone.agent.policy as agentPolicy
import org.kidsphone.agent.prefs as agentPrefs
import org.kidsphone.agent.releaseAllDeviceOwnerProtections as agentReleaseAllDeviceOwnerProtections
import org.kidsphone.agent.requiredPermissionsReady as agentRequiredPermissionsReady
import org.kidsphone.agent.validRecovery as agentValidRecovery

private fun ensureAccountModifyAllowed(ctx: Context) {
    if (runCatching { ctx.agentOwner() && ctx.agentActive() }.getOrDefault(false)) {
        runCatching { KioskGuards(ctx).ensureParentModeUnrestricted() }
        runCatching {
            val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
            val admin = ComponentName(ctx, Admin::class.java)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_MODIFY_ACCOUNTS)
        }
    }
}

private fun openAddGoogleAccount(ctx: Context) {
    ensureAccountModifyAllowed(ctx)
    val addGoogle = Intent(Settings.ACTION_ADD_ACCOUNT)
        .putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf("com.google"))
    runCatching { ctx.startActivity(addGoogle) }
        .recoverCatching { ctx.startActivity(Intent(Settings.ACTION_ADD_ACCOUNT)) }
        .recoverCatching { ctx.startActivity(Intent(Settings.ACTION_SYNC_SETTINGS)) }
}

private fun openManageAccounts(ctx: Context) {
    ensureAccountModifyAllowed(ctx)
    runCatching { ctx.startActivity(Intent(Settings.ACTION_SYNC_SETTINGS)) }
        .recoverCatching { openAddGoogleAccount(ctx) }
}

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

internal val LocalServerIconDigests = compositionLocalOf { emptyMap<String, String>() }

internal data class OemStarterGroup(
    val id: String,
    val title: String,
    val pkgs: List<String>,
)

internal val OEM_STARTER_GROUPS = listOf(
    OemStarterGroup("phone", "Phone", listOf("com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer")),
    OemStarterGroup("messages", "Messages", listOf("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.messaging")),
    OemStarterGroup("clock", "Clock", listOf("com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock")),
    OemStarterGroup("calculator", "Calculator", listOf("com.google.android.calculator", "com.sec.android.app.popupcalculator", "com.android.calculator2")),
    OemStarterGroup("contacts", "Contacts", listOf("com.google.android.contacts", "com.samsung.android.app.contacts", "com.android.contacts")),
    OemStarterGroup("calendar", "Calendar", listOf("com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar")),
    OemStarterGroup("camera", "Camera", listOf("com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.android.camera2")),
    OemStarterGroup("photos", "Photos & Gallery", listOf("com.google.android.apps.photos", "com.sec.android.gallery3d", "com.android.gallery3d")),
    OemStarterGroup("chrome", "Chrome", listOf("com.android.chrome")),
    OemStarterGroup("sbrowser", "Browser", listOf("com.sec.android.app.sbrowser")),
    OemStarterGroup("gmail", "Gmail", listOf("com.google.android.gm")),
)

private val PKG_TO_STARTER_GROUP: Map<String, OemStarterGroup> = buildMap {
    for (grp in OEM_STARTER_GROUPS) {
        for (p in grp.pkgs) put(p, grp)
    }
}

internal data class PolicyAppTileItem(
    val pkg: String,
    val pkgs: List<String>,
    val label: String,
)

internal fun appVendorQualifier(pkg: String): String {
    val p = pkg.lowercase()
    return when {
        p.startsWith("com.google.") || p == "com.android.chrome" || p == "com.android.vending" -> "Google"
        p.startsWith("com.samsung.") || p.startsWith("com.sec.") -> "Samsung"
        p.startsWith("com.microsoft.") -> "Microsoft"
        p.startsWith("com.apple.") -> "Apple"
        p.startsWith("org.mozilla.") -> "Mozilla"
        p.startsWith("com.amazon.") -> "Amazon"
        p.startsWith("com.facebook.") || p.startsWith("com.instagram.") || p.startsWith("com.whatsapp.") -> "Meta"
        p.startsWith("com.opera.") -> "Opera"
        p.startsWith("com.brave.") -> "Brave"
        p.startsWith("com.duckduckgo.") -> "DuckDuckGo"
        p.startsWith("com.android.") -> "System"
        else -> {
            val parts = p.split('.').filter { it.isNotBlank() }
            val seg = parts.getOrNull(1)?.takeIf { it !in setOf("app", "apps", "android", "mobile") }
                ?: parts.lastOrNull()
                ?: "App"
            seg.replaceFirstChar { it.uppercase() }
        }
    }
}

internal fun disambiguateAppLabels(
    entries: List<Pair<String, String>>,
    collisionReference: Map<String, String>? = null,
): List<Pair<String, String>> {
    val countSource = if (collisionReference != null) {
        collisionReference.entries
            .filter { it.key !in BLOCKED_STORE_PKGS }
            .map { it.key to cleanAppTitle(it.value.ifBlank { it.key }) }
    } else {
        entries.map { (pkg, raw) -> pkg to cleanAppTitle(raw.ifBlank { pkg }) }
    }
    val baseCounts = mutableMapOf<String, Int>()
    for ((_, base) in countSource) {
        val k = base.lowercase()
        baseCounts[k] = (baseCounts[k] ?: 0) + 1
    }
    val prelim = entries.map { (pkg, raw) ->
        val base = cleanAppTitle(raw.ifBlank { pkg })
        val label = if ((baseCounts[base.lowercase()] ?: 0) > 1) {
            "$base (${appVendorQualifier(pkg)})"
        } else {
            base
        }
        Triple(pkg, base, label)
    }
    val secondCounts = mutableMapOf<String, Int>()
    for ((_, _, lbl) in prelim) {
        val k = lbl.lowercase()
        secondCounts[k] = (secondCounts[k] ?: 0) + 1
    }
    return prelim.map { (pkg, base, lbl) ->
        val finalLabel = if ((secondCounts[lbl.lowercase()] ?: 0) > 1) {
            "$base (${pkg.substringAfterLast('.')})"
        } else {
            lbl
        }
        pkg to finalLabel
    }
}

internal fun buildPolicyEditorItems(
    installedMap: Map<String, String>,
    catalog: Map<String, String>,
    existingApps: List<String>?,
): Pair<List<PolicyAppTileItem>, Set<String>> {
    val cleanInstalled = installedMap.filterKeys { it !in BLOCKED_STORE_PKGS }
    val rawDraft = (existingApps ?: listOf(
        "com.samsung.android.dialer",
        "com.google.android.dialer",
        "com.sec.android.app.clockpackage",
        "com.google.android.deskclock",
    )).filter { it !in BLOCKED_STORE_PKGS }

    if (cleanInstalled.isNotEmpty()) {
        val disambiguated = disambiguateAppLabels(cleanInstalled.entries.map { it.key to it.value }, cleanInstalled)
        val items = disambiguated
            .map { (pkg, lbl) -> PolicyAppTileItem(pkg = pkg, pkgs = listOf(pkg), label = lbl) }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
        val selected = rawDraft.filter { it in cleanInstalled }.toMutableSet()
        if (selected.isEmpty() && rawDraft.isNotEmpty()) {
            for (p in rawDraft) {
                val grp = PKG_TO_STARTER_GROUP[p] ?: continue
                for (alt in grp.pkgs) {
                    if (alt in cleanInstalled) selected += alt
                }
            }
        }
        return items to selected
    }

    val items = mutableListOf<PolicyAppTileItem>()
    val covered = mutableSetOf<String>()
    for (grp in OEM_STARTER_GROUPS) {
        val active = grp.pkgs.filter { it !in BLOCKED_STORE_PKGS }
        covered += active
        items += PolicyAppTileItem(pkg = active.first(), pkgs = active, label = grp.title)
    }
    val extras = mutableListOf<Pair<String, String>>()
    for (p in rawDraft) {
        if (covered.add(p)) {
            extras += p to (catalog[p] ?: p.substringAfterLast('.'))
        }
    }
    for ((pkg, lbl) in disambiguateAppLabels(extras)) {
        items += PolicyAppTileItem(pkg = pkg, pkgs = listOf(pkg), label = lbl)
    }
    val sortedItems = items.sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
    val selected = rawDraft.toMutableSet()
    for (item in sortedItems) {
        if (item.pkgs.size > 1 && item.pkgs.any { it in selected }) {
            selected += item.pkgs
        }
    }
    return sortedItems to selected
}

internal fun resolveVisiblePolicyApps(
    installedMap: Map<String, String>,
    catalog: Map<String, String>,
    rawPkgs: List<String>,
): List<Pair<String, String>> {
    val cleanInstalled = installedMap.filterKeys { it !in BLOCKED_STORE_PKGS }
    val uniquePkgs = rawPkgs.filter { it !in BLOCKED_STORE_PKGS }.distinct()
    if (cleanInstalled.isNotEmpty()) {
        val present = uniquePkgs
            .filter { it in cleanInstalled }
            .map { pkg -> pkg to (cleanInstalled[pkg] ?: catalog[pkg] ?: pkg.substringAfterLast('.')) }
        return disambiguateAppLabels(present, cleanInstalled)
            .sortedWith(compareBy({ it.second.lowercase() }, { it.first }))
    }
    val seenGroups = mutableSetOf<String>()
    val entries = mutableListOf<Pair<String, String>>()
    for (pkg in uniquePkgs) {
        val grp = PKG_TO_STARTER_GROUP[pkg]
        if (grp != null) {
            if (seenGroups.add(grp.id)) {
                entries += grp.pkgs.first() to grp.title
            }
        } else {
            entries += pkg to (catalog[pkg] ?: pkg.substringAfterLast('.'))
        }
    }
    return disambiguateAppLabels(entries)
        .sortedWith(compareBy({ it.second.lowercase() }, { it.first }))
}

private val SYSTEM_ICON_ALIASES: List<Set<String>> = listOf(
    setOf("com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"),
    setOf("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.messaging"),
    setOf("com.android.camera2", "com.google.android.GoogleCamera", "com.sec.android.app.camera", "org.lineageos.aperture"),
    setOf("com.google.android.calculator", "com.sec.android.app.popupcalculator", "com.android.calculator2"),
    setOf("com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock"),
    setOf("com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar"),
    setOf("com.google.android.contacts", "com.samsung.android.app.contacts", "com.android.contacts"),
    setOf("com.google.android.apps.photos", "com.sec.android.gallery3d", "com.android.gallery3d"),
    setOf("com.google.android.apps.maps"),
    setOf("com.android.vending"),
    setOf("com.android.chrome", "com.sec.android.app.sbrowser"),
)

private fun drawableToBitmap(drawable: android.graphics.drawable.Drawable): Bitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return drawable.bitmap
    }
    val w = drawable.intrinsicWidth.coerceAtLeast(96).coerceAtMost(192)
    val h = drawable.intrinsicHeight.coerceAtLeast(96).coerceAtMost(192)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp
}

internal fun loadLocalAppIconBitmap(ctx: Context, pkg: String): Bitmap? {
    val pm = ctx.packageManager
    runCatching { return drawableToBitmap(pm.getApplicationIcon(pkg)) }
    val aliasGroup = SYSTEM_ICON_ALIASES.firstOrNull { pkg in it }
    if (aliasGroup != null) {
        for (alt in aliasGroup) {
            if (alt == pkg) continue
            runCatching { return drawableToBitmap(pm.getApplicationIcon(alt)) }
        }
    }
    val fallbackIntent = when {
        pkg.contains("dialer") || pkg.contains("telecom") -> Intent(Intent.ACTION_DIAL)
        pkg.contains("camera") -> Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
        pkg.contains("messaging") || pkg.contains("mms") -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
        pkg.contains("calendar") -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
        pkg.contains("contacts") -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS)
        pkg.contains("photos") || pkg.contains("gallery") -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
        pkg.contains("calculator") -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
        pkg.contains("maps") -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS)
        else -> null
    }
    if (fallbackIntent != null) {
        val resolved = runCatching { pm.resolveActivity(fallbackIntent, 0) }.getOrNull()
        val actPkg = resolved?.activityInfo?.packageName
        if (!actPkg.isNullOrBlank() && actPkg != "android" && actPkg != ctx.packageName) {
            runCatching { return drawableToBitmap(pm.getApplicationIcon(actPkg)) }
        }
    }
    return null
}

@Composable
internal fun AppGlyphIcon(
    pkg: String,
    label: String,
    size: Dp = 38.dp,
    highlighted: Boolean = true,
) {
    val ctx = LocalContext.current
    val serverIconDigests = LocalServerIconDigests.current
    val digest = serverIconDigests[pkg]
    val localBmp = remember(pkg) { loadLocalAppIconBitmap(ctx, pkg) }
    var remoteBmp by remember(pkg, digest) {
        mutableStateOf(if (digest != null) ParentApi.cachedRemoteAppIcon(pkg, digest) else null)
    }
    val canFetchRemote = localBmp == null && remoteBmp == null && digest != null
    LaunchedEffect(pkg, digest, canFetchRemote) {
        if (canFetchRemote && digest != null) {
            val fetched = withContext(Dispatchers.IO) { ParentApi.fetchRemoteAppIcon(ctx, pkg, digest) }
            if (fetched != null) remoteBmp = fetched
        }
    }
    val bmp = localBmp ?: remoteBmp
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.26f)),
        )
    } else {
        RemoteBrandAppIcon(pkg = pkg, label = label, size = size, highlighted = highlighted)
    }
}

@Composable
private fun RemoteBrandAppIcon(
    pkg: String,
    label: String,
    size: Dp,
    highlighted: Boolean,
) {
    val key = "${pkg.lowercase()} ${label.lowercase()}"
    val alpha = if (highlighted) 1f else 0.72f
    ComposeCanvas(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f)),
    ) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when {
            "cardbox" in key -> {
                drawRect(Color(0xFF1546C8).copy(alpha = alpha))
                val centers = listOf(
                    Offset(0.50f, 0.27f),
                    Offset(0.70f, 0.47f),
                    Offset(0.30f, 0.47f),
                    Offset(0.50f, 0.67f),
                )
                val r = w * 0.12f
                for (c in centers) {
                    val cx = w * c.x
                    val cy = h * c.y
                    val diamond = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    drawPath(diamond, Color.White)
                }
            }
            "apple.android.music" in key || label.startsWith("Apple Music", ignoreCase = true) -> {
                drawRect(Color(0xFFFA233B).copy(alpha = alpha))
                drawCircle(Color.White, radius = w * 0.10f, center = Offset(w * 0.34f, h * 0.66f))
                drawCircle(Color.White, radius = w * 0.10f, center = Offset(w * 0.63f, h * 0.61f))
                drawLine(Color.White, Offset(w * 0.41f, h * 0.65f), Offset(w * 0.41f, h * 0.31f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(w * 0.70f, h * 0.60f), Offset(w * 0.70f, h * 0.25f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(w * 0.41f, h * 0.31f), Offset(w * 0.70f, h * 0.25f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            }
            "bixby" in key -> {
                drawRect(Color(0xFF3B82F6).copy(alpha = alpha))
                drawLine(Color.White, Offset(w * 0.36f, h * 0.24f), Offset(w * 0.36f, h * 0.60f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawCircle(Color.White, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.56f), style = stroke)
            }
            "google.android.gm" in key || label.equals("Gmail", ignoreCase = true) -> {
                drawRect(Color(0xFFF8FAFC).copy(alpha = alpha))
                val mPath = Path().apply {
                    moveTo(w * 0.20f, h * 0.72f)
                    lineTo(w * 0.20f, h * 0.32f)
                    lineTo(w * 0.50f, h * 0.54f)
                    lineTo(w * 0.80f, h * 0.32f)
                    lineTo(w * 0.80f, h * 0.72f)
                }
                drawPath(mPath, Color(0xFFEA4335), style = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "youtube.music" in key || label.startsWith("YT Music", ignoreCase = true) -> {
                drawRect(Color(0xFFF8FAFC).copy(alpha = alpha))
                drawCircle(Color(0xFFFF0000), radius = w * 0.33f, center = Offset(w * 0.50f, h * 0.50f))
                val play = Path().apply {
                    moveTo(w * 0.44f, h * 0.39f)
                    lineTo(w * 0.61f, h * 0.50f)
                    lineTo(w * 0.44f, h * 0.61f)
                    close()
                }
                drawPath(play, Color.White)
            }
            "youtube" in key -> {
                drawRect(Color(0xFFF8FAFC).copy(alpha = alpha))
                drawRoundRect(Color(0xFFFF0000), topLeft = Offset(w * 0.16f, h * 0.26f), size = Size(w * 0.68f, h * 0.48f), cornerRadius = CornerRadius(w * 0.14f, w * 0.14f))
                val play = Path().apply {
                    moveTo(w * 0.43f, h * 0.39f)
                    lineTo(w * 0.61f, h * 0.50f)
                    lineTo(w * 0.43f, h * 0.61f)
                    close()
                }
                drawPath(play, Color.White)
            }
            "samsung.android.messaging" in key || label.contains("Messages (Samsung)", ignoreCase = true) -> {
                drawRect(Color(0xFF0284C7).copy(alpha = alpha))
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(w * 0.20f, h * 0.24f),
                    size = Size(w * 0.60f, h * 0.44f),
                    cornerRadius = CornerRadius(w * 0.18f, w * 0.18f),
                )
                drawCircle(Color(0xFF0284C7), radius = w * 0.042f, center = Offset(w * 0.37f, h * 0.46f))
                drawCircle(Color(0xFF0284C7), radius = w * 0.042f, center = Offset(w * 0.50f, h * 0.46f))
                drawCircle(Color(0xFF0284C7), radius = w * 0.042f, center = Offset(w * 0.63f, h * 0.46f))
            }
            "dialer" in key || label.equals("Phone", ignoreCase = true) || label.startsWith("Phone (", ignoreCase = true) -> {
                drawRect(Color(0xFF16A34A).copy(alpha = alpha))
                val p = Path().apply {
                    moveTo(w * 0.30f, h * 0.25f)
                    lineTo(w * 0.41f, h * 0.25f)
                    lineTo(w * 0.46f, h * 0.39f)
                    lineTo(w * 0.39f, h * 0.45f)
                    cubicTo(w * 0.43f, h * 0.54f, w * 0.48f, h * 0.59f, w * 0.56f, h * 0.62f)
                    lineTo(w * 0.62f, h * 0.55f)
                    lineTo(w * 0.75f, h * 0.60f)
                    lineTo(w * 0.75f, h * 0.71f)
                    cubicTo(w * 0.75f, h * 0.77f, w * 0.67f, h * 0.79f, w * 0.59f, h * 0.76f)
                    cubicTo(w * 0.39f, h * 0.69f, w * 0.31f, h * 0.58f, w * 0.25f, h * 0.41f)
                    cubicTo(w * 0.23f, h * 0.32f, w * 0.25f, h * 0.25f, w * 0.30f, h * 0.25f)
                    close()
                }
                drawPath(p, Color.White)
            }
            "camera" in key -> {
                drawRect(Color(0xFF1E293B).copy(alpha = alpha))
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(w * 0.18f, h * 0.30f),
                    size = Size(w * 0.64f, h * 0.46f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(w * 0.36f, h * 0.22f),
                    size = Size(w * 0.28f, h * 0.12f),
                    cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
                )
                drawCircle(Color(0xFF0284C7), radius = w * 0.15f, center = Offset(w * 0.50f, h * 0.53f))
                drawCircle(Color(0xFF38BDF8), radius = w * 0.07f, center = Offset(w * 0.50f, h * 0.53f))
                drawCircle(Color(0xFFEF4444), radius = w * 0.032f, center = Offset(w * 0.71f, h * 0.38f))
            }
            "calculator" in key -> {
                drawRect(Color(0xFF0F766E).copy(alpha = alpha))
                drawRoundRect(
                    color = Color(0xFFCCFBF1),
                    topLeft = Offset(w * 0.20f, h * 0.18f),
                    size = Size(w * 0.60f, h * 0.18f),
                    cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
                )
                val btnPositions = listOf(
                    Offset(0.28f, 0.50f) to Color.White,
                    Offset(0.50f, 0.50f) to Color.White,
                    Offset(0.72f, 0.50f) to Color(0xFFFBBF24),
                    Offset(0.28f, 0.70f) to Color.White,
                    Offset(0.50f, 0.70f) to Color.White,
                    Offset(0.72f, 0.70f) to Color(0xFF34D399),
                )
                for ((pt, col) in btnPositions) {
                    drawCircle(col, radius = w * 0.075f, center = Offset(w * pt.x, h * pt.y))
                }
            }
            "spotify" in key || "music" in key -> {
                drawRect(Color(0xFF1DB954).copy(alpha = alpha))
                for ((idx, yFrac) in listOf(0.36f, 0.51f, 0.66f).withIndex()) {
                    val inset = idx * 0.045f
                    val arc = Path().apply {
                        moveTo(w * (0.23f + inset), h * (yFrac + 0.02f))
                        quadraticTo(w * 0.50f, h * (yFrac - 0.08f), w * (0.77f - inset), h * (yFrac + 0.05f))
                    }
                    drawPath(arc, Color(0xFF0A140E), style = Stroke(width = w * (0.085f - idx * 0.01f), cap = StrokeCap.Round))
                }
            }
            "duolingo" in key -> {
                drawRect(Color(0xFF58CC02).copy(alpha = alpha))
                drawCircle(Color.White, radius = w * 0.14f, center = Offset(w * 0.35f, h * 0.45f))
                drawCircle(Color.White, radius = w * 0.14f, center = Offset(w * 0.65f, h * 0.45f))
                drawCircle(Color(0xFF1E293B), radius = w * 0.065f, center = Offset(w * 0.36f, h * 0.45f))
                drawCircle(Color(0xFF1E293B), radius = w * 0.065f, center = Offset(w * 0.64f, h * 0.45f))
                val beak = Path().apply {
                    moveTo(w * 0.43f, h * 0.56f)
                    lineTo(w * 0.57f, h * 0.56f)
                    lineTo(w * 0.50f, h * 0.69f)
                    close()
                }
                drawPath(beak, Color(0xFFFF9600))
            }
            "khan" in key -> {
                drawRect(Color(0xFF14BF96).copy(alpha = alpha))
                val leafL = Path().apply {
                    moveTo(w * 0.50f, h * 0.75f)
                    cubicTo(w * 0.22f, h * 0.66f, w * 0.20f, h * 0.34f, w * 0.47f, h * 0.30f)
                    cubicTo(w * 0.49f, h * 0.48f, w * 0.49f, h * 0.60f, w * 0.50f, h * 0.75f)
                    close()
                }
                val leafR = Path().apply {
                    moveTo(w * 0.50f, h * 0.75f)
                    cubicTo(w * 0.78f, h * 0.66f, w * 0.80f, h * 0.34f, w * 0.53f, h * 0.30f)
                    cubicTo(w * 0.51f, h * 0.48f, w * 0.51f, h * 0.60f, w * 0.50f, h * 0.75f)
                    close()
                }
                drawPath(leafL, Color.White)
                drawPath(leafR, Color.White)
                drawCircle(Color.White, radius = w * 0.08f, center = Offset(w * 0.50f, h * 0.24f))
            }
            "roblox" in key -> {
                drawRect(Color(0xFF18181B).copy(alpha = alpha))
                val outer = Path().apply {
                    moveTo(w * 0.34f, h * 0.20f)
                    lineTo(w * 0.80f, h * 0.34f)
                    lineTo(w * 0.66f, h * 0.80f)
                    lineTo(w * 0.20f, h * 0.66f)
                    close()
                }
                drawPath(outer, Color.White)
                val inner = Path().apply {
                    moveTo(w * 0.46f, h * 0.41f)
                    lineTo(w * 0.59f, h * 0.45f)
                    lineTo(w * 0.55f, h * 0.58f)
                    lineTo(w * 0.42f, h * 0.54f)
                    close()
                }
                drawPath(inner, Color(0xFF18181B))
            }
            "photos" in key || "gallery" in key -> {
                drawRect(Color(0xFFF8FAFC).copy(alpha = alpha))
                drawCircle(Color(0xFFEA4335), radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.33f))
                drawCircle(Color(0xFFFBBC04), radius = w * 0.16f, center = Offset(w * 0.67f, h * 0.50f))
                drawCircle(Color(0xFF34A853), radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.67f))
                drawCircle(Color(0xFF4285F4), radius = w * 0.16f, center = Offset(w * 0.33f, h * 0.50f))
            }
            "maps" in key -> {
                drawRect(Color(0xFFE8F5E9).copy(alpha = alpha))
                drawLine(Color(0xFFFBC02D), Offset(0f, h * 0.62f), Offset(w, h * 0.34f), strokeWidth = w * 0.16f)
                drawCircle(Color(0xFFEA4335), radius = w * 0.18f, center = Offset(w * 0.52f, h * 0.42f))
                drawCircle(Color.White, radius = w * 0.07f, center = Offset(w * 0.52f, h * 0.42f))
            }
            "vending" in key || "play store" in key -> {
                drawRect(Color(0xFFF8FAFC).copy(alpha = alpha))
                val tri = Path().apply {
                    moveTo(w * 0.28f, h * 0.22f)
                    lineTo(w * 0.76f, h * 0.50f)
                    lineTo(w * 0.28f, h * 0.78f)
                    close()
                }
                drawPath(tri, Color(0xFF34A853))
                val top = Path().apply {
                    moveTo(w * 0.28f, h * 0.22f)
                    lineTo(w * 0.56f, h * 0.38f)
                    lineTo(w * 0.44f, h * 0.50f)
                    close()
                }
                drawPath(top, Color(0xFF4285F4))
                val bot = Path().apply {
                    moveTo(w * 0.28f, h * 0.78f)
                    lineTo(w * 0.56f, h * 0.62f)
                    lineTo(w * 0.44f, h * 0.50f)
                    close()
                }
                drawPath(bot, Color(0xFFEA4335))
            }
            "clock" in key -> {
                drawRect(Color(0xFF2563EB).copy(alpha = alpha))
                drawCircle(Color.White, radius = w * 0.30f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(Color.White, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.50f, h * 0.32f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.64f, h * 0.56f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            }
            "messaging" in key || "messages" in key -> {
                drawRect(Color(0xFF2563EB).copy(alpha = alpha))
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(w * 0.20f, h * 0.24f),
                    size = Size(w * 0.60f, h * 0.44f),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                )
                drawLine(Color(0xFF2563EB), Offset(w * 0.32f, h * 0.41f), Offset(w * 0.68f, h * 0.41f), strokeWidth = w * 0.065f, cap = StrokeCap.Round)
                drawLine(Color(0xFF2563EB), Offset(w * 0.32f, h * 0.53f), Offset(w * 0.56f, h * 0.53f), strokeWidth = w * 0.065f, cap = StrokeCap.Round)
            }
            "calendar" in key -> {
                drawRect(Color.White.copy(alpha = alpha))
                drawRect(Color(0xFF2563EB), topLeft = Offset.Zero, size = Size(w, h * 0.30f))
                for (r in 0..1) {
                    for (c in 0..2) {
                        drawCircle(
                            color = if (r == 1 && c == 1) Color(0xFFEA4335) else Color(0xFF64748B),
                            radius = w * 0.06f,
                            center = Offset(w * (0.28f + c * 0.22f), h * (0.50f + r * 0.20f)),
                        )
                    }
                }
            }
            "contacts" in key -> {
                drawRect(Color(0xFF4F46E5).copy(alpha = alpha))
                drawCircle(Color.White, radius = w * 0.13f, center = Offset(w * 0.50f, h * 0.37f))
                val shoulders = Path().apply {
                    moveTo(w * 0.26f, h * 0.74f)
                    quadraticTo(w * 0.50f, h * 0.52f, w * 0.74f, h * 0.74f)
                    close()
                }
                drawPath(shoulders, Color.White)
            }
            "chrome" in key || "browser" in key -> {
                drawRect(Color(0xFFF8FAFC).copy(alpha = alpha))
                drawCircle(Color(0xFFEA4335), radius = w * 0.32f, center = Offset(w * 0.50f, h * 0.50f))
                drawCircle(Color.White, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.50f))
                drawCircle(Color(0xFF2563EB), radius = w * 0.12f, center = Offset(w * 0.50f, h * 0.50f))
            }
            else -> {
                drawRect(Color(0xFF006A64).copy(alpha = alpha))
                for (r in 0..1) {
                    for (c in 0..1) {
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(w * (0.24f + c * 0.30f), h * (0.24f + r * 0.30f)),
                            size = Size(w * 0.22f, h * 0.22f),
                            cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
                        )
                    }
                }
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
    schoolZone: SchoolZoneConfig? = null,
    otherChildren: List<String> = emptyList(),
    sharedSummaryTitle: String = "",
    sharedSummaryBody: String = "",
    onCopySettingsToSiblings: ((List<String>, Boolean, Boolean, Boolean) -> Unit)? = null,
    onBack: () -> Unit,
    onOpenPhoneHealth: () -> Unit,
    onOpenEditChild: () -> Unit,
    onOpenPolicyEditor: (WeeklyPolicyModel?) -> Unit,
    onTogglePlayStore: (Boolean) -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenHomePreview: () -> Unit,
) {
    fun countVisibleApps(pol: WeeklyPolicyModel): Int =
        resolveVisiblePolicyApps(installedMap, catalog, pol.apps).size

    val defaultPol = policies.firstOrNull { it.isDefault } ?: policies.firstOrNull()
    val defaultVisibleCount = if (defaultPol != null) countVisibleApps(defaultPol) else 0
    val dayOrder = listOf(1, 2, 3, 4, 5, 6, 0) // Mon..Sun
    val dayHeaders = listOf("M", "T", "W", "T", "F", "S", "S")
    var showCopyDialog by remember { mutableStateOf(false) }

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

            if (otherChildren.isNotEmpty() && sharedSummaryBody.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFFF3F8F7),
                    border = BorderStroke(1.dp, Color(0xFF004541).copy(alpha = 0.18f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                sharedSummaryTitle.ifBlank { "Shared Family Settings" },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                sharedSummaryBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (canEdit && onCopySettingsToSiblings != null) {
                            OutlinedButton(
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = { showCopyDialog = true },
                            ) { Text("Copy to Kids…", maxLines = 1, softWrap = false) }
                        }
                    }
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

                    // Row 3: School Location & Alert
                    val schoolPol = policies.firstOrNull { it.id == "school" }
                        ?: policies.firstOrNull { !it.isDefault && it.name.contains("school", ignoreCase = true) }
                    if (schoolPol != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = canEdit) { onOpenPolicyEditor(schoolPol) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "School Location & Alert",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (schoolZone?.enabled == true) {
                                        "${schoolZone.label} · ${schoolZone.radiusMeters} m · ${schoolZone.graceMinutes}m grace"
                                    } else {
                                        "Off · Tap to alert if away during School Hours"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                if (schoolZone?.enabled == true) "Edit ›" else "Set ›",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    }

                    // Row 4: Preview Home Screen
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

    if (showCopyDialog && otherChildren.isNotEmpty() && onCopySettingsToSiblings != null) {
        var selectedSibs by remember(otherChildren) { mutableStateOf(otherChildren.toSet()) }
        var incPols by remember { mutableStateOf(true) }
        var incNet by remember { mutableStateOf(true) }
        var incPlay by remember { mutableStateOf(true) }
        @OptIn(ExperimentalLayoutApi::class)
        AlertDialog(
            onDismissRequest = { showCopyDialog = false },
            title = { Text("Copy $child’s Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Apply $child’s settings to siblings in one tap. You can still customize any child individually afterward.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Apply to children", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        otherChildren.forEach { sib ->
                            val isOn = sib in selectedSibs
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isOn) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                border = BorderStroke(1.dp, if (isOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                                modifier = Modifier.clickable {
                                    selectedSibs = if (isOn) selectedSibs - sib else selectedSibs + sib
                                },
                            ) {
                                Text(
                                    sib,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isOn) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    Text("Settings to copy", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    listOf(
                        Triple("Weekly Schedule & Approved Apps", incPols) { v: Boolean -> incPols = v },
                        Triple("Web & DNS Safety", incNet) { v: Boolean -> incNet = v },
                        Triple("Google Play Store Auto-Quarantine", incPlay) { v: Boolean -> incPlay = v },
                    ).forEach { (lbl, checked, setter) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { setter(!checked) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(lbl, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = checked, onCheckedChange = setter)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && selectedSibs.isNotEmpty() && (incPols || incNet || incPlay),
                    onClick = {
                        showCopyDialog = false
                        onCopySettingsToSiblings(selectedSibs.toList(), incPols, incNet, incPlay)
                    },
                ) { Text("Apply Settings", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { showCopyDialog = false }) { Text("Cancel") }
            },
        )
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
    otherChildren: List<String> = emptyList(),
    schoolZone: SchoolZoneConfig? = null,
    latestChildLocation: GpsTrackPoint? = null,
    onCancel: () -> Unit,
    onSave: (WeeklyPolicyModel, List<String>, SchoolZoneConfig?) -> Unit,
    onDelete: ((List<String>) -> Unit)?,
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isNew = existing == null
    var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
    var color by remember(existing) { mutableStateOf(existing?.color ?: "amber") }
    val isDefault = existing?.isDefault == true
    val editorSeed = remember(installedMap, catalog, existing) {
        buildPolicyEditorItems(installedMap, catalog, existing?.apps)
    }
    val allApps = editorSeed.first
    var selectedApps by remember(existing, installedMap.keys) {
        mutableStateOf(editorSeed.second)
    }
    var selectedDays by remember(existing) {
        mutableStateOf(existing?.windows?.firstOrNull()?.days?.toSet() ?: setOf(1, 2, 3, 4, 5))
    }
    var startTime by remember(existing) { mutableStateOf(existing?.windows?.firstOrNull()?.start ?: "08:00") }
    var endTime by remember(existing) { mutableStateOf(existing?.windows?.firstOrNull()?.end ?: "15:00") }
    var appFilter by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var alsoApplySiblings by remember(existing, child) { mutableStateOf(emptySet<String>()) }
    var schoolEnabled by remember(existing, schoolZone) { mutableStateOf(schoolZone?.enabled == true) }
    var schoolLabel by remember(existing, schoolZone) { mutableStateOf(schoolZone?.label ?: "") }
    var schoolLat by remember(existing, schoolZone) {
        mutableStateOf(if (schoolZone != null && (schoolZone.lat != 0.0 || schoolZone.lon != 0.0)) schoolZone.lat.toString() else "")
    }
    var schoolLon by remember(existing, schoolZone) {
        mutableStateOf(if (schoolZone != null && (schoolZone.lat != 0.0 || schoolZone.lon != 0.0)) schoolZone.lon.toString() else "")
    }
    var schoolRadius by remember(existing, schoolZone) { mutableStateOf((schoolZone?.radiusMeters ?: 250).toString()) }
    var schoolGrace by remember(existing, schoolZone) { mutableStateOf((schoolZone?.graceMinutes ?: 10).toString()) }
    var schoolLocHint by remember { mutableStateOf("") }
    val showSchoolZoneCard = !isDefault && (existing?.id == "school" || name.contains("school", ignoreCase = true))

    val filteredApps = remember(allApps, appFilter) {
        val q = appFilter.trim().lowercase()
        if (q.isEmpty()) allApps else allApps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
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
        var pendingZone: SchoolZoneConfig? = null
        if (showSchoolZoneCard && (schoolEnabled || schoolZone != null)) {
            val rInt = schoolRadius.trim().toIntOrNull()
            val gInt = schoolGrace.trim().toIntOrNull()
            val latVal = schoolLat.trim().toDoubleOrNull()
            val lonVal = schoolLon.trim().toDoubleOrNull()
            if (rInt == null || rInt !in 100..2000) {
                localError = "School radius must be between 100 and 2000 meters."
                return@save
            }
            if (gInt == null || gInt !in 0..60) {
                localError = "Grace period must be between 0 and 60 minutes."
                return@save
            }
            if (schoolEnabled) {
                if (latVal == null || lonVal == null || !latVal.isFinite() || !lonVal.isFinite() ||
                    latVal !in -90.0..90.0 || lonVal !in -180.0..180.0 ||
                    (kotlin.math.abs(latVal) < 1e-5 && kotlin.math.abs(lonVal) < 1e-5)
                ) {
                    localError = "Set a valid school latitude and longitude (or tap Use current location)."
                    return@save
                }
            }
            pendingZone = SchoolZoneConfig(
                enabled = schoolEnabled,
                label = schoolLabel.trim().take(64).ifBlank { "School" },
                lat = latVal ?: schoolZone?.lat ?: 0.0,
                lon = lonVal ?: schoolZone?.lon ?: 0.0,
                radiusMeters = rInt,
                graceMinutes = gInt,
            )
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
            alsoApplySiblings.toList(),
            pendingZone,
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

            // Section 2b: School Location & Alert Geofence (School Hours policies)
            if (showSchoolZoneCard) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "School Location & Alert",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Alert parents if $child is outside this zone during School Hours.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = schoolEnabled, onCheckedChange = { schoolEnabled = it })
                        }
                        if (schoolEnabled || schoolZone != null) {
                            OutlinedTextField(
                                value = schoolLabel,
                                onValueChange = { if (it.length <= 64) schoolLabel = it },
                                label = { Text("School Name") },
                                placeholder = { Text("Lincoln High School") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    val pt = latestChildLocation
                                    if (pt != null) {
                                        schoolLat = "%.6f".format(java.util.Locale.US, pt.lat)
                                        schoolLon = "%.6f".format(java.util.Locale.US, pt.lon)
                                        schoolLocHint = "Set from $child’s latest GPS fix (±${pt.acc} m)."
                                    } else {
                                        schoolLocHint = "No recent GPS fix yet for $child. Enter coordinates or tap Locate Now on the Map tab."
                                    }
                                },
                            ) {
                                Text("Use $child’s Current Location", maxLines = 1, softWrap = false)
                            }
                            if (schoolLocHint.isNotBlank()) {
                                Text(
                                    schoolLocHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = schoolLat,
                                    onValueChange = { schoolLat = it },
                                    label = { Text("Latitude") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = schoolLon,
                                    onValueChange = { schoolLon = it },
                                    label = { Text("Longitude") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = schoolRadius,
                                    onValueChange = { schoolRadius = it.filter(Char::isDigit) },
                                    label = { Text("Radius (m)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = schoolGrace,
                                    onValueChange = { schoolGrace = it.filter(Char::isDigit) },
                                    label = { Text("Grace (min)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(150, 250, 500).forEach { r ->
                                    FilterChip(
                                        selected = schoolRadius == r.toString(),
                                        onClick = { schoolRadius = r.toString() },
                                        label = { Text("${r}m", maxLines = 1, softWrap = false) },
                                    )
                                }
                            }
                        }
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
                    val allowedTileCount = allApps.count { item -> item.pkgs.any { it in selectedApps } }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Allowed Apps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Surface(color = Color(0xFFDCFCE7), shape = RoundedCornerShape(999.dp)) {
                            Text(
                                "$allowedTileCount allowed",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF14532D),
                            )
                        }
                    }
                    Text(
                        "Tap apps $child can use during ${name.ifBlank { "this policy" }}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (allApps.size > 6) {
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
                                rowItems.forEach { item ->
                                    val pkg = item.pkg
                                    val title = item.label
                                    val allowed = item.pkgs.any { it in selectedApps }
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                selectedApps = if (allowed) {
                                                    selectedApps - item.pkgs.toSet()
                                                } else {
                                                    selectedApps + item.pkgs
                                                }
                                            },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (allowed) Color(0xFFECFDF5) else Color(0xFFF8FAF9),
                                        border = BorderStroke(
                                            width = if (allowed) 1.5.dp else 1.dp,
                                            color = if (allowed) Color(0xFF004541) else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                        ),
                                    ) {
                                        Box(modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp)) {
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
                                                    maxLines = 2,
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

            if (otherChildren.isNotEmpty()) {
                @OptIn(ExperimentalLayoutApi::class)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Also update this policy for", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Leave unselected to change only $child, or tap siblings to apply this policy together.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            otherChildren.forEach { sib ->
                                val isSel = sib in alsoApplySiblings
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (isSel) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                    border = BorderStroke(1.dp, if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                                    modifier = Modifier.clickable {
                                        alsoApplySiblings = if (isSel) alsoApplySiblings - sib else alsoApplySiblings + sib
                                    },
                                ) {
                                    Text(
                                        sib,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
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
            text = {
                Text(
                    if (alsoApplySiblings.isEmpty()) {
                        "Removes this scheduled policy from $child’s weekly calendar."
                    } else {
                        "Removes this scheduled policy from $child and ${alsoApplySiblings.joinToString(", ")}."
                    },
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmDelete = false
                        onDelete(alsoApplySiblings.toList())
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

@Composable
internal fun NavPhoneDeviceIcon(tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    ComposeCanvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.24f, h * 0.10f),
            size = Size(w * 0.52f, h * 0.80f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = stroke,
        )
        drawCircle(color = tint, radius = w * 0.045f, center = Offset(w * 0.50f, h * 0.78f))
    }
}

/* Unified Full-Screen Phone Health & Controls (combines "This Phone" + "Phone Health" for all parent devices) */
@Composable
internal fun NativePhoneHealthScreen(
    child: String,
    pillText: String,
    pillKind: String,
    busy: Boolean,
    isOwner: Boolean,
    canEdit: Boolean,
    isChildParentMode: Boolean,
    localDeviceId: String?,
    childPhones: List<Pair<String, JSONObject>>,
    deviceLabels: Map<String, String>,
    dnsSummary: String,
    qrBitmap: Bitmap?,
    qrSecondsLeft: Long,
    onBack: () -> Unit,
    onConfirmCode: (deviceId: String, code: String) -> Unit,
    onPairThisPhone: () -> Unit,
    onShowPairingQr: () -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenHomePreview: () -> Unit,
    onRequestLocalPhonePerm: () -> Unit,
    onRequestLocalLocationPerm: () -> Unit = {},
    localLocationTick: Int = 0,
    onLocalStatusUpdated: (String) -> Unit,
    onLockThisPhoneNow: () -> Unit,
    onRefreshAndSync: (isLocalDevice: Boolean) -> Unit,
    onRemoteCommand: (deviceId: String, command: String, extra: JSONObject) -> Unit,
    onDisconnectDevice: (deviceId: String) -> Unit,
) {
    val ctx = LocalContext.current
    var localTick by remember { mutableStateOf(0) }
    var confirmCode by remember { mutableStateOf("") }
    var pinDialogDevice by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var phraseConfirmAction by remember {
        mutableStateOf<Triple<String, String, (String) -> Unit>?>(null)
    }

    val isPairedToThisChild = isChildParentMode && localDeviceId != null && childPhones.any { it.first == localDeviceId }

    @Composable
    fun HealthPill(text: String, kind: String) {
        val (bg, fg) = when (kind) {
            "ok" -> Color(0xFFDCFCE7) to Color(0xFF14532D)
            "warn" -> Color(0xFFFEF3C7) to Color(0xFF78350F)
            "info" -> Color(0xFFE0F2F0) to Color(0xFF004541)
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

    Column(modifier = Modifier.fillMaxSize()) {
        CleanTopSheetBar(
            backLabel = "‹ Back",
            title = "$child · Phone Health",
            onBack = onBack,
            trailing = { HealthPill(pillText, pillKind) },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            localTick // re-read local flags when mutated

            childPhones.forEach { (deviceId, info) ->
                val isThisPhone = isChildParentMode && deviceId == localDeviceId
                val friendlyName = deviceLabels[deviceId] ?: "$child’s Android Phone"
                val confirmed = info.optBoolean("confirmed", false)

                if (!confirmed) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(color = Color(0xFFE0F2F0), shape = RoundedCornerShape(10.dp), modifier = Modifier.size(38.dp)) {
                                    Box(contentAlignment = Alignment.Center) { NavPhoneDeviceIcon(Color(0xFF004541)) }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(friendlyName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text("Awaiting 8-digit confirmation code", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                HealthPill("Confirm Code", "warn")
                            }
                            if (isOwner) {
                                val submit = {
                                    val digits = confirmCode.filter(Char::isDigit)
                                    if (!busy && digits.length == 8) {
                                        confirmCode = ""
                                        onConfirmCode(deviceId, digits)
                                    }
                                }
                                OutlinedTextField(
                                    value = confirmCode,
                                    onValueChange = { confirmCode = it },
                                    label = { Text("8-digit code shown on phone") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { submit() }),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = !busy && confirmCode.filter(Char::isDigit).length == 8,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = submit,
                                ) { Text("Confirm Phone", maxLines = 1, softWrap = false) }
                                TextButton(
                                    enabled = !busy,
                                    onClick = { onDisconnectDevice(deviceId) },
                                ) { Text("Cancel Pairing", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                    return@forEach
                }

                // Resolve live state (direct OS read when holding this phone, synced cloud report when remote!)
                val aPrefs = remember(isThisPhone) { if (isThisPhone) ctx.agentPrefs() else null }
                val effectiveIsOwner = if (isThisPhone) {
                    runCatching { ctx.agentOwner() }.getOrDefault(false)
                } else {
                    info.optBoolean("isOwner", info.optString("network") != "ordinary")
                }
                val effectiveInParent = if (isThisPhone) true else info.optBoolean("inParentMode", info.optString("status") == "Parent mode")
                val effectiveManagedKiosk = if (isThisPhone) {
                    aPrefs?.getBoolean("managedKiosk", false) == true
                } else {
                    info.optBoolean("managedKiosk", info.optString("status").lowercase().contains("locked kiosk"))
                }
                val effectiveLockLost = if (isThisPhone) {
                    aPrefs?.getBoolean("lockTaskLost", false) == true
                } else {
                    info.optBoolean("lockInterrupted", false)
                }
                val effectiveCallsOk = if (isThisPhone) {
                    runCatching { ctx.agentRequiredPermissionsReady() }.getOrDefault(true)
                } else {
                    info.optString("settingsReceipt") == "current" &&
                        info.optBoolean("dialerReady", false) &&
                        info.optBoolean("phoneStateAccess", true)
                }
                val effectiveLocationState = remember(isThisPhone, localTick, localLocationTick, info) {
                    if (isThisPhone) {
                        runCatching { ctx.agentChildLocationGrantState() }.getOrDefault("denied")
                    } else {
                        info.optString("locationAccess").takeIf { it in setOf("background", "foreground", "denied") }
                            ?: if (effectiveIsOwner) "background" else "unknown"
                    }
                }
                val effectiveAlarmsOk = if (isThisPhone) {
                    effectiveIsOwner && runCatching { KioskSupervisor(ctx).exactAccess() }.getOrDefault(true)
                } else {
                    info.optString("settingsReceipt") == "current" && info.optBoolean("timerAccess", true)
                }
                val effectiveDnsOk = if (isThisPhone) {
                    val pol = runCatching { ctx.agentPolicy() }.getOrNull()
                    pol == null || pol.optString("dns").isEmpty() ||
                        (aPrefs?.contains("networkChange") == true &&
                            runCatching { NetworkPolicy(ctx).setupIntact() }.getOrDefault(false))
                } else {
                    info.optString("network") == "matched"
                }
                val effectiveHasPin = if (isThisPhone) {
                    aPrefs?.contains("verifier") == true
                } else {
                    info.optBoolean("hasPin", true)
                }
                val effectivePinIsPw = if (isThisPhone) {
                    aPrefs?.getBoolean("recoveryPassword", false) == true
                } else {
                    info.optString("pinKind") == "password"
                }
                val lastSec = if (isThisPhone) {
                    (aPrefs?.getLong("lastPolicySyncAt", 0L) ?: 0L) / 1000L
                } else {
                    info.optLong("last", 0L)
                }
                val syncTimeText = if (lastSec > 0L) {
                    "Last synced " + java.text.DateFormat.getDateTimeInstance(
                        java.text.DateFormat.SHORT,
                        java.text.DateFormat.SHORT,
                    ).format(java.util.Date(lastSec * 1000L))
                } else "Waiting for first sync"
                val activePol = if (isThisPhone) {
                    runCatching { ctx.agentPolicy().optString("activePolicyName") }.getOrNull().orEmpty()
                } else {
                    info.optString("activePolicy")
                }
                val subLine = listOf(syncTimeText, activePol.takeIf { it.isNotBlank() }?.let { "$it policy" }).filterNotNull().joinToString(" · ")

                val pendingArr = info.optJSONArray("pendingActions")
                val pendingActions = buildList {
                    if (pendingArr != null) {
                        for (k in 0 until pendingArr.length()) {
                            pendingArr.optString(k).takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }
                }

                val kioskFullyReady = effectiveIsOwner && effectiveManagedKiosk && !effectiveLockLost
                val needsProtection = !effectiveIsOwner || !kioskFullyReady || !effectiveCallsOk || !effectiveDnsOk
                var googlePromptDone by remember(deviceId) {
                    mutableStateOf(aPrefs?.getBoolean("googleAccountPromptDone", false) ?: true)
                }
                var showAdvanced by remember(deviceId) { mutableStateOf(false) }
                var confirmDisconnect by remember(deviceId) { mutableStateOf(false) }

                // Card 1: Device Hero & Primary Action Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, Color(0xFF115E59).copy(alpha = 0.35f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(color = Color(0xFFE0F2F0), shape = RoundedCornerShape(10.dp), modifier = Modifier.size(40.dp)) {
                                Box(contentAlignment = Alignment.Center) { NavPhoneDeviceIcon(Color(0xFF004541)) }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        friendlyName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (isThisPhone) {
                                        HealthPill("This phone", "info")
                                    }
                                }
                                Text(
                                    subLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (!isThisPhone && pendingActions.isNotEmpty()) {
                            Surface(
                                color = Color(0xFFE0F2F0),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    pendingActions.forEach { msg ->
                                        Text(
                                            "• $msg",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = Color(0xFF004541),
                                        )
                                    }
                                }
                            }
                        }

                        if (!effectiveIsOwner) {
                            // Ordinary install -> Durable Kiosk Lock Setup (on-device OR remote!)
                            Surface(
                                color = Color(0xFFFEF3C7),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "Enable Durable Kiosk Lock",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF78350F),
                                    )
                                    if (isThisPhone) {
                                        val devEnabled = runCatching {
                                            Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
                                        }.getOrDefault(false)
                                        val usbEnabled = runCatching {
                                            Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
                                        }.getOrDefault(false)
                                        Text(
                                            "1. Turn on USB Debugging, 2. Pause Google account for 60s, 3. Plug into Chrome or Edge at familyphone.app/setup.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF78350F),
                                        )
                                        if (!devEnabled) {
                                            OutlinedButton(
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = {
                                                    runCatching { ctx.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
                                                        .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                                                },
                                            ) { Text("Open About Phone", maxLines = 1, softWrap = false) }
                                        } else if (!usbEnabled) {
                                            OutlinedButton(
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = {
                                                    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                                        .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                                                },
                                            ) { Text("Open Developer Options", maxLines = 1, softWrap = false) }
                                        }
                                        OutlinedButton(
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                aPrefs?.edit()?.putBoolean("googleAccountPromptDone", false)?.apply()
                                                googlePromptDone = false
                                                openManageAccounts(ctx)
                                            },
                                        ) { Text("Open Account Settings", maxLines = 1, softWrap = false) }
                                        Button(
                                            enabled = !busy,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                localTick++
                                                if (ctx.agentOwner()) {
                                                    Thread {
                                                        val msg = runCatching { ctx.agentEnableFullProtection() }
                                                            .getOrDefault("Durable Kiosk Lock enabled.")
                                                        onLocalStatusUpdated(msg)
                                                    }.start()
                                                } else {
                                                    onLocalStatusUpdated("Plug into a computer at familyphone.app/setup to activate Kiosk Lock, then tap Check Status.")
                                                }
                                            },
                                        ) { Text("Check Kiosk Status", maxLines = 1, softWrap = false) }
                                    } else {
                                        Text(
                                            "Plug $friendlyName into a computer and open familyphone.app/setup in Chrome or Edge for 1-click Durable Kiosk Lock.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF78350F),
                                        )
                                        OutlinedButton(
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                val sms = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                                                    putExtra("sms_body", "Open in Chrome or Edge on a computer with $friendlyName plugged in via USB: https://familyphone.app/setup")
                                                }
                                                runCatching { ctx.startActivity(sms) }
                                            },
                                        ) { Text("Text Computer Setup Link", maxLines = 1, softWrap = false) }
                                    }
                                }
                            }
                        } else {
                            if (isThisPhone && !googlePromptDone) {
                                Surface(
                                    color = Color(0xFFE0F2F0),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            "Google account paused during setup?",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF004541),
                                        )
                                        OutlinedButton(
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                aPrefs?.edit()?.putBoolean("googleAccountPromptDone", true)?.apply()
                                                googlePromptDone = true
                                                openAddGoogleAccount(ctx)
                                            },
                                        ) { Text("Sign In to Google Account", maxLines = 1, softWrap = false) }
                                        TextButton(
                                            onClick = {
                                                aPrefs?.edit()?.putBoolean("googleAccountPromptDone", true)?.apply()
                                                googlePromptDone = true
                                            },
                                        ) { Text("Already signed in · Dismiss", maxLines = 1, softWrap = false) }
                                    }
                                }
                            }

                            if (canEdit) {
                                when {
                                    needsProtection -> {
                                        Button(
                                            enabled = !busy,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth().height(48.dp),
                                            onClick = {
                                                if (isThisPhone) {
                                                    Thread {
                                                        runCatching { KioskSupervisor(ctx).acknowledgeInterruption() }
                                                        val msg = runCatching { ctx.agentEnableFullProtection() }
                                                            .getOrDefault("Phone protections enabled.")
                                                        localTick++
                                                        onLocalStatusUpdated(msg)
                                                    }.start()
                                                } else {
                                                    onRemoteCommand(deviceId, "lock_kids_mode", JSONObject())
                                                }
                                            },
                                        ) { Text("Enable Full Protection", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false) }
                                    }
                                    effectiveInParent -> {
                                        Button(
                                            enabled = !busy,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth().height(48.dp),
                                            onClick = {
                                                if (isThisPhone) {
                                                    onLockThisPhoneNow()
                                                } else {
                                                    onRemoteCommand(deviceId, "lock_kids_mode", JSONObject())
                                                }
                                            },
                                        ) { Text("Lock Back into Kids Mode", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false) }
                                    }
                                    else -> {
                                        OutlinedButton(
                                            enabled = !busy,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth().height(46.dp),
                                            onClick = {
                                                phraseConfirmAction = Triple(
                                                    "Unlock Parent Mode on $friendlyName?",
                                                    "Grants 15 minutes of Parent Mode on $friendlyName as soon as it checks in.",
                                                ) { phrase ->
                                                    onRemoteCommand(
                                                        deviceId,
                                                        "unlock_parent_mode",
                                                        JSONObject().put("minutes", 15).put("phrase", phrase),
                                                    )
                                                }
                                            },
                                        ) { Text("Unlock Parent Mode (15 min)", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false) }
                                    }
                                }
                            }
                        }
                    }
                }

                // Card 2: 4-Row Health Checklist (Actionable locally & remotely)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Health Checklist", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                        // Row 1: Durable Kiosk Lock
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Durable Kiosk Lock", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            when {
                                kioskFullyReady && !effectiveInParent -> HealthPill("✓ Locked", "ok")
                                kioskFullyReady && effectiveInParent -> HealthPill("Parent Mode", "info")
                                effectiveIsOwner && canEdit -> {
                                    OutlinedButton(
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        onClick = {
                                            if (isThisPhone) {
                                                runCatching { KioskSupervisor(ctx).acknowledgeInterruption() }
                                                runCatching { ctx.agentEnsureKioskEnabled() }
                                                localTick++
                                                onLocalStatusUpdated("Kiosk lock prepared.")
                                            } else {
                                                onRemoteCommand(deviceId, "lock_kids_mode", JSONObject())
                                            }
                                        },
                                    ) { Text("Lock", maxLines = 1, softWrap = false) }
                                }
                                else -> HealthPill("Setup Needed", "warn")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        // Row 2: Schedules & Alarms
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Schedules & Alarms", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            if (effectiveAlarmsOk) {
                                HealthPill("✓ Ready", "ok")
                            } else if (isThisPhone) {
                                OutlinedButton(
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    onClick = {
                                        runCatching {
                                            ctx.agentAlarmSettings()?.let { ctx.startActivity(it) }
                                        }
                                    },
                                ) { Text("Allow Alarms", maxLines = 1, softWrap = false) }
                            } else {
                                HealthPill("Allow on Phone", "warn")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        // Row 3: Calls & Voicemail
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Calls & Voicemail", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            if (effectiveCallsOk) {
                                HealthPill("✓ Ready", "ok")
                            } else if (isThisPhone) {
                                OutlinedButton(
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    onClick = onRequestLocalPhonePerm,
                                ) { Text("Allow", maxLines = 1, softWrap = false) }
                            } else {
                                HealthPill("Check Phone", "warn")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        // Row 4: Family Map Location (Google Play Prominent Disclosure gated)
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Family Map Location", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            when {
                                effectiveLocationState == "background" -> HealthPill("✓ All the Time", "ok")
                                isThisPhone -> {
                                    OutlinedButton(
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        onClick = onRequestLocalLocationPerm,
                                    ) {
                                        Text(
                                            if (effectiveLocationState == "foreground") "Allow All Time" else "Turn On",
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                                effectiveLocationState == "foreground" -> HealthPill("While Using", "warn")
                                effectiveLocationState == "denied" -> HealthPill("Allow on Phone", "warn")
                                else -> HealthPill("Waiting for Sync", "muted")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        // Row 4: Web & DNS Safety
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = canEdit) { onOpenDnsSettings() },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Web & DNS Safety", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    dnsSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (effectiveDnsOk) {
                                HealthPill("✓ Active", "ok")
                            } else if (isThisPhone && effectiveIsOwner) {
                                OutlinedButton(
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    onClick = {
                                        Thread {
                                            val pol = ctx.agentPolicy()
                                            val d = pol.optString("dns")
                                            if (d.isNotEmpty()) {
                                                val res = runCatching { NetworkPolicy(ctx).updateOrApply(d, pol.optString("vpn")) }
                                                    .getOrDefault("Updated DNS.")
                                                localTick++
                                                onLocalStatusUpdated(res)
                                            }
                                        }.start()
                                    },
                                ) { Text("Turn On", maxLines = 1, softWrap = false) }
                            } else {
                                Text(
                                    "Change ›",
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

                // Card 3: Universal Phone Controls (works from ANY parent phone, child phone, or web!)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column {
                        if (canEdit) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { pinDialogDevice = deviceId to effectivePinIsPw }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Parent Unlock PIN", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        when {
                                            !effectiveHasPin -> "Not set yet — required for offline unlock"
                                            effectivePinIsPw -> "Offline password configured"
                                            else -> "Offline PIN configured"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (!effectiveHasPin) Color(0xFF92400E) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!effectiveHasPin) {
                                    HealthPill("Set PIN", "warn")
                                } else {
                                    Text("Change ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Policy Sync", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text(syncTimeText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                enabled = !busy,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                onClick = { onRefreshAndSync(isThisPhone) },
                            ) { Text(if (isThisPhone) "Sync Now" else "Refresh", maxLines = 1, softWrap = false) }
                        }

                        if (isThisPhone) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Google & Device Accounts", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Add a 13+ or parent Google account here in Parent Mode for Play Store (Family Link supervised accounts require their own Device Owner).",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        onClick = { openAddGoogleAccount(ctx) },
                                    ) { Text("Add Google Account", maxLines = 1, softWrap = false) }
                                    TextButton(
                                        onClick = { openManageAccounts(ctx) },
                                    ) { Text("Manage ›", maxLines = 1, softWrap = false) }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenHomePreview() }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Home Screen Preview", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text("Check visible apps for $child", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("Preview ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        }
                    }
                }

                // Tucked Advanced & Unpair Footer for this device
                if (canEdit) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { showAdvanced = !showAdvanced; confirmDisconnect = false }) {
                            Text(
                                if (showAdvanced) "Advanced & Unpair ⌃" else "Advanced & Unpair ⌄",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (showAdvanced) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (isThisPhone) {
                                    OutlinedButton(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            ctx.startActivity(Intent().setClassName(ctx.packageName, "org.kidsphone.launcher.Home"))
                                        },
                                    ) { Text("Preview Kids Launcher Unlocked", maxLines = 1, softWrap = false) }
                                }

                                if (effectiveIsOwner) {
                                    OutlinedButton(
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            if (isThisPhone) {
                                                val msg = runCatching { KioskSupervisor(ctx).configure(false) }
                                                    .getOrDefault("Kiosk paused.")
                                                localTick++
                                                onLocalStatusUpdated(msg)
                                            } else {
                                                phraseConfirmAction = Triple(
                                                    "Pause Kiosk Lock on $friendlyName?",
                                                    "Releases kiosk lockdown on $friendlyName on its next check-in until you re-enable protection.",
                                                ) { phrase ->
                                                    onRemoteCommand(deviceId, "release_kiosk", JSONObject().put("phrase", phrase))
                                                }
                                            }
                                        },
                                    ) { Text("Temporarily Pause Kiosk Lock", maxLines = 1, softWrap = false) }
                                }

                                if (isOwner && effectiveIsOwner) {
                                    OutlinedButton(
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth(),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                                        onClick = {
                                            phraseConfirmAction = Triple(
                                                "Remove Protection from $friendlyName?",
                                                "Releases all kiosk and DNS protections so Family Phone can be uninstalled from $friendlyName.",
                                            ) { phrase ->
                                                if (isThisPhone) {
                                                    Thread {
                                                        ctx.agentReleaseAllDeviceOwnerProtections("manual parent removal")
                                                        localTick++
                                                        onLocalStatusUpdated("Protection removed. Family Phone can now be uninstalled.")
                                                    }.start()
                                                } else {
                                                    onRemoteCommand(deviceId, "remove_device_owner", JSONObject().put("phrase", phrase))
                                                }
                                            }
                                        },
                                    ) { Text("Remove Protection (Allow Uninstall)", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false) }
                                }

                                if (isOwner) {
                                    if (!confirmDisconnect) {
                                        TextButton(
                                            enabled = !busy,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = { confirmDisconnect = true },
                                        ) { Text("Disconnect Phone from $child", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false) }
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (effectiveIsOwner) {
                                                Text(
                                                    if (isThisPhone) {
                                                        "Releasing Kiosk Lock & DNS on this phone before disconnecting so it isn’t left locked."
                                                    } else {
                                                        "Note: Disconnecting cuts cloud access while keeping local Kids Mode active on $friendlyName (unlockable via Offline PIN). Use Remove Protection above first to release Kiosk Lock remotely."
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    enabled = !busy,
                                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        confirmDisconnect = false
                                                        if (isThisPhone) {
                                                            runCatching { KioskSupervisor(ctx).configureFromRemote(false) }
                                                            runCatching { NetworkPolicy(ctx).forceClearAllAdminNetworkState() }
                                                            aPrefs?.edit()
                                                                ?.remove("hosts")?.remove("id")?.remove("proof")
                                                                ?.remove("policy")?.remove("studio")?.remove("boundary")
                                                                ?.commit()
                                                        }
                                                        onDisconnectDevice(deviceId)
                                                    },
                                                ) { Text(if (isThisPhone && effectiveIsOwner) "Release & Disconnect" else "Confirm Disconnect", maxLines = 1, softWrap = false) }
                                                OutlinedButton(
                                                    modifier = Modifier.weight(1f),
                                                    onClick = { confirmDisconnect = false },
                                                ) { Text("Cancel", maxLines = 1, softWrap = false) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Card 4: Pair a Phone (1-tap Pair This Phone when holding unpaired child device, or Pairing QR)
            if (isOwner) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (childPhones.isEmpty()) "Pair $child’s Phone" else "Add Another Phone",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (isChildParentMode && !isPairedToThisChild) {
                                "Holding $child’s phone right now? Link it in one tap — no QR code needed."
                            } else {
                                "Install Family Phone on the child’s device and sign in to pair in one tap, or scan a pairing QR code below."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (isChildParentMode && !isPairedToThisChild) {
                            Button(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onPairThisPhone,
                            ) { Text("Pair This Phone to $child", maxLines = 1, softWrap = false) }
                        }
                        if (qrBitmap != null) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    if (qrSecondsLeft > 0) "QR expires in ${qrSecondsLeft / 60}:${(qrSecondsLeft % 60).toString().padStart(2, '0')}"
                                    else "QR expired — tap below for a new QR",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (qrSecondsLeft > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                                Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "Pairing QR", modifier = Modifier.size(190.dp))
                            }
                        }
                        OutlinedButton(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onShowPairingQr,
                        ) {
                            Text(
                                if (childPhones.isNotEmpty()) "Pair Another Phone (QR)" else "Show Pairing QR Code",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    // Universal Set / Reset Offline Parent Unlock PIN Dialog
    pinDialogDevice?.let { (targetDeviceId, currentIsPw) ->
        var usePw by remember { mutableStateOf(currentIsPw) }
        var newSecret by remember { mutableStateOf("") }
        var confirmSecret by remember { mutableStateOf("") }
        var accountPhrase by remember { mutableStateOf("") }
        val validNew = agentValidRecovery(newSecret, usePw) && newSecret == confirmSecret
        val readyToSave = !busy && validNew && accountPhrase.length >= 8
        val submitPinChange = {
            if (readyToSave) {
                val payload = JSONObject()
                    .put("isPassword", usePw)
                    .put("value", newSecret)
                    .put("phrase", accountPhrase)
                pinDialogDevice = null
                onRemoteCommand(targetDeviceId, "set_recovery_pin", payload)
            }
        }
        AlertDialog(
            onDismissRequest = { pinDialogDevice = null },
            title = { Text("Set Parent Unlock PIN") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Updates the offline Parent Mode unlock ${if (usePw) "password" else "PIN"} for ${deviceLabels[targetDeviceId] ?: "$child’s phone"}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to "4–16 Digit PIN", true to "Password").forEach { (pwOpt, lbl) ->
                            val sel = usePw == pwOpt
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                border = BorderStroke(1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                                modifier = Modifier.weight(1f).clickable {
                                    usePw = pwOpt
                                    newSecret = ""
                                    confirmSecret = ""
                                },
                            ) {
                                Text(
                                    lbl,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newSecret,
                        onValueChange = { newSecret = it },
                        label = { Text(if (usePw) "New password" else "New PIN (4–16 digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (usePw) KeyboardType.Password else KeyboardType.NumberPassword,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Next,
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmSecret,
                        onValueChange = { confirmSecret = it },
                        label = { Text(if (usePw) "Confirm password" else "Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (usePw) KeyboardType.Password else KeyboardType.NumberPassword,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Next,
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = accountPhrase,
                        onValueChange = { accountPhrase = it },
                        label = { Text("Your account passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitPinChange() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(enabled = readyToSave, onClick = submitPinChange) { Text("Save", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { pinDialogDevice = null }) { Text("Cancel") }
            },
        )
    }

    // Passphrase Confirmation Dialog for Sensitive Remote Actions
    phraseConfirmAction?.let { (dlgTitle, dlgBody, onConfirmed) ->
        var phrase by remember { mutableStateOf("") }
        val submit = {
            if (!busy && phrase.length >= 8) {
                val p = phrase
                phraseConfirmAction = null
                onConfirmed(p)
            }
        }
        AlertDialog(
            onDismissRequest = { phraseConfirmAction = null },
            title = { Text(dlgTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(dlgBody, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = phrase,
                        onValueChange = { phrase = it },
                        label = { Text("Your account passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(enabled = !busy && phrase.length >= 8, onClick = submit) { Text("Confirm", maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { phraseConfirmAction = null }) { Text("Cancel") }
            },
        )
    }
}
