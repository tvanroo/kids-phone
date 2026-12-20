package org.kidsphone.launcher

import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.time.LocalTime
import java.time.ZonedDateTime
import org.kidsphone.*

@Suppress("DEPRECATION")
fun Context.hasUsageAccess() = getSystemService(AppOpsManager::class.java)
    .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(),packageName) ==
    AppOpsManager.MODE_ALLOWED

fun Context.remainingTime(snapshot:Snapshot):Map<String,Long> {
    val p=snapshot.settings
    val rules=p.optJSONObject("apps") ?: return emptyMap()
    val apps=rules.keys().asSequence().filter { rules.optString(it)=="allow" }.toSet()
    if(apps.isEmpty() || snapshot.parent || !hasUsageAccess())return emptyMap()
    val now=ZonedDateTime.now()
    val day=if(now.dayOfWeek.value>=6)"weekend" else "weekday"
    val budget=Budget(p.getInt(day),p.getInt("individual"),LocalTime.parse(p.getString(day+"Start")),
        LocalTime.parse(p.getString("end")))
    val start=now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
    val end=now.toInstant().toEpochMilli()
    val history=getSystemService(UsageStatsManager::class.java).queryEvents(start-86400000L,end)
        ?: return emptyMap()
    val events=sequence {
        val e=Event()
        while(history.hasNextEvent()){
            if(!history.getNextEvent(e))break
            val kind=when(e.eventType) {
                Event.ACTIVITY_RESUMED -> Use.RESUME
                Event.ACTIVITY_PAUSED -> Use.PAUSE
                Event.SCREEN_INTERACTIVE -> Use.SCREEN_ON
                Event.SCREEN_NON_INTERACTIVE -> Use.SCREEN_OFF
                Event.KEYGUARD_SHOWN -> Use.LOCK
                Event.KEYGUARD_HIDDEN -> Use.UNLOCK
                Event.DEVICE_SHUTDOWN,Event.DEVICE_STARTUP -> Use.RESTART
                else -> continue
            }
            yield(UseEvent(e.timeStamp,kind,e.packageName.orEmpty()))
        }
    }
    val times=foregroundMillis(start,end,apps,events)
    val shared=times.values.sum()/1000
    val school=schoolApplies(snapshot,now)
    return apps.associateWith{budget.remaining(now.toLocalTime(),shared,times.getOrDefault(it,0L)/1000,school=school)}
}

private fun Context.schoolApplies(snapshot:Snapshot, now:ZonedDateTime):Boolean = runCatching {
    if(now.dayOfWeek.value>5)return false
    val school=snapshot.settings.getJSONObject("school")
    val id=school.getString("zone")
    if(id.isEmpty() || now.toLocalTime()<LocalTime.parse(school.getString("start")) ||
        now.toLocalTime()>=LocalTime.parse(school.getString("end")))return false
    val zone=snapshot.settings.getJSONObject("boundary")
    if(zone.getString("id")!=id)return false
    if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=0)return false
    val manager=getSystemService(android.location.LocationManager::class.java)
    if(!manager.isLocationEnabled)return false
    val fix=manager.getProviders(true).mapNotNull {
        runCatching { manager.getLastKnownLocation(it) }.getOrNull()
    }.filter{it.hasAccuracy() && !it.isMock}.maxByOrNull{it.elapsedRealtimeNanos} ?: return false
    val distance=FloatArray(1)
    android.location.Location.distanceBetween(fix.latitude,fix.longitude,
        zone.getDouble("latitude"),zone.getDouble("longitude"),distance)
    val age=android.os.SystemClock.elapsedRealtime()-fix.elapsedRealtimeNanos/1000000
    insideZone(distance[0].toDouble(),fix.accuracy.toDouble(),zone.getDouble("radius"),
        age,snapshot.settings.getInt("staleMinutes"))
}.getOrDefault(false)
