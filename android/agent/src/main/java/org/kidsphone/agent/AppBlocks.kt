package org.kidsphone.agent

import org.kidsphone.isUnifiedApp
import org.kidsphone.launcherPackage

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import org.json.JSONObject
import org.kidsphone.parentOnly

/** Also applies to role holders Android may hide from package queries. */
internal fun Context.protectedRole(pkg:String):Boolean = runCatching {
    val admin=ComponentName(this,Admin::class.java)
    val dpm=getSystemService(DevicePolicyManager::class.java)
    val keyboard=Settings.Secure.getString(contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
        ?.substringBefore('/')
    pkg in setOf(packageName,launcherPackage(),"io.homeassistant.companion.android",
        "io.homeassistant.companion.android.minimal",policy().optString("vpn"),keyboard,
        getSystemService(TelecomManager::class.java).defaultDialerPackage,
        Telephony.Sms.getDefaultSmsPackage(this)) ||
        (owner() && dpm.getAlwaysOnVpnPackage(admin)==pkg) ||
        dpm.activeAdmins.orEmpty().any { it.packageName==pkg }
}.getOrDefault(true)

/** Shared guard for suspension and the parent removal shortcut. Unknown roles fail closed. */
fun Context.protectedPackage(pkg:String):Boolean = runCatching {
    val info=packageManager.getApplicationInfo(pkg,0)
    protectedRole(pkg) ||
        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0 ||
        packageManager.getLaunchIntentForPackage(pkg)==null
}.getOrDefault(true)

/** Only called under the supervisor lock. Record ownership before Android changes any package. */
internal class AppBlocks(private val c:Context) {
    private val dpm=c.getSystemService(DevicePolicyManager::class.java)
    private val admin=ComponentName(c,Admin::class.java)
    private val prefs=c.prefs()
    private val key="suspendedByAgent"
    private fun owned()=prefs.getStringSet(key,emptySet()).orEmpty().toSet()
    private fun save(names:Set<String>)=check(prefs.edit().putStringSet(key,names).commit())
    private fun suspended(pkg:String)=c.packageManager.isPackageSuspended(pkg)
    private fun installed(pkg:String)=try {
        c.packageManager.getApplicationInfo(pkg,0)
        true
    } catch (_:PackageManager.NameNotFoundException) { false }

    fun apply(blocked:Set<String>, unblocked:Set<String> = emptySet()):Boolean {
        val eligible=blocked.filterNot(c::protectedPackage).toSet()
        val before=owned()
        // In the unified app, lift any lingering Family Phone suspension on currently allowed apps
        // (e.g. apps previously suspended by Play Store quarantine before joining an active schedule).
        // Android scopes setPackagesSuspended per Device Owner admin, so external suspensions are untouched.
        val extraRelease=if(c.isUnifiedApp()) {
            unblocked.filter { it !in eligible && installed(it) && suspended(it) }.toSet()
        } else emptySet()
        val release=(before-eligible)+extraRelease
        val retained=before.intersect(eligible)
        val acquire=eligible.filter {
            !suspended(it) || (c.isUnifiedApp() && it !in before && installed(it))
        }.toSet()
        if(acquire.isNotEmpty())save(before+acquire)
        val stillBlocked=if(release.isEmpty())emptySet() else {
            val rejected=dpm.setPackagesSuspended(admin,release.toTypedArray(),false).toSet()
            rejected.filter { installed(it) }.toSet()
        }
        val refused=if(acquire.isEmpty())emptySet() else
            dpm.setPackagesSuspended(admin,acquire.toTypedArray(),true).toSet()
        val updated=(stillBlocked.intersect(before))+retained+(acquire-refused)
        if(updated!=before+acquire)save(updated)
        return stillBlocked.isEmpty() && refused.isEmpty() &&
            eligible.all { it in updated && suspended(it) } && eligible==blocked
    }

    fun report(status:JSONObject,managed:Boolean,prepared:Set<String>) {
        val rules=c.policy().optJSONObject("apps") ?: return
        val result=JSONObject()
        val mine=owned()
        val allowed=if(managed)dpm.getLockTaskPackages(admin).toSet() else emptySet()
        val parent=c.active()
        for(pkg in rules.keys().asSequence().sorted().take(40)){
            val action=rules.optString(pkg)
            result.put(pkg,runCatching {
                when {
                    action in setOf("allow","ask") && c.parentOnly(pkg) -> "reserved"
                    action=="install" && (c.parentOnly(pkg) || c.protectedRole(pkg)) -> "reserved"
                    !installed(pkg) -> "missing"
                    suspended(pkg) -> if(pkg in mine)"suspended" else "external"
                    parent -> "parent"
                    !managed -> "limited"
                    action=="block" -> if(c.protectedPackage(pkg))"protected" else "failed"
                    action in setOf("hide","install") -> if(pkg in allowed)"failed" else "hidden"
                    pkg !in prepared -> "unprepared"
                    pkg !in allowed -> "paused"
                    else -> "allowed"
                }
            }.getOrDefault("failed"))
        }
        status.put("apps",result)
    }
}
