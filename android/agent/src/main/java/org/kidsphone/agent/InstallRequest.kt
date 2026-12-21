package org.kidsphone.agent

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import java.time.Duration
import java.time.ZonedDateTime
import org.json.JSONObject
import org.kidsphone.parentOnly

private val installId=Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")

/** Offer only explicitly listed, missing packages within the reported part of the policy. */
internal fun Context.installChoices():Set<String> {
    val p=policy()
    val apps=p.optJSONObject("apps") ?: return emptySet()
    if(p.installRule()==null || boot()<0)return emptySet()
    return apps.keys().asSequence().sorted().take(40).filter { pkg ->
        apps.opt(pkg)=="install" && pkg.length<=255 && installId.matches(pkg) &&
            !pkg.startsWith("org.kidsphone.") && !pkg.startsWith("io.homeassistant.companion.android") &&
            !parentOnly(pkg) && !protectedRole(pkg) && try {
                packageManager.getApplicationInfo(pkg,0)
                false
            } catch (_:PackageManager.NameNotFoundException) { true }
              catch (_:SecurityException) { false }
    }.toSet()
}

internal fun JSONObject.installRule()=optJSONObject("requests")?.optJSONObject("install")
    ?.takeIf { it.opt("enabled")==true }

internal data class InstallState(val id:String,val pkg:String,val deadline:Long,val granted:Boolean)

internal fun Context.installState(p:JSONObject=policy()):InstallState? {
    val raw=prefs().getString("installRequestState",null) ?: return null
    val saved=JSONObject(raw)
    val pkg=saved.getString("package")
    val now=ZonedDateTime.now()
    val deadline=saved.getLong("deadline")
    if(p.installRule()==null || p.optJSONObject("apps")?.opt(pkg)!="install" ||
        saved.getLong("revision")!=p.optLong("revision") ||
        boot()<0 || saved.getInt("boot")!=boot() || saved.getString("day")!=now.toLocalDate().toString() ||
        saved.getString("zone")!=now.zone.id || SystemClock.elapsedRealtime()>=deadline) return null
    return InstallState(saved.getString("id"),pkg,deadline,saved.getBoolean("granted"))
}

internal fun Context.askForInstall(pkg:String):String = synchronized(transportLock) {
    check(!active())
    val state=installState()
    if(state!=null) {
        require(state.pkg==pkg)
        if(state.granted) return "Installation request approved"
        return sync(install=state.id)
    }
    require(pkg in installChoices())
    val p=policy()
    require(p.optJSONObject("apps")?.opt(pkg)=="install")
    val expires=requireNotNull(p.installRule()).getInt("expires")
    require(expires in 1..1440 && boot()>=0)
    val start=SystemClock.elapsedRealtime()
    val now=ZonedDateTime.now()
    val end=start+Duration.between(now,now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis()
    val id=randomHex(16)
    val saved=JSONObject().put("id",id).put("package",pkg).put("revision",p.getLong("revision"))
        .put("boot",boot()).put("day",now.toLocalDate().toString()).put("zone",now.zone.id)
        .put("end",end).put("granted",false).put("deadline",minOf(end,start+expires*60000L))
    check(prefs().edit().putString("installRequestState",saved.toString()).commit())
    sync(install=id)
}

private fun JSONObject.integer(key:String):Long = when(val value=opt(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> 0L
}

// A handoff is only a parent reminder. It never populates the APK or launcher approvals.
internal fun Context.updateInstall(data:JSONObject,started:Long) {
    val raw=prefs().getString("installRequestState",null) ?: return
    val state=installState()
    val grant=data.optJSONObject("installGrant")
    if(grant==null && state?.granted==false) return
    val p=policy()
    val now=data.integer("serverTime")
    val minutes=grant?.integer("minutes") ?: 0L
    val seconds=(grant?.integer("until") ?: 0)-now
    val cap=p.installRule()?.optInt("minutes") ?: 0
    val edit=prefs().edit()
    if(state==null || grant==null || grant.opt("id")!=state.id || grant.opt("package")!=state.pkg ||
        grant.integer("revision")!=p.optLong("revision") || now<=0 || minutes !in 1L..minOf(cap,60).toLong() ||
        seconds !in 1..minutes*60L) {
        check(edit.remove("installRequestState").commit())
        return
    }
    val saved=JSONObject(raw)
    val limit=if(state.granted) state.deadline else saved.getLong("end")
    saved.put("granted",true).put("deadline",minOf(limit,started+seconds*1000L))
    check(edit.putString("installRequestState",saved.toString()).commit())
}
