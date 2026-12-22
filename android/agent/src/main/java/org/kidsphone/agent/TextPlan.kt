package org.kidsphone.agent

import android.content.Context
import java.time.LocalTime
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.kidsphone.zoneMatches

internal fun matchesDay(now:ZonedDateTime, days:String, start:String, end:String):Boolean {
    var day=now.dayOfWeek
    if(start.isNotEmpty()){
        val from=LocalTime.parse(start)
        val until=LocalTime.parse(end)
        val t=now.toLocalTime()
        if(from<until){
            if(t<from || t>=until)return false
        }else if(t<until)day=day.minus(1)
        else if(t<from)return false
    }
    return when(days){
        "daily" -> true
        "weekdays" -> day.value<=5
        "weekends" -> day.value>5
        else -> days==day.value.toString()
    }
}

private fun JSONArray.strings()=(0 until length()).map { getString(it) }.toSet()

private const val TIMER="textOverrideTimer"
internal enum class OverrideState { MANUAL, SCHEDULED, UNCERTAIN }

// Keep the timing record in the same preferences transaction as the policy.
// Server time is in whole seconds. The server sampled it somewhere between
// request start and response receipt, so expiry has two conservative bounds.
internal fun Context.stageTextTimer(edit:android.content.SharedPreferences.Editor,policy:JSONObject,
                                    response:JSONObject?,started:Long){
    val manual=policy.optJSONObject("textPlan")?.optJSONObject("override")
    if(manual==null){
        edit.remove(TIMER)
        return
    }
    val until=manual.getLong("until")
    val index=manual.getInt("index")
    val now=response?.optLong("serverTime") ?: 0L
    val elapsed=android.os.SystemClock.elapsedRealtime()
    val boot=boot()
    if(boot<0 || now<=0 || started !in 0..elapsed || until<=0 || until-now>86400L)return
    val remaining=(until-now).coerceAtLeast(0L)
    var early=if(remaining==0L)0L else started+(remaining-1)*1000
    var late=if(remaining==0L)0L else elapsed+remaining*1000
    val old=prefs().getString(TIMER,null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    if(old!=null && old.optLong("until")==until && old.optInt("index")==index &&
        (old.optInt("boot")==boot || old.optLong("late",-1)==0L)){
        early=minOf(early,old.getLong("early"))
        late=minOf(late,old.getLong("late"))
    }
    val timer=JSONObject().put("until",until).put("index",index).put("boot",boot)
        .put("early",early).put("late",late)
    edit.putString(TIMER,timer.toString())
}

internal fun Context.overrideState(plan:JSONObject):OverrideState {
    val manual=plan.optJSONObject("override") ?: return OverrideState.SCHEDULED
    return runCatching {
        val timer=JSONObject(requireNotNull(prefs().getString(TIMER,null)))
        check(timer.getLong("until")==manual.getLong("until") && timer.getInt("index")==manual.getInt("index"))
        val elapsed=android.os.SystemClock.elapsedRealtime()
        val end=timer.getLong("late")
        val start=timer.getLong("early")
        check(start in 0..end)
        when {
            end==0L -> OverrideState.SCHEDULED
            timer.getInt("boot")!=boot() -> OverrideState.UNCERTAIN
            elapsed<start -> OverrideState.MANUAL
            elapsed>=end -> OverrideState.SCHEDULED
            else -> OverrideState.UNCERTAIN
        }
    }.getOrDefault(OverrideState.UNCERTAIN)
}

internal fun resolveText(plan:JSONObject, now:ZonedDateTime, contacts:JSONObject?=null,
                         state:OverrideState=OverrideState.UNCERTAIN, inside:(String)->Boolean):JSONObject {
    val rules=plan.getJSONArray("rules")
    val manual=plan.optJSONObject("override")
    if(manual!=null && state==OverrideState.UNCERTAIN){
        // After an offline reboot or during the expiry window, allow only
        // directions and contacts permitted by both possible rules.
        val scheduled=resolveText(plan,now,contacts,OverrideState.SCHEDULED,inside)
        val temporary=resolveText(plan,now,contacts,OverrideState.MANUAL,inside)
        for(key in listOf("send","receive")){
            val numbers=scheduled.getJSONObject(key)
            val other=temporary.getJSONObject(key)
            for(n in numbers.keys().asSequence().toList())if(!other.has(n))numbers.remove(n)
        }
        return scheduled.put("name","Shared permissions only")
    }
    val active=if(manual!=null && state==OverrideState.MANUAL)
        rules.getJSONObject(manual.getInt("index"))
    else (0 until rules.length()).map { rules.getJSONObject(it) }.first {
        val zone=it.getString("zone")
        matchesDay(now,it.getString("days"),it.getString("start"),it.getString("end")) &&
            (zone.isEmpty() || inside(zone))
    }
    // Apply the shared Contacts selection before either direction, including "all".
    // A later schedule transition must still have the original approval epochs.
    val periods=plan.getJSONObject("periods")
    val grants=if(contacts==null)periods else JSONObject().apply {
        for(number in periods.keys())if(contacts.opt(number)==true)put(number,periods.getLong(number))
    }
    val memberships=plan.getJSONObject("members")
    val result=JSONObject().put("name",active.getString("name"))
    for(key in listOf("send","receive")){
        if(active.get(key)=="all"){
            // The intersection can narrow one direction independently. Never
            // mutate the plan or share a mutable set between send and receive.
            result.put(key,JSONObject().apply {
                for(n in grants.keys())put(n,grants.getLong(n))
            })
            continue
        }
        val audience=active.getJSONObject(key)
        val groups=audience.getJSONArray("groups").strings()
        val numbers=audience.getJSONArray("numbers").strings()
        val allowed=JSONObject()
        for(n in grants.keys()){
            if(n in numbers || memberships.optJSONArray(n)?.strings()?.any { it in groups }==true)
                allowed.put(n,grants.getLong(n))
        }
        result.put(key,allowed)
    }
    return result
}

internal fun Context.textAccess(policy:JSONObject):JSONObject {
    val zones=JSONObject(prefs().getString("textBoundaries",null) ?: "{}")
    val plan=policy.getJSONObject("textPlan")
    val access=resolveText(plan,ZonedDateTime.now(),policy.optJSONObject("contactAudience"),overrideState(plan)) { id ->
        zones.optJSONObject(id)?.let { zoneMatches(id,it,policy.getInt("staleMinutes")) } ?: false
    }
    val mode=policy.textingMode()
    if(!mode.send)access.put("send",JSONObject())
    if(!mode.read)access.put("receive",JSONObject())
    return access
}
