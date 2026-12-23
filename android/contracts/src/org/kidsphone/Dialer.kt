package org.kidsphone

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.telecom.TelecomManager

// Both the Launcher and the Agent check the same empty dial pad route.
// Never supply a number or request CALL_PHONE.
internal fun Context.defaultDialPad():Intent? {
    val pkg=getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        ?.takeIf { it.isNotBlank() } ?: return null
    for(data in listOf(null,Uri.parse("tel:"))){
        val intent=Intent(Intent.ACTION_DIAL,data).setPackage(pkg)
        val info=intent.resolveActivityInfo(packageManager,PackageManager.MATCH_DEFAULT_ONLY) ?: continue
        if(info.packageName==pkg && info.exported && info.enabled && info.applicationInfo.enabled &&
            info.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED==0 &&
            (info.permission==null || checkSelfPermission(info.permission)==PackageManager.PERMISSION_GRANTED))
            return intent
    }
    return null
}
