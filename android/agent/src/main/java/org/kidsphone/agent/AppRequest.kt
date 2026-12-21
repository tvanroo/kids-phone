package org.kidsphone.agent

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import java.time.Duration
import java.time.ZonedDateTime
import org.json.JSONObject

internal fun Context.supportsAppRequests()=runCatching {
    packageManager.getApplicationInfo("org.kidsphone.launcher",PackageManager.GET_META_DATA)
        .metaData?.getBoolean("org.kidsphone.appRequests")==true
}.getOrDefault(false)

internal fun JSONObject.appRule()=optJSONObject("requests")?.optJSONObject("app")
    ?.takeIf { it.opt("enabled")==true }

internal data class AppState(val id:String,val pkg:String,val deadline:Long,val granted:Boolean)

internal fun Context.appState(p:JSONObject=policy()):AppState? {
    val raw=prefs().getString("appState",null) ?: return null
    val saved=JSONObject(raw)
    val pkg=saved.getString("package")
    val now=ZonedDateTime.now()
    val deadline=saved.getLong("deadline")
    if(p.appRule()==null || p.optJSONObject("apps")?.opt(pkg)!="ask" ||
        saved.getLong("revision")!=p.optLong("revision") || !supportsAppRequests() ||
        boot()<0 || saved.getInt("boot")!=boot() || saved.getString("day")!=now.toLocalDate().toString() ||
        saved.getString("zone")!=now.zone.id || SystemClock.elapsedRealtime()>=deadline) return null
    return AppState(saved.getString("id"),pkg,deadline,saved.getBoolean("granted"))
}

// Only the current snapshot gets a local exception. Keep the durable rule at "ask".
internal fun Context.attachApp(p:JSONObject):Long {
    p.remove("localApp")
    p.remove("localAppDeadline")
    val state=appState(p)?.takeIf { it.granted } ?: return Long.MAX_VALUE
    val left=state.deadline-SystemClock.elapsedRealtime()
    if(left<=0) return Long.MAX_VALUE
    p.put("localApp",state.pkg).put("localAppDeadline",state.deadline)
    return left
}

internal fun Context.askForApp(pkg:String):String = synchronized(transportLock) {
    check(!active())
    require(supportsAppRequests() && pkg in requestableApps())
    val state=appState()
    if(state!=null) {
        require(state.pkg==pkg)
        if(state.granted) return "App approved"
        return sync(app=state.id)
    }
    val p=policy()
    require(p.optJSONObject("apps")?.opt(pkg)=="ask")
    val expires=requireNotNull(p.appRule()).getInt("expires")
    require(expires in 1..1440 && boot()>=0)
    val start=SystemClock.elapsedRealtime()
    val now=ZonedDateTime.now()
    val end=start+Duration.between(now,now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis()
    val id=randomHex(16)
    val saved=JSONObject().put("id",id).put("package",pkg).put("revision",p.getLong("revision"))
        .put("boot",boot()).put("day",now.toLocalDate().toString()).put("zone",now.zone.id)
        .put("end",end).put("granted",false).put("deadline",minOf(end,start+expires*60000L))
    check(prefs().edit().putString("appState",saved.toString()).commit())
    sync(app=id)
}

private fun JSONObject.integer(key:String):Long = when(val value=opt(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> 0L
}

internal fun Context.updateApp(data:JSONObject,started:Long) {
    val raw=prefs().getString("appState",null) ?: return
    val state=appState()
    val grant=data.optJSONObject("appGrant")
    if(grant==null && state?.granted==false) return
    val p=policy()
    val now=data.integer("serverTime")
    val minutes=grant?.integer("minutes") ?: 0L
    val seconds=(grant?.integer("until") ?: 0)-now
    val cap=p.appRule()?.optInt("minutes") ?: 0
    val edit=prefs().edit()
    if(state==null || grant==null || grant.opt("id")!=state.id || grant.opt("package")!=state.pkg ||
        grant.integer("revision")!=p.optLong("revision") || now<=0 || minutes !in 1L..minOf(cap,60).toLong() ||
        seconds !in 1..minutes*60L) {
        check(edit.remove("appState").commit())
        return
    }
    val saved=JSONObject(raw)
    val limit=if(state.granted) state.deadline else saved.getLong("end")
    saved.put("granted",true).put("deadline",minOf(limit,started+seconds*1000L))
    check(edit.putString("appState",saved.toString()).commit())
}
