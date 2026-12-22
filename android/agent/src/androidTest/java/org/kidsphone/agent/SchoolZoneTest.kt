package org.kidsphone.agent

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.telecom.TelecomManager
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kidsphone.schoolApplies

/** The observation and school clock are synthetic. The foreground app and DPM are real. */
class SchoolZoneTest {
    @Test fun schoolArrivalAndFallback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("schoolTest")=="disposable")
        val i=InstrumentationRegistry.getInstrumentation()
        val c=i.targetContext
        check(Build.MODEL.contains("sdk") && c.owner())
        val prefs=c.prefs()
        check(prefs.all.isEmpty() || prefs.getBoolean("fixture",false))
        check(!prefs.contains("hosts") && !prefs.contains("managedKiosk"))
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val admin=ComponentName(c,Admin::class.java)
        check(dpm.getLockTaskPackages(admin).isEmpty())
        val dialer=requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        val launcher="org.kidsphone.launcher"
        val app="org.example.kidsfixture"
        check(app!=c.packageName)
        val policy=JSONObject().put("schema",1).put("numbers",JSONArray())
            .put("revision",c.policy().optLong("revision")+1)
            .put("apps",JSONObject().put(app,"allow"))
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59")
            .put("weekday",1440).put("weekend",1440).put("individual",0)
            .put("school",JSONObject().put("zone","zone.test").put("start","08:00").put("end","15:00"))
            .put("staleMinutes",1)
        val zone=JSONObject().put("id","zone.test").put("radius",100)
            .put("latitude",0).put("longitude",0)
        val monday=ZonedDateTime.parse("2026-01-05T10:00:00Z")
        val fix=Location("fixture").apply {
            latitude=0.0
            longitude=0.0
            accuracy=5f
            elapsedRealtimeNanos=SystemClock.elapsedRealtimeNanos()
        }
        var observation:Location?=null
        val kiosk=KioskSupervisor(c) { settings,_ ->
            c.schoolApplies(settings,monday,background=true) { observation }
        }
        fun awaitWindow(pkg:String) {
            val deadline=SystemClock.elapsedRealtime()+8000
            do {
                // KioskBase and Home share the launcher package. Verify the
                // actual focused activity before starting or withdrawing an app.
                val component=if(pkg==launcher)"$launcher/$launcher.Home" else "$pkg/android.app.Activity"
                val windows=android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    i.uiAutomation.executeShellCommand("dumpsys window"))
                if(windows.bufferedReader().use { reader ->
                    reader.readLines().any { "mCurrentFocus=" in it && component in it }
                })return
                SystemClock.sleep(150)
            } while(SystemClock.elapsedRealtime()<deadline)
            error("Expected foreground app unavailable")
        }
        fun verify(allowed:Boolean){
            kiosk.reconcile()
            val packages=dpm.getLockTaskPackages(admin)
            check((app in packages)==allowed)
            check(dialer in packages && launcher in packages)
            check(c.getSystemService(ActivityManager::class.java).lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
        }
        check(prefs.edit().putBoolean("fixture",true).commit())
        c.applyPolicy(policy,zone)
        try {
            c.session(1)
            kiosk.configure(true)
            c.session(0)
            awaitWindow(launcher)
            verify(true)
            val activity=ComponentName(app,"android.app.Activity")
            c.startActivity(Intent().setComponent(activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle())
            awaitWindow(app)
            observation=fix
            verify(false)
            awaitWindow(launcher)
            observation=Location(fix).apply { accuracy=125f }
            verify(true)
            observation=Location(fix).apply { elapsedRealtimeNanos-=61000000000L }
            verify(true)
            observation=fix
            verify(false)
            observation=null
            verify(true)
        } finally {
            c.session(1)
            if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
            c.session(0)
        }
    }
}
