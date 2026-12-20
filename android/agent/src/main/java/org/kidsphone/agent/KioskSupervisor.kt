package org.kidsphone.agent

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import org.json.JSONObject

/** Manage only a kiosk explicitly enabled on this phone. Never silently enable new apps. */
class KioskSupervisor(private val c: Context) {
    private val prefs = c.prefs()
    private val dpm = c.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(c, Admin::class.java)
    private val home = ComponentName(LAUNCHER, "$LAUNCHER.Home")
    private val alarms = c.getSystemService(AlarmManager::class.java)

    private companion object {
        const val LAUNCHER = "org.kidsphone.launcher"
        const val ENABLED = "managedKiosk"
        const val APPROVED = "preparedApps"
        const val EXACT = "exactReturn"
        const val FAILED = "kioskFailure"
        val monitor = Any()
        val timer = Handler(Looper.getMainLooper())
        var callback: Runnable? = null
    }

    private fun packages(): Set<String> {
        val apps = c.policy().optJSONObject("apps") ?: return emptySet()
        return apps.keys().asSequence().filter { apps.optString(it)=="allow" }.toSet()
    }

    private fun base(): Set<String> {
        check(c.packageManager.checkSignatures(c.packageName, LAUNCHER) == PackageManager.SIGNATURE_MATCH)
        check(c.packageManager.getActivityInfo(home,0).enabled)
        val dialer = requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        return setOf(c.packageName, LAUNCHER, dialer)
    }

    private fun pending(): PendingIntent = PendingIntent.getBroadcast(c, 73,
        Intent(c, KioskReceiver::class.java).setAction("org.kidsphone.agent.END_SESSION"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun cancel() {
        callback?.let { timer.removeCallbacks(it) }
        callback = null
        alarms.cancel(pending())
    }

    private fun schedule() {
        val deadline = prefs.getLong("start",0) + prefs.getInt("minutes",0)*60000L
        val app = c.applicationContext
        callback?.let { timer.removeCallbacks(it) }
        val task = Runnable { KioskSupervisor(app).reconcile(forceHome=true) }
        callback = task
        timer.postDelayed(task, (deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0))
        val exact = runCatching {
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,deadline,pending())
                true
            } else false
        }.getOrDefault(false)
        prefs.edit().putBoolean(EXACT,exact).apply()
        if (!exact) alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,deadline,pending())
    }

    fun configure(enable: Boolean): String = synchronized(monitor) {
        check(c.owner() && c.active())
        if (!enable) {
            dpm.clearPackagePersistentPreferredActivities(admin,LAUNCHER)
            dpm.setLockTaskPackages(admin,emptyArray())
            check(dpm.getLockTaskPackages(admin).isEmpty())
            check(prefs.edit().remove(ENABLED).remove(APPROVED).remove(EXACT).remove(FAILED).commit())
            cancel()
            return@synchronized "Test restrictions released. Check the default home app."
        }
        val filter=IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val selected = packages()
        val desired = base() + selected
        val original = dpm.getLockTaskPackages(admin)
        val existing = prefs.getBoolean(ENABLED,false)
        try {
            dpm.setLockTaskPackages(admin,desired.toTypedArray())
            check(dpm.getLockTaskPackages(admin).toSet()==desired)
            dpm.addPersistentPreferredActivity(admin,filter,home)
            check(prefs.edit().putBoolean(ENABLED,true).putStringSet(APPROVED,selected).commit())
        } catch (failure: Exception) {
            if (!existing) runCatching { dpm.clearPackagePersistentPreferredActivities(admin,LAUNCHER) }
            dpm.setLockTaskPackages(admin,original)
            throw failure
        }
        reconcile(forceHome=true)
        "Test allowlist applied"
    }

    /** Re-read session state for every delivery, including late alarms from an older session. */
    fun reconcile(forceHome:Boolean=false) = synchronized(monitor) {
        if (!prefs.getBoolean(ENABLED,false)) return@synchronized
        val result = runCatching {
            check(c.owner())
            if (c.active()) schedule() else cancel()
            val old = prefs.getStringSet(APPROVED,emptySet()).orEmpty()
            val retained = old.intersect(packages())
            if (retained != old) check(prefs.edit().putStringSet(APPROVED,retained).commit())
            val desired = base() + retained
            val actual = dpm.getLockTaskPackages(admin).toSet()
            if (actual != desired) {
                dpm.setLockTaskPackages(admin,desired.toTypedArray())
                check(dpm.getLockTaskPackages(admin).toSet()==desired)
            }
            if (!c.active() && (forceHome || (actual-desired).isNotEmpty())) {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(home).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                val options = ActivityOptions.makeBasic().apply { setLockTaskEnabled(true) }
                c.startActivity(intent,options.toBundle())
            }
        }
        prefs.edit().putBoolean(FAILED,result.isFailure).apply()
    }

    fun warning(): String? = when {
        !prefs.getBoolean(ENABLED,false) -> null
        prefs.getBoolean(FAILED,false) -> "Kiosk update failed. Check launcher, owner and dialer."
        c.active() && !prefs.getBoolean(EXACT,false) -> "Android may delay automatic return. End the session before handoff."
        else -> null
    }

    fun report(status:JSONObject) {
        if (!prefs.getBoolean(ENABLED,false)) return
        runCatching {
            status.put("kiosk",c.getSystemService(ActivityManager::class.java).lockTaskModeState ==
                ActivityManager.LOCK_TASK_MODE_LOCKED)
        }
    }
}

class KioskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        KioskSupervisor(context).reconcile(forceHome=true)
    }
}
