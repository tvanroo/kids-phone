package org.kidsphone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Known safety exclusions also apply if a package has no exported handler or is disabled. */
internal fun knownParentOnly(pkg:String):Boolean = when (pkg) {
    "android", "com.android.settings", "com.android.systemui",
    "com.android.permissioncontroller", "com.google.android.permissioncontroller",
    "com.android.packageinstaller", "com.google.android.packageinstaller",
    "com.android.vending", "com.sec.android.app.samsungapps", "com.amazon.venezia",
    "com.huawei.appmarket", "com.xiaomi.mipicks", "org.fdroid.fdroid",
    "com.android.browser", "com.android.chrome", "com.chrome.beta", "com.chrome.dev",
    "com.chrome.canary", "org.mozilla.firefox", "org.mozilla.firefox_beta",
    "com.sec.android.app.sbrowser", "com.microsoft.emmx", "com.brave.browser",
    "com.android.contacts", "com.google.android.contacts", "com.samsung.android.app.contacts",
    "com.android.calendar", "com.google.android.calendar", "com.samsung.android.calendar",
    "com.google.android.gm", "com.google.android.gm.lite", "com.android.email",
    "com.samsung.android.email.provider", "com.microsoft.office.outlook",
    "org.kidsphone.agent", "org.kidsphone.launcher",
    "io.homeassistant.companion.android" -> true
    else -> pkg.startsWith("io.homeassistant.companion.android.")
}

/**
 * Probe generic web handlers only. A verified link to a particular music service or other
 * app-specific website must not classify that app as a browser. No URL is opened.
 */
internal fun parentProbes(): List<Intent> = buildList {
    for(scheme in listOf("https","http")) {
        add(Intent(Intent.ACTION_VIEW,Uri.parse("$scheme://example.invalid/"))
            .addCategory(Intent.CATEGORY_BROWSABLE))
    }
    add(Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id=org.example.reader")))
    add(Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:")))
    for(category in listOf("APP_BROWSER","APP_EMAIL","APP_MARKET")) {
        add(Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.$category"))
    }
    add(Intent(Settings.ACTION_SETTINGS))
}

fun Context.parentOnly(pkg:String):Boolean {
    if(pkg.isBlank() || knownParentOnly(pkg))return true
    return runCatching {
        parentProbes().any { intent ->
            packageManager.queryIntentActivities(intent.setPackage(pkg),0)
                .any { it.activityInfo.packageName==pkg && it.activityInfo.exported }
        }
    }.getOrDefault(true)
}
