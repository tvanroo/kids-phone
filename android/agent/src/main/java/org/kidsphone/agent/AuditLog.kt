package org.kidsphone.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.round

private const val AUDIT_QUEUE_KEY = "auditQueue"
private const val AUDIT_MAX_QUEUE = 50
private val auditLock = Any()

private fun roundCoord(value: Double): Double = round(value * 1000.0) / 1000.0

/**
 * Append a tamper-evident audit event to the local queue so the next sync
 * uploads it to the family console. When [captureLocation] is true and coarse
 * location access is already granted, attach a rounded (~100m) last-known
 * coordinate from the network provider without triggering a permission prompt
 * or keeping location history.
 */
internal fun Context.recordAuditEvent(
    event: String,
    detail: String = "",
    captureLocation: Boolean = false,
) {
    val entry = JSONObject()
        .put("id", "ev-" + randomHex(8))
        .put("at", System.currentTimeMillis() / 1000L)
        .put("event", event)
        .put("detail", detail.take(160))
    if (captureLocation) {
        runCatching {
            val coarseGranted = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (coarseGranted) {
                val lm = getSystemService(LocationManager::class.java)
                val loc = lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: lm?.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
                if (loc != null && loc.latitude in -90.0..90.0 && loc.longitude in -180.0..180.0) {
                    entry.put("lat", roundCoord(loc.latitude))
                    entry.put("lon", roundCoord(loc.longitude))
                }
            }
        }
    }
    synchronized(auditLock) {
        val p = prefs()
        val existing = runCatching {
            JSONArray(p.getString(AUDIT_QUEUE_KEY, "[]"))
        }.getOrDefault(JSONArray())
        val next = JSONArray()
        val start = (existing.length() - (AUDIT_MAX_QUEUE - 1)).coerceAtLeast(0)
        for (i in start until existing.length()) {
            next.put(existing.get(i))
        }
        next.put(entry)
        p.edit().putString(AUDIT_QUEUE_KEY, next.toString()).commit()
    }
}

internal fun Context.pendingAuditEvents(): JSONArray = synchronized(auditLock) {
    runCatching { JSONArray(prefs().getString(AUDIT_QUEUE_KEY, "[]")) }.getOrDefault(JSONArray())
}

internal fun Context.ackAuditEvents(ackedIds: JSONArray?) {
    if (ackedIds == null || ackedIds.length() == 0) return
    val acked = mutableSetOf<String>()
    for (i in 0 until ackedIds.length()) {
        val id = ackedIds.optString(i)
        if (id.isNotEmpty()) acked.add(id)
    }
    if (acked.isEmpty()) return
    synchronized(auditLock) {
        val p = prefs()
        val existing = runCatching {
            JSONArray(p.getString(AUDIT_QUEUE_KEY, "[]"))
        }.getOrDefault(JSONArray())
        val kept = JSONArray()
        for (i in 0 until existing.length()) {
            val row = existing.optJSONObject(i) ?: continue
            if (row.optString("id") !in acked) kept.put(row)
        }
        if (kept.length() == 0) p.edit().remove(AUDIT_QUEUE_KEY).commit()
        else p.edit().putString(AUDIT_QUEUE_KEY, kept.toString()).commit()
    }
}
