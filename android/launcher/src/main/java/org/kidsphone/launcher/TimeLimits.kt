package org.kidsphone.launcher

import android.content.Context
import java.time.LocalTime
import java.time.ZonedDateTime
import org.kidsphone.*

fun Context.hasUsageAccess() = hasBudgetAccess()

fun Context.remainingTime(snapshot:Snapshot):Map<String,Long> {
    if(snapshot.parent) return emptyMap()
    val now=ZonedDateTime.now()
    return budgetSeconds(snapshot.settings,now,schoolApplies(snapshot,now))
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
