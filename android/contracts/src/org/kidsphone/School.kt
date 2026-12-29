package org.kidsphone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import java.time.LocalTime
import java.time.ZonedDateTime
import org.json.JSONObject

const val BACKGROUND_LOCATION_DISCLOSURE_TITLE = "Family Map Location Access"
const val BACKGROUND_LOCATION_DISCLOSURE_BODY =
    "Family Phone collects location data on a child's phone to enable your family's live Family Map, afternoon route history, and location-stamped Parent Mode unlock alerts even when the app is closed or not in use."
const val BACKGROUND_LOCATION_DISCLOSURE_NOTE =
    "Location is shared only with verified parents in your family, never collected on Parent-role phones, and never sold or used for ads. On the next screen, choose 'While using the app' and then 'Allow all the time' in Android Settings."

internal fun schoolWindow(now:ZonedDateTime, start:LocalTime, end:LocalTime) =
    now.dayOfWeek.value<=5 && now.toLocalTime()>=start && now.toLocalTime()<end

internal fun Context.schoolAccess(background:Boolean) =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED &&
        (!background || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED)

/** Use the freshest available observation, never an older fix to override a newer uncertain one. */
private fun Context.schoolFix(background:Boolean):Location? {
    if(!schoolAccess(background))return null
    val manager=getSystemService(LocationManager::class.java)
    if(!manager.isLocationEnabled)return null
    return manager.getProviders(true).mapNotNull {
        runCatching { manager.getLastKnownLocation(it) }.getOrNull()
    }.maxByOrNull { it.elapsedRealtimeNanos }
}

/** No location history. Failed checks leave the ordinary time and usage rules in force. */
internal fun Context.schoolApplies(policy:JSONObject, now:ZonedDateTime, background:Boolean,
                                   observation:()->Location?={schoolFix(background)}):Boolean = runCatching {
    val school=policy.optJSONObject("school") ?: return false
    val id=school.optString("zone")
    if(id.isEmpty() || !schoolWindow(now,LocalTime.parse(school.getString("start")),
        LocalTime.parse(school.getString("end"))))return false
    val zone=policy.optJSONObject("boundary") ?: return false
    zoneMatches(id, zone, policy.getInt("staleMinutes"), observation)
}.getOrDefault(false)

internal fun Context.zoneMatches(id:String, zone:JSONObject, staleMinutes:Int,
                                 observation:()->Location?={schoolFix(true)}):Boolean = runCatching {
    if(zone.getString("id")!=id)return false
    val latitude=zone.getDouble("latitude")
    val longitude=zone.getDouble("longitude")
    if(latitude !in -90.0..90.0 || longitude !in -180.0..180.0)return false
    val fix=observation() ?: return false
    if(fix.isMock || !fix.hasAccuracy() || fix.elapsedRealtimeNanos<=0 ||
        fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0)return false
    val age=SystemClock.elapsedRealtimeNanos()-fix.elapsedRealtimeNanos
    if(age<0)return false
    val distance=FloatArray(1)
    Location.distanceBetween(fix.latitude,fix.longitude,latitude,longitude,distance)
    insideZone(distance[0].toDouble(),fix.accuracy.toDouble(),zone.getDouble("radius"),
        age/1000000,staleMinutes)
}.getOrDefault(false)
