package org.kidsphone.agent

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in on a fresh disposable owner AVD, with the launcher installed as a separate package. */
class KioskTest {
    @Test fun withdrawalAndExpiry() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("kioskTest")=="yes")
        check(Build.MODEL.contains("sdk"))
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val admin=ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        check(c.owner() && dpm.getLockTaskPackages(admin).isEmpty())
        val prefs=c.prefs()
        check(!prefs.contains("hosts") && !prefs.contains("managedKiosk"))
        check(prefs.all.isEmpty() || prefs.getBoolean("fixture",false))
        check(prefs.edit().putBoolean("fixture",true).commit())
        val kiosk=KioskSupervisor(c)
        val app="org.example.reader"
        var rev=c.policy().optLong("revision")
        fun change(rule:String) {
            c.applyPolicy(JSONObject().put("schema",1).put("revision",++rev)
                .put("numbers",JSONArray()).put("apps",JSONObject().put(app,rule)))
        }
        val tasks=c.getSystemService(ActivityManager::class.java)
        try {
            c.session(1)
            change("allow")
            kiosk.configure(true)
            check(app in dpm.getLockTaskPackages(admin))
            change("hide")
            check(app !in dpm.getLockTaskPackages(admin))
            change("allow")
            check(app !in dpm.getLockTaskPackages(admin))
            kiosk.reconcile(forceHome=true)
            check(c.active())
            c.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SystemClock.sleep(1200)
            check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_NONE)
            // Compress this session to three seconds remaining without changing device time.
            check(prefs.edit().putLong("start",SystemClock.elapsedRealtime()-57000L).commit())
            kiosk.reconcile()
            val stop=SystemClock.elapsedRealtime()+15000L
            while (tasks.lockTaskModeState!=ActivityManager.LOCK_TASK_MODE_LOCKED &&
                SystemClock.elapsedRealtime()<stop) SystemClock.sleep(200)
            check(!c.active() && tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            check(!prefs.getBoolean("kioskFailure",false))
        } finally {
            c.session(1)
            if (prefs.getBoolean("managedKiosk",false)) kiosk.configure(false)
            c.session(0)
        }
        check(dpm.getLockTaskPackages(admin).isEmpty())
    }
}
