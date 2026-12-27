package org.kidsphone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Known app stores remain blocked as a second layer alongside kiosk and system protections. */
internal fun isAppStore(pkg: String): Boolean = pkg in setOf(
    "com.android.vending", "com.sec.android.app.samsungapps", "com.amazon.venezia",
    "com.huawei.appmarket", "com.xiaomi.mipicks", "org.fdroid.fdroid"
)

/** Known safety exclusions also apply if a package has no exported handler or is disabled. */
internal fun knownParentOnly(pkg:String):Boolean = isAppStore(pkg) || when (pkg) {
    "android", "com.android.settings", "com.android.systemui",
    "com.android.permissioncontroller", "com.google.android.permissioncontroller",
    "com.android.packageinstaller", "com.google.android.packageinstaller",
    "org.kidsphone.agent", "org.kidsphone.launcher", "app.familyphone",
    "io.homeassistant.companion.android" -> true
    else -> pkg.startsWith("io.homeassistant.companion.android.")
}

/**
 * Probe app stores and system settings only so parents can allow, ask, or block user apps
 * (including Messages, Contacts, Calendar, browsers, and email) while preserving kiosk integrity.
 */
internal fun parentProbes(): List<Intent> = listOf(
    Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id=org.example.reader")),
    Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_MARKET"),
    Intent(Settings.ACTION_SETTINGS)
)

fun Context.parentOnly(pkg:String):Boolean {
    if(pkg.isBlank() || knownParentOnly(pkg))return true
    return runCatching {
        parentProbes().any { intent ->
            packageManager.queryIntentActivities(intent.setPackage(pkg),0)
                .any { it.activityInfo.packageName==pkg && it.activityInfo.exported }
        }
    }.getOrDefault(true)
}
