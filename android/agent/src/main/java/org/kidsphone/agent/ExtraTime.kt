package org.kidsphone.agent

import android.content.Context
import android.content.SharedPreferences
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
    if (p.getBoolean("bonusReward",false) && p.getLong("rewardRevision",-1)!=policy().optLong("revision")) return 0
    return p.getInt("bonusMinutes",0)
}

internal fun Context.activeReward():String? =
    if(prefs().getBoolean("bonusReward",false) && extraMinutes()>0) prefs().getString("rewardId",null) else null

internal fun Context.updateTime(data:JSONObject,started:Long) {
    check(stageTime(prefs().edit(),policy(),data,started).commit())
}

private fun JSONObject.integer(key:String):Long {
    val n=opt(key)
    return when(n) {
        is Int -> n.toLong()
        is Long -> n
        else -> 0L
    }
}

// Commit the shared bonus with the policy before kiosk reconciliation. A manual
// grant still requires a matching local request. A reward is a separate,
// revision-bound server decision and can never be added to another grant.
internal fun Context.stageTime(edit:SharedPreferences.Editor,policy:JSONObject,data:JSONObject,
                               started:Long):SharedPreferences.Editor {
    val pref=prefs()
    val reward=data.has("timeReward")
    val grant=data.optJSONObject(if(reward) "timeReward" else "timeGrant") ?: return edit.clearBonus()
    val rule=policy.optJSONObject("requests")?.optJSONObject("time")
    val cap=rule?.integer("minutes") ?: 0L
    val minutes=grant.integer("minutes")
    val id=grant.opt("id") as? String ?: return edit.clearBonus()
    val now=data.integer("serverTime")
    val until=grant.integer("until")
    val day=LocalDate.now().toString()
    val boot=boot()
    val same=id==pref.getString("bonusId",null)
    if(rule?.opt("enabled")!=true || now<=0 || boot<0 || started !in 0..SystemClock.elapsedRealtime() ||
        !id.matches(Regex("[a-f0-9]{32}")) || cap !in 1..1440 || minutes !in 1..cap ||
        until<=now || until-now>minutes*60) return edit.clearBonus()

    if(same && (pref.getBoolean("bonusReward",false)!=reward || pref.getInt("bonusBoot",-1)!=boot ||
        pref.getString("bonusDay",null)!=day || pref.getInt("bonusMinutes",0)!=minutes.toInt()))
        return edit.clearBonus()

    if(reward) {
        val revision=grant.integer("revision")
        val previousEnd=pref.getLong("rewardUntil",0)
        if(data.has("timeGrant") || minutes>60 || revision<=0 || revision!=policy.integer("revision") ||
            timeRequest()!=null) return edit.clearBonus()
        if(same) {
            if(until!=previousEnd || revision!=pref.getLong("rewardRevision",-1)) return edit.clearBonus()
        } else {
            // Keep the watermark even after revocation, expiry or a manual grant.
            if(id==pref.getString("rewardId",null) || until-minutes*60<previousEnd || extraMinutes()>0)
                return edit.clearBonus()
            edit.putString("rewardId",id).putLong("rewardUntil",until).putLong("rewardRevision",revision)
        }
    } else if(!same && (id!=timeRequest() || activeReward()!=null)) return edit.clearBonus()

    val deadline=started+(until-now)*1000L
    return edit.putString("bonusId",id).putBoolean("bonusReward",reward)
        .putInt("bonusBoot",boot).putString("bonusDay",day)
        .putLong("bonusDeadline",if(same) minOf(deadline,pref.getLong("bonusDeadline",0)) else deadline)
        .putInt("bonusMinutes",minutes.toInt()).remove("timeRequest")
}

private fun SharedPreferences.Editor.clearBonus()=remove("bonusMinutes").remove("bonusDeadline")
