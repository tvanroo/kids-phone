package org.kidsphone.agent

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject

private const val QUARANTINE_KEY = "quarantinedApps"
internal val PLAY_STORE_PACKAGES = setOf(
    "com.android.vending",
    "com.google.android.gms",
    "com.google.android.gsf",
)
private val quarantineLock = Any()

internal fun Context.quarantinedAppsMap(): JSONObject = synchronized(quarantineLock) {
    runCatching { JSONObject(prefs().getString(QUARANTINE_KEY, "{}")!!) }.getOrDefault(JSONObject())
}

internal fun Context.pruneQuarantinedApps(policy: JSONObject) {
    val apps = policy.optJSONObject("apps")
    val pm = packageManager
    val isOwner = owner()
    val dpm = if (isOwner) getSystemService(DevicePolicyManager::class.java) else null
    val admin = if (isOwner) ComponentName(this, Admin::class.java) else null
    val toUnsuspend = mutableListOf<String>()
    synchronized(quarantineLock) {
        val current = runCatching {
            JSONObject(prefs().getString(QUARANTINE_KEY, "{}")!!)
        }.getOrDefault(JSONObject())
        if (current.length() == 0) return
        val next = JSONObject()
        val keys = current.keys().asSequence().toList()
        for (pkg in keys) {
            val installed = runCatching {
                pm.getApplicationInfo(pkg, 0)
                true
            }.getOrDefault(false)
            val rule = apps?.optString(pkg).orEmpty()
            if (!installed) continue
            if (rule == "allow") {
                toUnsuspend += pkg
                continue
            }
            next.put(pkg, current.optString(pkg, pkg))
        }
        if (next.length() != current.length()) {
            prefs().edit().putString(QUARANTINE_KEY, next.toString()).commit()
        }
    }
    if (isOwner && dpm != null && admin != null && toUnsuspend.isNotEmpty()) {
        runCatching { dpm.setPackagesSuspended(admin, toUnsuspend.toTypedArray(), false) }
    }
}

internal fun Context.reconcileQuarantineSuspension(parentMode: Boolean) {
    if (!owner()) return
    val current = quarantinedAppsMap()
    if (current.length() == 0) return
    val apps = policy().optJSONObject("apps")
    val pm = packageManager
    val dpm = getSystemService(DevicePolicyManager::class.java)
    val admin = ComponentName(this, Admin::class.java)
    val candidates = current.keys().asSequence().filter { pkg ->
        pkg !in PLAY_STORE_PACKAGES &&
            !protectedPackage(pkg) &&
            runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)
    }.toList()
    if (candidates.isEmpty()) return
    if (parentMode) {
        runCatching { dpm.setPackagesSuspended(admin, candidates.toTypedArray(), false) }
    } else {
        val toAllow = candidates.filter { apps?.optString(it) == "allow" }
        if (toAllow.isNotEmpty()) {
            runCatching { dpm.setPackagesSuspended(admin, toAllow.toTypedArray(), false) }
            pruneQuarantinedApps(policy())
        }
        val toSuspend = candidates.filter { apps?.optString(it) != "allow" }
        if (toSuspend.isNotEmpty()) {
            runCatching { dpm.setPackagesSuspended(admin, toSuspend.toTypedArray(), true) }
        }
    }
}

internal fun Context.clearAllQuarantineSuspensions() {
    val pkgs = synchronized(quarantineLock) {
        val current = runCatching {
            JSONObject(prefs().getString(QUARANTINE_KEY, "{}")!!)
        }.getOrDefault(JSONObject())
        val names = current.keys().asSequence().toList()
        if (current.length() > 0) {
            prefs().edit().remove(QUARANTINE_KEY).commit()
        }
        names
    }
    if (owner() && pkgs.isNotEmpty()) {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(this, Admin::class.java)
        runCatching { dpm.setPackagesSuspended(admin, pkgs.toTypedArray(), false) }
    }
}

internal fun Context.handlePendingUninstalls(pkgs: JSONArray?) {
    if (pkgs == null || pkgs.length() == 0 || !owner()) return
    val installer = packageManager.packageInstaller
    val removed = mutableSetOf<String>()
    for (i in 0 until pkgs.length()) {
        val pkg = pkgs.optString(i)
        if (pkg.isBlank() || pkg in PLAY_STORE_PACKAGES || protectedPackage(pkg)) continue
        removed += pkg
        runCatching {
            val pi = PendingIntent.getBroadcast(
                this,
                pkg.hashCode(),
                Intent(this, PackageQuarantineReceiver::class.java)
                    .setAction(PackageQuarantineReceiver.ACTION_UNINSTALL_RESULT),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            installer.uninstall(pkg, pi.intentSender)
        }
    }
    if (removed.isNotEmpty()) {
        synchronized(quarantineLock) {
            val current = runCatching {
                JSONObject(prefs().getString(QUARANTINE_KEY, "{}")!!)
            }.getOrDefault(JSONObject())
            var changed = false
            for (pkg in removed) {
                if (current.has(pkg)) {
                    current.remove(pkg)
                    changed = true
                }
            }
            if (changed) prefs().edit().putString(QUARANTINE_KEY, current.toString()).commit()
        }
    }
}

/**
 * When Play Store auto-quarantine is enabled, any newly installed app outside
 * the approved allowlist is immediately suspended, added to the pending
 * quarantine queue, logged to the audit log, and synced to parents.
 */
class PackageQuarantineReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_UNINSTALL_RESULT = "org.kidsphone.agent.UNINSTALL_RESULT"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_ADDED) return
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
        val pkg = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        val app = context.applicationContext
        val pending = goAsync()
        KioskReceiver.worker.execute {
            try {
                if (!app.owner() || app.active()) return@execute
                val policy = app.policy()
                if (policy.optString("playStoreMode") != "quarantine") return@execute
                if (pkg in PLAY_STORE_PACKAGES || app.protectedPackage(pkg)) return@execute
                if (policy.optJSONObject("apps")?.optString(pkg) == "allow") return@execute
                val dpm = app.getSystemService(DevicePolicyManager::class.java)
                val admin = ComponentName(app, Admin::class.java)
                runCatching { dpm.setPackagesSuspended(admin, arrayOf(pkg), true) }
                val label = runCatching {
                    val info = app.packageManager.getApplicationInfo(pkg, 0)
                    app.packageManager.getApplicationLabel(info).toString().trim()
                }.getOrDefault(pkg).ifBlank { pkg }.take(64)
                synchronized(quarantineLock) {
                    val current = runCatching {
                        JSONObject(app.prefs().getString(QUARANTINE_KEY, "{}")!!)
                    }.getOrDefault(JSONObject())
                    current.put(pkg, label)
                    app.prefs().edit().putString(QUARANTINE_KEY, current.toString()).commit()
                }
                app.recordAuditEvent("app_quarantined", pkg)
                runCatching { app.sync() }
            } finally {
                pending.finish()
            }
        }
    }
}
