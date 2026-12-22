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

internal fun resolveText(plan:JSONObject, now:ZonedDateTime, contacts:JSONObject?=null, inside:(String)->Boolean):JSONObject {
    val rules=plan.getJSONArray("rules")
    val manual=plan.optJSONObject("override")
    val active=if(manual!=null && now.toEpochSecond()<manual.getLong("until"))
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
            result.put(key,grants)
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
    val access=resolveText(policy.getJSONObject("textPlan"),ZonedDateTime.now(),policy.optJSONObject("contactAudience")) { id ->
        zones.optJSONObject(id)?.let { zoneMatches(id,it,policy.getInt("staleMinutes")) } ?: false
    }
    val mode=policy.textingMode()
    if(!mode.send)access.put("send",JSONObject())
    if(!mode.read)access.put("receive",JSONObject())
    return access
}
