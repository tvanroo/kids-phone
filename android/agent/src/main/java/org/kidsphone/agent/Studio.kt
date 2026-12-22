package org.kidsphone.agent

import android.content.Context
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray.values() = (0 until length()).map { getString(it) }.toSet()

/** Project a fresh copy on each access. Never mutate the signed-in user's cached wire body. */
internal fun JSONObject.projectStudio(studio:JSONObject?, now:ZonedDateTime = ZonedDateTime.now()):JSONObject {
    if(studio==null)return this
    require(studio.getInt("version")==1)
    val periods=studio.getJSONArray("periods")
    val active=(0 until periods.length()).map { periods.getJSONObject(it) }.firstOrNull { period ->
        val days=period.getJSONArray("days")
        (0 until days.length()).any { matchesDay(now,days.getInt(it).toString(),period.getString("start"),period.getString("end")) }
    }
    val rows=studio.getJSONObject("rows")
    val base=rows.optJSONObject("everyday") ?: JSONObject()
    val overrides=active?.let { rows.getJSONObject(it.getString("id")) }
    val policies=studio.getJSONObject("policies")
    fun selection(kind:String):Any? {
        val key=if(overrides?.has(kind)==true)overrides.getString(kind) else base.optString(kind)
        return if(key.isEmpty())null else policies.getJSONObject(kind).get(key)
    }
    put("currentPeriod",active?.getString("name") ?: "Everyday")
    selection("messages")?.let { put("texting",it) }
    selection("settings")?.let { put("childControls",it) }
    selection("calendars")?.let { put("calendarRules",it) }
    (selection("contacts") as? JSONArray)?.let {
        val audiences=it.values()
        val tags=studio.getJSONObject("tags")
        val allowed=JSONObject()
        for(number in tags.keys()){
            if("all" in audiences || tags.getJSONArray(number).values().any { group->group in audiences })
                allowed.put(number,true)
        }
        put("contactAudience",allowed)
    }
    val apps=getJSONObject("apps")
    val optional=JSONObject()
    val kinds=listOf("optional","required","background")
    val all=mutableSetOf<String>()
    for(kind in kinds){
        val lists=policies.getJSONObject(kind)
        for(id in lists.keys())all.addAll(lists.getJSONArray(id).values())
    }
    if(selection("required")!=null)for(pkg in apps.keys().asSequence().toList())
        if(apps.optString(pkg)=="allow")apps.put(pkg,"block")
    for(pkg in all)apps.put(pkg,"block")
    for(kind in kinds){
        val list=selection(kind) as? JSONArray ?: continue
        for(pkg in list.values()){
            apps.put(pkg,if(kind=="background")"hide" else "allow")
            if(kind=="optional")optional.put(pkg,true) else optional.remove(pkg)
        }
    }
    if(all.isNotEmpty())put("scheduledApps",JSONArray(all.toList()))
    put("optionalApps",optional)
    return this
}

internal fun Context.visibleDirectory(current:JSONObject):String? {
    val raw=prefs().getString("addressBook",null) ?: return null
    val allowed=current.optJSONObject("contactAudience") ?: return raw
    val rows=JSONArray(raw)
    val result=JSONArray()
    for(i in 0 until rows.length()){
        val row=rows.getJSONObject(i)
        if(row.optBoolean("pending") || allowed.has(row.getString("number")))result.put(row)
    }
    return result.toString()
}
