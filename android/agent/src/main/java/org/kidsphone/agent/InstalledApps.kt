package org.kidsphone.agent

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import org.json.JSONObject
import org.kidsphone.parentOnly

private val installedAppIdRegex = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")
private val whitespaceRegex = Regex("""\s+""")

internal data class InstalledApp(val pkg: String, val label: String, val userInstalled: Boolean)

internal fun Context.installedLaunchableApps(): List<InstalledApp> {
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val byPkg = linkedMapOf<String, InstalledApp>()
    val entries = runCatching { packageManager.queryIntentActivities(query, 0) }.getOrDefault(emptyList())
    for (info in entries) {
        val ai = info.activityInfo ?: continue
        val pkg = ai.packageName ?: continue
        if (pkg.isBlank() || pkg.length > 255 || !installedAppIdRegex.matches(pkg)) continue
        if (pkg in byPkg || parentOnly(pkg)) continue
        val rawLabel = runCatching { info.loadLabel(packageManager).toString() }.getOrDefault(pkg)
        val label = rawLabel.trim().replace(whitespaceRegex, " ").take(64).ifEmpty { pkg }
        val flags = ai.applicationInfo?.flags ?: 0
        val userInstalled = (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0
        byPkg[pkg] = InstalledApp(pkg = pkg, label = label, userInstalled = userInstalled)
    }
    return byPkg.values.sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
}

private fun jsonStringBytes(value: String): Int {
    var bytes = 2 // surrounding quotes
    for (ch in value) {
        bytes += when (ch) {
            '"', '\\', '\b', '\u000C', '\n', '\r', '\t' -> 2
            else -> when {
                ch.code < 0x20 -> 6
                ch.code <= 0x7F -> 1
                ch.code <= 0x7FF -> 2
                ch in '\uD800'..'\uDBFF' -> 2 // surrogate pair sums to 4 UTF-8 bytes
                ch in '\uDC00'..'\uDFFF' -> 2
                else -> 3
            }
        }
    }
    return bytes
}

internal fun buildInstalledAppsMap(
    apps: List<InstalledApp>,
    maxBytes: Int,
    maxCount: Int = 200,
): Map<String, String> {
    val result = linkedMapOf<String, String>()
    if (maxBytes <= 2 || maxCount <= 0) return result
    val ordered = apps.sortedWith(
        compareByDescending<InstalledApp> { it.userInstalled }
            .thenBy { it.label.lowercase() }
            .thenBy { it.pkg }
    )
    var usedBytes = 2 // {}
    for (app in ordered) {
        if (result.size >= maxCount) break
        if (app.pkg.isBlank() || app.label.isBlank() || app.pkg in result) continue
        val comma = if (result.isEmpty()) 0 else 1
        val entryBytes = comma + jsonStringBytes(app.pkg) + 1 + jsonStringBytes(app.label)
        if (usedBytes + entryBytes > maxBytes) {
            if (result.isEmpty()) continue
            break
        }
        result[app.pkg] = app.label
        usedBytes += entryBytes
    }
    return result
}

internal fun buildInstalledAppsPayload(
    apps: List<InstalledApp>,
    maxBytes: Int,
    maxCount: Int = 200,
): JSONObject {
    val result = JSONObject()
    for ((pkg, label) in buildInstalledAppsMap(apps, maxBytes, maxCount)) {
        result.put(pkg, label)
    }
    return result
}
