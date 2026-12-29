package org.kidsphone.agent

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Looper
import org.json.JSONArray
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val locationQueueLock = Any()
private val locationFetchExecutor = Executors.newSingleThreadExecutor()

@Volatile
private var passiveListenerRegistered = false

private const val MAX_QUEUED_POINTS = 720

internal fun Context.hasForegroundLocationPermission(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun Context.hasBackgroundLocationPermission(): Boolean =
    hasForegroundLocationPermission() &&
        checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun Context.childLocationGrantState(): String = when {
    hasBackgroundLocationPermission() -> "background"
    hasForegroundLocationPermission() -> "foreground"
    else -> "denied"
}

private fun Context.hasAnyLocationPermission(): Boolean = hasForegroundLocationPermission()

private fun Context.currentBatteryPercent(): Int = runCatching {
    val bm = getSystemService(BatteryManager::class.java)
    val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    if (pct in 0..100) pct else -1
}.getOrDefault(-1)

private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(a), sqrt(1.0 - a))
}

private fun Context.locationQueueFile(): File = File(filesDir, "location_queue.json")

private fun readQueueLocked(file: File): MutableList<JSONArray> {
    if (!file.exists()) return mutableListOf()
    val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return mutableListOf()
    val out = ArrayList<JSONArray>(arr.length())
    for (i in 0 until arr.length()) {
        arr.optJSONArray(i)?.takeIf { it.length() >= 3 }?.let { out.add(it) }
    }
    return out
}

private fun writeQueueLocked(file: File, items: List<JSONArray>) {
    val arr = JSONArray()
    val slice = if (items.size > MAX_QUEUED_POINTS) items.subList(items.size - MAX_QUEUED_POINTS, items.size) else items
    for (row in slice) arr.put(row)
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(arr.toString())
    if (!tmp.renameTo(file)) {
        file.writeText(arr.toString())
        tmp.delete()
    }
}

internal fun Context.enqueueLocationSample(loc: Location, force: Boolean = false): Boolean {
    val lat = loc.latitude
    val lon = loc.longitude
    if (!lat.isFinite() || !lon.isFinite()) return false
    if (kotlin.math.abs(lat) < 1e-5 && kotlin.math.abs(lon) < 1e-5) return false
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
    val acc = if (loc.hasAccuracy()) loc.accuracy.roundToInt().coerceIn(0, 5000) else 0
    if (acc > 3000) return false
    val nowSec = System.currentTimeMillis() / 1000L
    val fixSec = if (loc.time > 0L) (loc.time / 1000L).coerceIn(nowSec - 1800L, nowSec + 30L) else nowSec
    val atSec = if (force) nowSec else fixSec
    val speed = if (loc.hasSpeed() && loc.speed.isFinite()) {
        ((loc.speed.coerceIn(0f, 120f) * 100f).roundToInt() / 100.0)
    } else 0.0
    val bat = currentBatteryPercent()

    synchronized(locationQueueLock) {
        val pref = prefs()
        val lastAt = pref.getLong("lastLocAt", 0L)
        val lastLat = Double.fromBits(pref.getLong("lastLocLatBits", Double.NaN.toRawBits()))
        val lastLon = Double.fromBits(pref.getLong("lastLocLonBits", Double.NaN.toRawBits()))
        if (!force && lastAt > 0L) {
            if (atSec <= lastAt || atSec - lastAt < 45L) return false
            if (lastLat.isFinite() && lastLon.isFinite()) {
                val moved = haversineMeters(lastLat, lastLon, lat, lon)
                if (moved < 18.0 && atSec - lastAt < 900L) {
                    return false
                }
            }
        }
        val finalAt = if (atSec <= lastAt) lastAt + 1L else atSec
        val row = JSONArray()
            .put(finalAt)
            .put((lat * 1_000_000.0).roundToInt() / 1_000_000.0)
            .put((lon * 1_000_000.0).roundToInt() / 1_000_000.0)
            .put(acc)
            .put(speed)
            .put(bat)
        val file = locationQueueFile()
        val queue = readQueueLocked(file)
        queue.add(row)
        writeQueueLocked(file, queue)
        pref.edit()
            .putLong("lastLocAt", finalAt)
            .putLong("lastLocLatBits", lat.toRawBits())
            .putLong("lastLocLonBits", lon.toRawBits())
            .apply()
        return true
    }
}

@SuppressLint("MissingPermission")
internal fun ensurePassiveLocationRegistered(context: Context) {
    val app = context.applicationContext
    if (passiveListenerRegistered || !app.hasAnyLocationPermission()) return
    val lm = app.getSystemService(LocationManager::class.java) ?: return
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= 31 && runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.FUSED_PROVIDER)
        } else {
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) add(LocationManager.GPS_PROVIDER)
            if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) add(LocationManager.NETWORK_PROVIDER)
        }
        if (runCatching { lm.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.PASSIVE_PROVIDER)
        }
    }
    if (providers.isEmpty()) return
    val listener = LocationListener { location ->
        if (app.prefs().contains("policy")) {
            locationFetchExecutor.execute {
                runCatching { app.enqueueLocationSample(location, force = false) }
            }
        }
    }
    var registeredAny = false
    for (prov in providers) {
        val ok = runCatching {
            lm.requestLocationUpdates(prov, 120_000L, 30f, listener, Looper.getMainLooper())
            true
        }.getOrDefault(false)
        if (ok) registeredAny = true
    }
    if (registeredAny) {
        passiveListenerRegistered = true
    }
}

@SuppressLint("MissingPermission")
internal fun Context.captureAndQueueLocation(forceFresh: Boolean = false): Boolean {
    if (!prefs().contains("policy") || !hasAnyLocationPermission()) return false
    ensurePassiveLocationRegistered(this)
    val nowSec = System.currentTimeMillis() / 1000L
    val lastAt = prefs().getLong("lastLocAt", 0L)
    if (!forceFresh && lastAt > 0L && nowSec - lastAt < 180L) {
        return false
    }
    val lm = getSystemService(LocationManager::class.java) ?: return false
    var picked: Location? = null
    val activeProviders = buildList {
        if (Build.VERSION.SDK_INT >= 31 && runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.FUSED_PROVIDER)
        }
        if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.GPS_PROVIDER)
        }
        if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.NETWORK_PROVIDER)
        }
    }
    if (forceFresh || nowSec - lastAt > 300L) {
        val prov = activeProviders.firstOrNull()
        if (prov != null) {
            val latch = CountDownLatch(1)
            var fresh: Location? = null
            runCatching {
                lm.getCurrentLocation(prov, null, locationFetchExecutor) { loc ->
                    fresh = loc
                    latch.countDown()
                }
                latch.await(if (forceFresh) 4L else 2L, TimeUnit.SECONDS)
            }
            if (fresh != null) picked = fresh
        }
    }
    if (picked == null) {
        val maxAgeMs = 30 * 60_000L
        val nowMs = System.currentTimeMillis()
        val candidates = (activeProviders + LocationManager.PASSIVE_PROVIDER).distinct().mapNotNull { prov ->
            runCatching { lm.getLastKnownLocation(prov) }.getOrNull()
        }.filter { loc ->
            loc.time <= 0L || (nowMs - loc.time) <= maxAgeMs
        }
        picked = candidates.maxByOrNull { it.time }
    }
    return if (picked != null) enqueueLocationSample(picked, force = forceFresh) else false
}

internal fun Context.pendingLocationBatch(maxPoints: Int = 60, maxBytes: Int = 4200): JSONArray {
    if (maxPoints <= 0 || maxBytes <= 16) return JSONArray()
    synchronized(locationQueueLock) {
        val queue = readQueueLocked(locationQueueFile())
        if (queue.isEmpty()) return JSONArray()
        val batch = JSONArray()
        var used = 2
        for (row in queue) {
            if (batch.length() >= maxPoints) break
            val rowLen = row.toString().length + 1
            if (used + rowLen > maxBytes && batch.length() > 0) break
            batch.put(row)
            used += rowLen
        }
        return batch
    }
}

internal fun Context.hasMoreQueuedLocations(): Boolean = synchronized(locationQueueLock) {
    readQueueLocked(locationQueueFile()).isNotEmpty()
}

internal fun Context.acknowledgeLocationsUpTo(ackedAt: Long) {
    if (ackedAt <= 0L) return
    synchronized(locationQueueLock) {
        val file = locationQueueFile()
        val queue = readQueueLocked(file)
        if (queue.isEmpty()) return
        val remaining = queue.filter { it.optLong(0, 0L) > ackedAt }
        if (remaining.size != queue.size) {
            writeQueueLocked(file, remaining)
        }
    }
}
