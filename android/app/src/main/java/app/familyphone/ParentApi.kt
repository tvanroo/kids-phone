package app.familyphone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

internal data class SchoolZoneConfig(
    val enabled: Boolean,
    val label: String,
    val lat: Double,
    val lon: Double,
    val radiusMeters: Int = 250,
    val graceMinutes: Int = 10,
)

internal data class SchoolAlertItem(
    val id: String,
    val child: String,
    val device: String,
    val state: String,
    val schoolLabel: String,
    val triggeredAt: Long,
    val lat: Double,
    val lon: Double,
    val distanceMeters: Int,
    val dismissedBy: String = "",
)

internal fun diffNewSchoolAlertIds(
    currentActiveIds: Set<String>,
    previouslyNotifiedIds: Set<String>,
): Set<String> = currentActiveIds - previouslyNotifiedIds

internal fun formatSchoolAlertDistance(distanceMeters: Int): String =
    if (distanceMeters < 200) {
        "${distanceMeters.coerceAtLeast(0)} m away"
    } else {
        String.format(Locale.US, "%.1f mi away", distanceMeters / 1609.344)
    }

internal fun formatSchoolAlertTitle(item: SchoolAlertItem): String =
    "${item.child} is away from ${item.schoolLabel.ifBlank { "School" }}"

internal fun formatSchoolAlertSubtitle(item: SchoolAlertItem): String =
    "Outside School Hours zone · ${formatSchoolAlertDistance(item.distanceMeters)} · Tap to view live map"

internal data class PendingRequestItem(
    val id: String,
    val child: String,
    val device: String,
    val kind: String,
    val state: String,
    val until: Long,
    val revision: Long? = null,
    val minutes: Int? = null,
    val pkg: String? = null,
    val label: String? = null,
    val scope: String? = null,
)

internal fun diffNewRequestIds(
    currentPendingIds: Set<String>,
    previouslyNotifiedIds: Set<String>,
): Set<String> = currentPendingIds - previouslyNotifiedIds

internal fun formatRequestTitle(item: PendingRequestItem, catalog: Map<String, String> = emptyMap()): String {
    val label = item.label?.takeIf { it.isNotBlank() } ?: item.pkg?.let { catalog[it] ?: it }
    return when (item.kind) {
        "unlock" -> "${item.child} wants parent mode"
        "time" -> "${item.child} asks for extra time"
        "schedule" -> "${item.child} asks for a schedule exception"
        "app" -> "${item.child} asks to open ${label ?: "an app"}"
        "install" -> "${item.child} asks to install ${label ?: "an app"}"
        "quarantine" -> "${item.child} downloaded ${label ?: "a new app"}"
        else -> "Request from ${item.child}"
    }
}

internal fun formatRequestSubtitle(
    item: PendingRequestItem,
    nowEpochSec: Long,
    deviceNames: Map<String, String> = emptyMap(),
): String {
    val friendlyPhone = deviceNames[item.device]?.takeIf { it.isNotBlank() }
    if (item.kind == "quarantine") {
        val target = friendlyPhone ?: "${item.child}'s phone"
        return "Paused & hidden on $target until you decide."
    }
    val parts = mutableListOf<String>()
    parts += friendlyPhone ?: "Phone ${item.device.takeLast(6)}"
    if (item.minutes != null && item.minutes > 0) parts += "Up to ${item.minutes} min"
    if (!item.scope.isNullOrBlank()) parts += item.scope
    val leftSec = (item.until - nowEpochSec).coerceAtLeast(0)
    parts += if (leftSec >= 60) "${leftSec / 60}m left" else "${leftSec}s left"
    return parts.joinToString(" · ")
}

internal fun formatApiError(op: String, code: Int): String = when {
    code == 429 -> "Too many attempts. Please wait 5 minutes and try again."
    code == 403 -> "Access denied or session expired. Please sign in again."
    code == 400 && op == "login" -> "Incorrect username, email, phone, or passphrase. Try again or tap Forgot passphrase."
    code == 400 && op == "register" -> "That username, email, or phone is already registered or invalid. Tap Sign in if you already have an account."
    code == 400 && op == "requestRecovery" -> "Enter a valid username, email, or phone number to request a reset link."
    else -> "Could not complete request (HTTP $code). Please try again."
}

internal fun formatPlanHeadline(
    kind: String,
    interval: String,
    endEpochSec: Long,
    renew: Boolean,
    available: Boolean,
): String {
    if (!available) return "Plan ended · cloud management paused"
    val endText = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(endEpochSec * 1000L))
    return when {
        kind == "trial" -> "14-day free trial · ends $endText"
        interval == "monthly" && renew -> "Monthly · \$2.99/mo · renews $endText"
        interval == "monthly" -> "Monthly · renewal off · ends $endText"
        renew -> "Annual · \$19.99/yr · renews $endText"
        else -> "Annual · renewal off · ends $endText"
    }
}

internal object ParentPrefs {
    private const val PREF_NAME = "parent_console"
    private const val KEY_ROLE = "device_role"
    private const val KEY_SESSION = "session_token"
    private const val KEY_USER = "username"
    private const val KEY_NOTIFIED = "notified_request_ids"
    private const val KEY_NOTIFIED_ALERTS = "notified_school_alert_ids"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun role(ctx: Context): String? = prefs(ctx).getString(KEY_ROLE, null)
    fun setRole(ctx: Context, role: String) {
        prefs(ctx).edit().putString(KEY_ROLE, role).apply()
    }

    fun session(ctx: Context): String? = prefs(ctx).getString(KEY_SESSION, null)?.takeIf { it.isNotBlank() }
    fun user(ctx: Context): String? = prefs(ctx).getString(KEY_USER, null)
    fun saveSession(ctx: Context, token: String, username: String?) {
        prefs(ctx).edit()
            .putString(KEY_SESSION, token)
            .apply { if (!username.isNullOrBlank()) putString(KEY_USER, username) }
            .apply()
    }

    fun clearSession(ctx: Context) {
        prefs(ctx).edit().remove(KEY_SESSION).remove(KEY_USER).remove(KEY_NOTIFIED).remove(KEY_NOTIFIED_ALERTS).apply()
    }

    fun notifiedIds(ctx: Context): Set<String> = prefs(ctx).getStringSet(KEY_NOTIFIED, emptySet()).orEmpty().toSet()
    fun saveNotifiedIds(ctx: Context, ids: Set<String>) {
        prefs(ctx).edit().putStringSet(KEY_NOTIFIED, ids).apply()
    }

    fun notifiedAlertIds(ctx: Context): Set<String> = prefs(ctx).getStringSet(KEY_NOTIFIED_ALERTS, emptySet()).orEmpty().toSet()
    fun saveNotifiedAlertIds(ctx: Context, ids: Set<String>) {
        prefs(ctx).edit().putStringSet(KEY_NOTIFIED_ALERTS, ids).apply()
    }
}

internal class ParentApi(private val ctx: Context) {
    private val origin = BuildConfig.CONSOLE_ORIGIN.trimEnd('/')

    private fun post(body: JSONObject): JSONObject {
        val con = URL("$origin/api").openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects = false
            con.connectTimeout = 8000
            con.readTimeout = 12000
            con.requestMethod = "POST"
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("X-FamilyPhone-Client", "android")
            ParentPrefs.session(ctx)?.let { con.setRequestProperty("X-Parent-Session", it) }
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            con.doOutput = true
            con.setFixedLengthStreamingMode(bytes.size)
            con.outputStream.use { it.write(bytes) }
            val code = con.responseCode
            val stream = if (code in 200..299) con.inputStream else con.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException(formatApiError(body.optString("op", ""), code))
            }
            val parsed = JSONObject(text)
            if (parsed.optBoolean("signedOut", false)) {
                ParentPrefs.clearSession(ctx)
            } else {
                val tok = parsed.optString("sessionToken", "")
                if (tok.isNotBlank()) {
                    ParentPrefs.saveSession(ctx, tok, parsed.optString("user", ""))
                }
            }
            return parsed
        } finally {
            con.disconnect()
        }
    }

    fun register(name: String, phrase: String, email: String, phone: String = ""): JSONObject {
        val payload = JSONObject()
            .put("op", "register")
            .put("name", name.trim())
            .put("phrase", phrase)
        if (email.isNotBlank()) payload.put("email", email.trim())
        if (phone.isNotBlank()) payload.put("phone", phone.trim())
        return post(payload)
    }

    fun login(identifier: String, phrase: String): JSONObject =
        post(JSONObject().put("op", "login").put("identifier", identifier.trim()).put("phrase", phrase))

    fun join(identifier: String, phrase: String, code: String): JSONObject {
        val cleanId = identifier.trim()
        val payload = JSONObject()
            .put("op", "join")
            .put("name", cleanId)
            .put("phrase", phrase)
            .put("code", code.trim())
        if (cleanId.contains("@")) payload.put("email", cleanId)
        return post(payload)
    }

    fun requestRecovery(identifier: String): JSONObject =
        post(JSONObject().put("op", "requestRecovery").put("identifier", identifier.trim()))

    fun read(): JSONObject = post(JSONObject().put("op", "read"))

    fun logout() {
        runCatching { post(JSONObject().put("op", "logout")) }
        ParentPrefs.clearSession(ctx)
    }

    fun call(op: String, state: JSONObject?, extra: JSONObject = JSONObject()): JSONObject {
        extra.put("op", op)
        state?.optJSONObject("plan")?.optString("id")?.takeIf { it.isNotBlank() }?.let {
            extra.put("period", it)
        }
        state?.optLong("revision", -1L)?.takeIf { it >= 0 }?.let {
            extra.put("revision", it)
        }
        return post(extra)
    }

    fun dismissSchoolAlert(alertId: String, state: JSONObject? = null): JSONObject =
        call("dismissSchoolAlert", state, JSONObject().put("id", alertId))

    companion object {
        private val remoteIconCache = object : LruCache<String, Bitmap>(160) {}

        fun parseIconDigests(state: JSONObject?): Map<String, String> {
            val out = mutableMapOf<String, String>()
            state?.optJSONObject("iconDigests")?.let { obj ->
                for (k in obj.keys()) {
                    if (k.isNotBlank()) out[k] = obj.optString(k, "")
                }
            }
            if (out.isEmpty()) {
                state?.optJSONArray("iconPackages")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { out[it] = "" }
                    }
                }
            }
            return out
        }

        fun cachedRemoteAppIcon(pkg: String, digest: String = ""): Bitmap? =
            remoteIconCache.get("$pkg:$digest")

        fun fetchRemoteAppIcon(ctx: Context, pkg: String, digest: String = ""): Bitmap? {
            val cacheKey = "$pkg:$digest"
            remoteIconCache.get(cacheKey)?.let { return it }
            val tok = ParentPrefs.session(ctx) ?: return null
            val origin = BuildConfig.CONSOLE_ORIGIN.trimEnd('/')
            val encodedPkg = URLEncoder.encode(pkg, "UTF-8")
            val verParam = if (digest.isNotBlank()) "&v=${URLEncoder.encode(digest, "UTF-8")}" else ""
            val con = (URL("$origin/api/app-icon?pkg=$encodedPkg$verParam").openConnection() as HttpsURLConnection)
            return try {
                con.instanceFollowRedirects = false
                con.connectTimeout = 5000
                con.readTimeout = 7000
                con.requestMethod = "GET"
                con.setRequestProperty("X-FamilyPhone-Client", "android")
                con.setRequestProperty("X-Parent-Session", tok)
                if (con.responseCode !in 200..299) return null
                val bmp = con.inputStream.use { BitmapFactory.decodeStream(it) }
                if (bmp != null) remoteIconCache.put(cacheKey, bmp)
                bmp
            } catch (_: Exception) {
                null
            } finally {
                con.disconnect()
            }
        }

        fun parseCatalog(state: JSONObject): Map<String, String> {
            val out = mutableMapOf<String, String>()
            state.optJSONObject("catalog")?.let { cat ->
                for (k in cat.keys()) out[k] = cat.optString(k, k)
            }
            state.optJSONObject("installedApps")?.let { byChild ->
                for (child in byChild.keys()) {
                    val apps = byChild.optJSONObject(child) ?: continue
                    for (pkg in apps.keys()) out[pkg] = apps.optString(pkg, pkg)
                }
            }
            return out
        }

        fun parseDeviceLabels(state: JSONObject): Map<String, String> {
            val phones = state.optJSONObject("phones") ?: return emptyMap()
            val out = mutableMapOf<String, String>()
            val unnamedCounts = mutableMapOf<String, Int>()
            for (id in phones.keys().asSequence().toList().sorted()) {
                val row = phones.optJSONObject(id) ?: continue
                val child = row.optString("child").ifBlank { "Child" }
                val model = row.optString("model").trim()
                if (model.isNotBlank()) {
                    out[id] = if (model.startsWith(child, ignoreCase = true)) model else "$child's $model"
                } else {
                    val idx = (unnamedCounts[child] ?: 0) + 1
                    unnamedCounts[child] = idx
                    out[id] = if (idx == 1) "$child's Android Phone" else "$child's Android Phone #$idx"
                }
            }
            return out
        }

        fun parsePendingRequests(state: JSONObject): List<PendingRequestItem> {
            val items = mutableListOf<PendingRequestItem>()
            state.optJSONObject("unlocks")?.let { map ->
                for (id in map.keys()) {
                    val row = map.optJSONObject(id) ?: continue
                    items += PendingRequestItem(
                        id = id,
                        child = row.optString("child"),
                        device = row.optString("device"),
                        kind = "unlock",
                        state = "pending",
                        until = row.optLong("until"),
                        minutes = row.optInt("minutes").takeIf { it > 0 },
                    )
                }
            }
            state.optJSONObject("pendingRequests")?.let { map ->
                for (id in map.keys()) {
                    val row = map.optJSONObject(id) ?: continue
                    if (row.optString("state") != "pending") continue
                    items += PendingRequestItem(
                        id = id,
                        child = row.optString("child"),
                        device = row.optString("device"),
                        kind = row.optString("kind"),
                        state = "pending",
                        until = row.optLong("until"),
                        revision = if (row.has("revision")) row.optLong("revision") else null,
                        minutes = row.optInt("minutes").takeIf { it > 0 },
                        pkg = row.optString("package").takeIf { it.isNotBlank() },
                        label = row.optString("label").takeIf { it.isNotBlank() },
                        scope = row.optString("scope").takeIf { it.isNotBlank() },
                    )
                }
            }
            return items.sortedBy { it.until }
        }

        fun parseSchoolAlerts(state: JSONObject, activeOnly: Boolean = true): List<SchoolAlertItem> {
            val arr = state.optJSONArray("schoolAlerts") ?: return emptyList()
            val out = mutableListOf<SchoolAlertItem>()
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                val id = row.optString("id", "").trim()
                val child = row.optString("child", "").trim()
                val st = row.optString("state", "").trim()
                if (id.isEmpty() || child.isEmpty()) continue
                if (activeOnly && st != "active") continue
                out += SchoolAlertItem(
                    id = id,
                    child = child,
                    device = row.optString("device", ""),
                    state = st,
                    schoolLabel = row.optString("schoolLabel", "School").ifBlank { "School" },
                    triggeredAt = row.optLong("triggeredAt", 0L),
                    lat = row.optDouble("lat", 0.0),
                    lon = row.optDouble("lon", 0.0),
                    distanceMeters = row.optInt("distanceMeters", 0),
                    dismissedBy = row.optString("dismissedBy", ""),
                )
            }
            return out.sortedByDescending { it.triggeredAt }
        }

        fun parseSchoolZone(state: JSONObject?, child: String): SchoolZoneConfig? {
            val obj = state?.optJSONObject("schoolZones")?.optJSONObject(child) ?: return null
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            return SchoolZoneConfig(
                enabled = obj.optBoolean("enabled", false),
                label = obj.optString("label", "School").ifBlank { "School" },
                lat = if (lat.isFinite()) lat else 0.0,
                lon = if (lon.isFinite()) lon else 0.0,
                radiusMeters = obj.optInt("radiusMeters", 250).coerceIn(100, 2000),
                graceMinutes = obj.optInt("graceMinutes", 10).coerceIn(0, 60),
            )
        }

        fun parseAllSchoolZones(state: JSONObject?): Map<String, SchoolZoneConfig> {
            val obj = state?.optJSONObject("schoolZones") ?: return emptyMap()
            val out = linkedMapOf<String, SchoolZoneConfig>()
            for (child in obj.keys()) {
                parseSchoolZone(state, child)?.let { out[child] = it }
            }
            return out
        }
    }
}
