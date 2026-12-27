package org.kidsphone.agent

import android.content.Context
import java.time.LocalTime
import java.time.ZonedDateTime
import org.kidsphone.nextLocalCheckMillis
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray.values() = (0 until length()).map { getString(it) }.toSet()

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

// Re-evaluate at midnight and clock changes too. The end of a period that
// spans midnight belongs to the day after its selected start day.
internal fun JSONObject.nextStudioCheck(now:ZonedDateTime):Long? {
    val periods=getJSONArray("periods")
    if(periods.length()==0)return null
    val times=mutableSetOf<LocalTime>()
    val today=now.dayOfWeek
    for(i in 0 until periods.length()){
        val period=periods.getJSONObject(i)
        val days=period.getJSONArray("days")
        val start=LocalTime.parse(period.getString("start"))
        val end=LocalTime.parse(period.getString("end"))
        val endSource=if(end>start)today else today.minus(1)
        for(j in 0 until days.length()){
            val day=days.getInt(j)
            if(day==today.value)times.add(start)
            if(day==endSource.value)times.add(end)
        }
    }
    // AlarmManager accepts milliseconds. Truncating the duration and the
    // origin separately can schedule one millisecond before the boundary.
    val origin=now.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
    return origin.toInstant().toEpochMilli()+nextLocalCheckMillis(origin,times.toList())
}

/** Project a fresh copy on each access. Never mutate the signed-in user's cached wire body. */
internal fun JSONObject.projectStudio(studio:JSONObject?, now:ZonedDateTime? = ZonedDateTime.now()):JSONObject {
    if(studio==null)return this
    require(studio.getInt("version")==1)
    val periods=studio.getJSONArray("periods")
    val active=if(now==null)null else (0 until periods.length()).map { periods.getJSONObject(it) }.firstOrNull { period ->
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
    put("calendarRules",selection("calendars") as? JSONObject ?: JSONObject())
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
    put("appNames",studio.optJSONObject("appNames") ?: JSONObject())
    put("requiredApps",JSONArray((selection("required") as? JSONArray)?.values().orEmpty().toList()))
    put("backgroundApps",JSONArray((selection("background") as? JSONArray)?.values().orEmpty().toList()))
    return this
}

internal fun locationStatus(requested:Set<String>,granted:Set<String>):String {
    val fine=android.Manifest.permission.ACCESS_FINE_LOCATION
    val coarse=android.Manifest.permission.ACCESS_COARSE_LOCATION
    val background=android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
    return when {
        fine !in requested && coarse !in requested -> "installed"
        fine !in granted && coarse !in granted -> "locationDenied"
        background in requested && background !in granted -> "locationLimited"
        else -> "locationGranted"
    }
}

private fun Context.backgroundStatus(pkg:String):String = runCatching {
    val info=packageManager.getPackageInfo(pkg,android.content.pm.PackageManager.GET_PERMISSIONS)
    val names=info.requestedPermissions.orEmpty()
    val flags=info.requestedPermissionsFlags ?: return@runCatching "installed"
    val granted=names.indices.filter {
        flags[it] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
    }.map { names[it] }.toSet()
    locationStatus(names.toSet(),granted)
}.getOrDefault("installed")

/** Read Android's current restrictions independently of the requested policy and local journal. */
internal class AppChecks(private val c:Context){
    private val admin=android.content.ComponentName(c,Admin::class.java)
    private val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
    private val controls by lazy { dpm.getUserControlDisabledPackages(admin).toSet() }

    fun observe(pkg:String,outside:Boolean,background:Boolean):String = runCatching {
        when {
            c.packageManager.isPackageSuspended(pkg) -> "suspended"
            c.active() -> "parent"
            !c.owner() || !c.prefs().getBoolean("managedKiosk",false) -> "limited"
            outside -> "notSuspended"
            else -> {
                val removal=dpm.isUninstallBlocked(admin,pkg)
                val control=background && pkg in controls
                when {
                    removal && control -> "both"
                    control -> "controlOnly"
                    removal && background -> "controlMissing"
                    removal -> "removalBlocked"
                    else -> "removalOpen"
                }
            }
        }
    }.getOrDefault("unknown")
}

internal fun Context.studioReport():JSONObject? {
    if(!prefs().contains("studio"))return null
    val resolved=policy()
    val packages=resolved.optJSONArray("scheduledApps") ?: JSONArray()
    val pending=prefs().getStringSet("requestedPackages",emptySet()).orEmpty().toMutableSet()
    val rules=resolved.getJSONObject("apps")
    val report=JSONObject()
    val current=packages.values()
    val previous=pending.toSet()
    val background=resolved.optJSONArray("backgroundApps")?.values().orEmpty()
    val required=resolved.optJSONArray("requiredApps")?.values().orEmpty()
    val observations=JSONObject()
    val checks=AppChecks(this)
    pending.retainAll(current)
    for(pkg in current.sorted()){
        val installed=try { packageManager.getApplicationInfo(pkg,0).enabled }
            catch(_:android.content.pm.PackageManager.NameNotFoundException){false}
        if(installed)pending.remove(pkg)
        val optional=resolved.optJSONObject("optionalApps")?.has(pkg)==true
        val result=when {
            rules.optString(pkg)=="block" -> "paused"
            installed && pkg in background -> backgroundStatus(pkg)
            installed -> "installed"
            pkg in pending -> "requested"
            optional -> "available"
            else -> "missing"
        }
        if(report.length()<40 && report.toString().length<5000){
            report.put(pkg,result)
            if(installed && (pkg in background || pkg in required || result=="paused")){
                observations.put(pkg,checks.observe(pkg,result=="paused",pkg in background))
            }
        }
    }
    if(previous!=pending)prefs().edit().putStringSet("requestedPackages",pending).apply()
    return JSONObject().put("revision",resolved.getLong("revision"))
        .put("period",resolved.getString("currentPeriod")).put("apps",report)
        .apply { if(observations.length()>0)put("checks",observations) }
}

/** Only manage restrictions added by this Agent while managed kids mode is active. */
internal fun Context.protectRequired(policy:JSONObject?) {
    val before=prefs().getStringSet("studioUninstall",emptySet()).orEmpty().toMutableSet()
    val previous=prefs().getStringSet("studioBackground",emptySet()).orEmpty()
    if(policy?.has("backgroundApps")!=true && before.isEmpty() && previous.isEmpty())return
    val dpm=getSystemService(android.app.admin.DevicePolicyManager::class.java)
    val admin=android.content.ComponentName(this,Admin::class.java)
    val background=policy?.optJSONArray("backgroundApps")?.values().orEmpty()
    val required=policy?.optJSONArray("requiredApps")?.values().orEmpty()
    val installed=(background+required).filter { pkg ->
        !pkg.startsWith("org.kidsphone.") && runCatching {
            val info=packageManager.getApplicationInfo(pkg,0)
            info.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)==0
        }.getOrDefault(false)
    }.toSet()
    val baseline=dpm.getUserControlDisabledPackages(admin).toSet()-previous
    val owned=installed.intersect(background)-baseline
    if(owned!=previous || !dpm.getUserControlDisabledPackages(admin).containsAll(owned)){
        check(prefs().edit().putStringSet("studioBackground",previous+owned).commit())
        dpm.setUserControlDisabledPackages(admin,(baseline+owned).toList())
        check(prefs().edit().putStringSet("studioBackground",owned).commit())
    }
    for(pkg in before-installed){
        dpm.setUninstallBlocked(admin,pkg,false)
        before.remove(pkg)
        check(prefs().edit().putStringSet("studioUninstall",before.toSet()).commit())
    }
    for(pkg in installed)if(!dpm.isUninstallBlocked(admin,pkg)){
        before.add(pkg)
        check(prefs().edit().putStringSet("studioUninstall",before.toSet()).commit())
        dpm.setUninstallBlocked(admin,pkg,true)
    }
}
