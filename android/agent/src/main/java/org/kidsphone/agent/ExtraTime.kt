package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import java.time.LocalDate
import org.json.JSONObject

fun Context.timeRule()=policy().optJSONObject("requests")?.optJSONObject("time")

fun Context.timeRequest():String? {
    val p=prefs()
    val now=SystemClock.elapsedRealtime()
    if (p.getInt("timeBoot",-1)!=boot() || boot()<0 ||
        p.getString("timeDay",null)!=LocalDate.now().toString() || now>=p.getLong("timeDeadline",0)) return null
    return p.getString("timeRequest",null)
}

fun Context.askForTime():String = synchronized(transportLock) {
    val rule=requireNotNull(timeRule())
    check(!active() && rule.getBoolean("enabled") && boot()>=0 && extraMinutes()==0)
    val id=timeRequest() ?: randomHex(16).also {
        val duration=rule.getInt("expires")
        require(duration in 1..1440)
        check(prefs().edit().putString("timeRequest",it).putInt("timeBoot",boot())
            .putString("timeDay",LocalDate.now().toString())
            .putLong("timeDeadline",SystemClock.elapsedRealtime()+duration*60000L).commit())
    }
    sync(timeRequest=id)
}

fun Context.extraMinutes():Int {
    val p=prefs()
    if (timeRule()?.optBoolean("enabled")!=true || boot()<0 || p.getInt("bonusBoot",-1)!=boot() ||
        p.getString("bonusDay",null)!=LocalDate.now().toString() ||
        SystemClock.elapsedRealtime()>=p.getLong("bonusDeadline",0)) return 0
    return p.getInt("bonusMinutes",0)
}

internal fun Context.updateTime(data:JSONObject,started:Long) {
    val pref=prefs()
    val grant=data.optJSONObject("timeGrant")
    val rule=timeRule()
    val edit=pref.edit()
    val cap=rule?.optInt("minutes",0) ?: 0
    val minutes=grant?.optInt("minutes",0) ?: 0
    val id=grant?.optString("id").orEmpty()
    val now=data.optLong("serverTime",0)
    val seconds=(grant?.optLong("until",0) ?: 0)-now
    val day=LocalDate.now().toString()
    val same=id==pref.getString("bonusId",null)
    // A first delivery needs a live local request. Repeated delivery can only
    // shorten an existing grant, including after an interrupted response.
    if((!same && id!=timeRequest()) || grant==null || rule?.optBoolean("enabled")!=true || now<=0 || boot()<0 ||
        !id.matches(Regex("[a-f0-9]{32}")) || cap !in 1..1440 || minutes !in 1..cap ||
        seconds !in 1L..minutes*60L || (same && (pref.getInt("bonusBoot",-1)!=boot() ||
        pref.getString("bonusDay",null)!=day))) {
        check(edit.remove("bonusMinutes").remove("bonusDeadline").commit())
        return
    }
    val deadline=started+seconds*1000L
    // Repeated sync never increases the duration of a grant already seen on this phone.
    check(edit.putString("bonusId",id).putInt("bonusBoot",boot()).putString("bonusDay",day)
        .putLong("bonusDeadline",if(same) minOf(deadline,pref.getLong("bonusDeadline",0)) else deadline)
        .putInt("bonusMinutes",minutes).remove("timeRequest").commit())
}
