package org.kidsphone.agent

import org.kidsphone.isUnifiedApp
import org.kidsphone.launcherPackage

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import java.time.ZonedDateTime
import org.json.JSONObject
import org.kidsphone.Pause
import org.kidsphone.nextLocalCheckMillis
import org.kidsphone.pauses

internal fun Context.supportsExceptions()=runCatching {
    packageManager.getApplicationInfo(launcherPackage(),PackageManager.GET_META_DATA)
        .metaData?.getBoolean("org.kidsphone.scheduleExceptions")==true
}.getOrDefault(false)

private fun JSONObject.rule()=optJSONObject("requests")?.optJSONObject("schedule")
internal fun ZonedDateTime.dayKey()="${toLocalDate()}|${zone.id}|$offset"

internal fun Context.scheduleTarget(p:JSONObject=policy(),now:ZonedDateTime=ZonedDateTime.now()):Pause? =
    if(p.rule()?.optBoolean("enabled")==true && boot()>=0 && supportsExceptions())
        p.pauses(now).singleOrNull() else null

internal data class ExceptionState(val id:String,val scope:String,val deadline:Long,val granted:Boolean)

// One atomic record binds a pending request to this occurrence, even during a repeated hour.
internal fun Context.scheduleState(p:JSONObject=policy()):ExceptionState? {
    val now=ZonedDateTime.now()
    val saved=currentRequest("scheduleState",now,p) ?: return null
    val deadline=saved.getLong("deadline")
    if(saved.getLong("revision")!=p.optLong("revision") ||
        saved.getString("scope")!=scheduleTarget(p,now)?.scope) return null
    return ExceptionState(saved.getString("id"),saved.getString("scope"),deadline,saved.getBoolean("granted"))
}

internal fun Context.askForSchedule():String = synchronized(transportLock) {
    check(!active())
    if(!canTimeGrants()) {
        val appTitle = if (isUnifiedApp()) "Family Phone" else "Family Phone Agent"
        return "Ask a parent to enable Alarms & reminders for $appTitle."
    }
    val state=scheduleState()
    check(state?.granted!=true)
    val id=state?.id ?: randomHex(16).also {
        val p=policy()
        val start=SystemClock.elapsedRealtime()
        val now=ZonedDateTime.now()
        val target=requireNotNull(scheduleTarget(p,now))
        val duration=requireNotNull(p.rule()).getInt("expires")
        require(duration in 1..1440)
        val end=start+nextLocalCheckMillis(now,listOfNotNull(target.end))
        val saved=JSONObject().put("id",it).put("scope",target.scope).put("revision",p.getLong("revision"))
            .put("day",now.dayKey()).put("boot",boot()).put("end",end).put("granted",false)
            .put("deadline",minOf(end,start+duration*60000L))
        writeRequest("scheduleState",saved)
    }
    sync(schedule=id)
}

internal fun Context.updateSchedule(data:JSONObject,started:Long) {
    val raw=prefs().getString("scheduleState",null) ?: return
    val p=policy()
    val state=scheduleState(p)
    val grant=data.optJSONObject("scheduleGrant")
    if(grant==null && state?.granted==false) return
    val now=data.optLong("serverTime")
    val minutes=grant?.optInt("minutes") ?: 0
    val seconds=(grant?.optLong("until") ?: 0)-now
    val cap=p.rule()?.optInt("minutes") ?: 0
    if(state==null || grant==null || grant.optString("id")!=state.id || grant.optString("scope")!=state.scope ||
        grant.optLong("revision")!=p.optLong("revision") || now<=0 || minutes !in 1..minOf(cap,60) ||
        seconds !in 1..minutes*60L) {
        writeRequest("scheduleState",null,raw)
        return
    }
    val saved=JSONObject(raw)
    val limit=if(state.granted) state.deadline else saved.getLong("end")
    saved.put("granted",true).put("deadline",minOf(limit,started+seconds*1000L))
    writeRequest("scheduleState",saved,raw)
}

// Only the local scope goes into the transient launcher / supervisor snapshot.
internal fun Context.attachSchedule(p:JSONObject):Long {
    p.remove("localException")
    val state=scheduleState(p)?.takeIf { it.granted } ?: return Long.MAX_VALUE
    val left=state.deadline-SystemClock.elapsedRealtime()
    if(left>0) p.put("localException",state.scope)
    return left
}
