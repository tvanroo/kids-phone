package org.kidsphone.agent

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telecom.TelecomManager
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kidsphone.availableApps
import org.kidsphone.budgetSeconds
import org.kidsphone.hasBudgetAccess
import java.time.ZonedDateTime

class LiveBudgetTest {
    @Test fun foregroundCutoff() {
        val mode=InstrumentationRegistry.getArguments().getString("budgetTest")
        val external=mode=="sleep" || mode=="parent" || mode=="package" || mode=="pause" || mode=="reward"
        assumeTrue(mode=="allow" || mode=="deny" || mode=="break" || external)
        val i=InstrumentationRegistry.getInstrumentation()
        val c=i.targetContext
        check(Build.MODEL.contains("sdk") && c.owner())
        if(mode!="break")check(c.hasBudgetAccess()==(mode!="deny"))
        val prefs=c.prefs()
        check(prefs.all.isEmpty() || prefs.getBoolean("fixture",false))
        check(!prefs.contains("hosts") && !prefs.contains("managedKiosk"))
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val admin=ComponentName(c,Admin::class.java)
        check(dpm.getLockTaskPackages(admin).isEmpty())
        val dialer=requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        check(prefs.edit().putBoolean("fixture",true).commit())
        // The instrumentation package is reserved. Exercise overrides on the optional :fixture APK.
        val app=if(external) "org.example.kidsfixture" else i.context.packageName
        check(app!=c.packageName)
        val policy=JSONObject().put("schema",1).put("numbers",JSONArray())
            .put("revision",c.policy().optLong("revision")+1)
            .put("apps",JSONObject().put(app,"allow"))
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59")
            .put("weekday",1440).put("weekend",1440).put("individual",0)
        if(mode=="parent" || mode=="sleep") {
            check(prefs.getBoolean("fixture",false) && !prefs.contains("usageOrigin"))
            policy.put("weekday",1).put("weekend",1).put("individual",1)
            check(c.budgetSeconds(policy,ZonedDateTime.now(),false).getValue(app)==60L)
        }
        if(mode=="reward") {
            val rule=JSONObject().put("enabled",true).put("minutes",1)
            policy.put("weekday",1).put("weekend",1).put("requests",JSONObject().put("time",rule))
            check(c.budgetSeconds(policy,ZonedDateTime.now(),false).getValue(app)>30)
        }
        if(mode=="allow" || mode=="package") {
            val used=86400L-c.budgetSeconds(policy,ZonedDateTime.now(),false).getValue(app)
            val cap=(used/60+1).toInt()
            if(mode=="package") {
                check(c.packageManager.getLaunchIntentForPackage(app)!=null)
                check(used<86340L)
                val invalid=JSONObject(policy.toString()).put("appMinutes",JSONObject().put(app,"1"))
                check(runCatching { c.applyPolicy(invalid) }.isFailure)
                check(c.policy().optLong("revision")<policy.getLong("revision"))
                policy.put("appMinutes",JSONObject().put(app,cap))
            } else policy.put("individual",cap)
        }
        // Use actual local minutes. Leave time for the activity to reach the foreground.
        val start=ZonedDateTime.now().plusSeconds(75).withSecond(0).withNano(0)
        val end=start.plusMinutes(1)
        if(mode=="break") {
            check(end.toLocalDate()==ZonedDateTime.now().toLocalDate())
            val rule=JSONObject().put("days",JSONArray().put(start.dayOfWeek.value))
                .put("start",start.toLocalTime().toString()).put("end",end.toLocalTime().toString())
            policy.put("breaks",JSONArray().put(rule))
        }
        c.applyPolicy(policy)
        val kiosk=KioskSupervisor(c)
        try {
            c.session(1)
            kiosk.configure(true)
            if(mode=="parent") {
                val endParent=prefs.getLong("start",0)+60000
                c.startActivity(checkNotNull(c.packageManager.getLaunchIntentForPackage(app)))
                fun awaitForeground(pkg:String) {
                    val until=SystemClock.elapsedRealtime()+10000
                    while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!=pkg) {
                        check(SystemClock.elapsedRealtime()<until) { "Expected foreground $pkg" }
                        SystemClock.sleep(100)
                    }
                }
                awaitForeground(app)
                check(c.active())
                SystemClock.sleep((endParent-SystemClock.elapsedRealtime()+2500).coerceAtLeast(0))
                check(!c.active())
                val now=ZonedDateTime.now()
                check(c.budgetSeconds(policy,now,false).getValue(app)<15)
                check(c.budgetSeconds(policy,now,false,c.parentUsage()).getValue(app)>=55)
                awaitForeground("org.kidsphone.launcher")
            } else c.session(0)
            if(mode=="sleep") {
                val ready=SystemClock.elapsedRealtime()+20000
                while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!="org.kidsphone.launcher" &&
                    SystemClock.elapsedRealtime()<ready)SystemClock.sleep(100)
                check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()=="org.kidsphone.launcher")
            }
            SystemClock.sleep(1500)
            check(dialer in dpm.getLockTaskPackages(admin))
            if(mode!="deny") {
                check(app in dpm.getLockTaskPackages(admin))
                val activity=ComponentName(app,if(external) "android.app.Activity"
                    else BudgetFixtureActivity::class.java.name)
                fun openFixture() {
                    c.startActivity(Intent().setComponent(activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle())
                }
                val childStart=SystemClock.elapsedRealtime()
                openFixture()
                val deadline=childStart+(if(mode=="sleep")160000L else 90000L)
                if(mode=="break" || external) {
                    val opened=SystemClock.elapsedRealtime()+8000
                    while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!=app &&
                          SystemClock.elapsedRealtime()<opened) SystemClock.sleep(100)
                    check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()==app)
                    if(mode=="break") check(ZonedDateTime.now()<start)
                }
                if(mode=="parent") {
                    // Replay a late backup alarm with the child already using the app.
                    kiosk.reconcileReturn()
                    SystemClock.sleep(1500)
                    check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()==app)
                }
                if(mode=="sleep") {
                    val power=c.getSystemService(android.os.PowerManager::class.java)
                    val am=c.getSystemService(ActivityManager::class.java)
                    fun command(cmd:String) {
                        android.os.ParcelFileDescriptor.AutoCloseInputStream(i.uiAutomation.executeShellCommand(cmd))
                            .use { it.readBytes() }
                    }
                    fun confined() {
                        check(!c.active() && am.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
                        val allowed=dpm.getLockTaskPackages(admin)
                        check(app in allowed && dialer in allowed)
                    }
                    fun left()=c.budgetSeconds(policy,ZonedDateTime.now(),false,c.parentUsage()).getValue(app)
                    SystemClock.sleep(8000)
                    confined()
                    val before=left()
                    check(before in 43..54)
                    try {
                        command("input keyevent KEYCODE_SLEEP")
                        SystemClock.sleep(1800)
                        // Cross the original one-minute alarm while the display is off.
                        val wake=SystemClock.elapsedRealtime()+63000
                        while(SystemClock.elapsedRealtime()<wake) {
                            check(!power.isInteractive)
                            confined()
                            SystemClock.sleep(500)
                        }
                        check(left() in (before-4)..before)
                    } finally {
                        command("input keyevent KEYCODE_WAKEUP")
                        command("wm dismiss-keyguard")
                    }
                    val until=SystemClock.elapsedRealtime()+10000
                    while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!=app &&
                        SystemClock.elapsedRealtime()<until)SystemClock.sleep(100)
                    check(power.isInteractive && i.uiAutomation.rootInActiveWindow?.packageName?.toString()==app)
                    confined()
                    check(left() in (before-8)..before)
                }
                if(mode=="pause") {
                    val pause=JSONObject().put("id",randomHex(16)).put("revision",policy.getLong("revision"))
                        .put("package",app).put("minutes",1).put("until",1020)
                    c.applyPolicy(policy,response=JSONObject().put("serverTime",1000).put("appPause",pause))
                    check(c.appPause()?.pkg==app)
                }
                while(app in dpm.getLockTaskPackages(admin) && SystemClock.elapsedRealtime()<deadline)
                    SystemClock.sleep(500)
                if(mode=="sleep") {
                    val duration=SystemClock.elapsedRealtime()-childStart
                    check(duration in 118000..150000) { "Unexpected cutoff across sleep at $duration ms" }
                    val until=SystemClock.elapsedRealtime()+8000
                    while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!="org.kidsphone.launcher" &&
                        SystemClock.elapsedRealtime()<until)SystemClock.sleep(100)
                    check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()=="org.kidsphone.launcher")
                }
                if(mode=="parent") {
                    val duration=SystemClock.elapsedRealtime()-childStart
                    check(duration in 54000..80000) { "Unexpected child cutoff at $duration ms" }
                    check(c.budgetSeconds(policy,ZonedDateTime.now(),false,c.parentUsage()).getValue(app)==0L)
                }
                if(mode=="reward") {
                    // Start from a real, exhausted daily budget and deliver the last 20 seconds offline.
                    check(app !in dpm.getLockTaskPackages(admin))
                    check(c.budgetSeconds(policy,ZonedDateTime.now(),false).getValue(app)==0L)
                    val reward=JSONObject().put("id",randomHex(16)).put("revision",policy.getLong("revision"))
                        .put("minutes",1).put("until",1020)
                    val response=JSONObject().put("serverTime",1000).put("timeReward",reward)
                    c.applyPolicy(policy,response=response)
                    check(c.extraMinutes()==1 && app in dpm.getLockTaskPackages(admin))
                    val expiry=prefs.getLong("bonusDeadline",0)
                    openFixture()
                    val opened=SystemClock.elapsedRealtime()+8000
                    while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!=app &&
                          SystemClock.elapsedRealtime()<opened) SystemClock.sleep(100)
                    check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()==app)
                    c.applyPolicy(policy,response=response)
                    check(prefs.getLong("bonusDeadline",0)==expiry)
                    while(SystemClock.elapsedRealtime()<expiry-500) {
                        check(app in dpm.getLockTaskPackages(admin) && dialer in dpm.getLockTaskPackages(admin))
                        SystemClock.sleep(250)
                    }
                    while(app in dpm.getLockTaskPackages(admin) && SystemClock.elapsedRealtime()<expiry+10000)
                        SystemClock.sleep(250)
                    check(c.activeReward()==null && c.extraMinutes()==0)
                    val returned=SystemClock.elapsedRealtime()+8000
                    while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!="org.kidsphone.launcher" &&
                          SystemClock.elapsedRealtime()<returned) SystemClock.sleep(100)
                    check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()=="org.kidsphone.launcher")
                }
                if(mode!="pause" && mode!="break") check(c.budgetSeconds(policy,ZonedDateTime.now(),false).getValue(app)==0L)
            }
            if(mode=="package") {
                val returned=SystemClock.elapsedRealtime()+8000
                while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!="org.kidsphone.launcher" &&
                      SystemClock.elapsedRealtime()<returned) SystemClock.sleep(100)
                check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()=="org.kidsphone.launcher")
                val now=ZonedDateTime.now()
                check(c.budgetSeconds(policy.put("extraMinutes",15),now,false).getValue(app)==0L)
                policy.remove("appMinutes")
                check(c.budgetSeconds(policy,now,false).getValue(app)>0L)
            }
            check(app !in dpm.getLockTaskPackages(admin))
            check(dialer in dpm.getLockTaskPackages(admin))
            check("org.kidsphone.launcher" in dpm.getLockTaskPackages(admin))
            check(c.getSystemService(ActivityManager::class.java).lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            if(mode=="pause") {
                val returned=SystemClock.elapsedRealtime()+8000
                while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!="org.kidsphone.launcher" &&
                      SystemClock.elapsedRealtime()<returned) SystemClock.sleep(100)
                check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()=="org.kidsphone.launcher")
                val deadline=requireNotNull(c.appPause()).deadline
                while(SystemClock.elapsedRealtime()<deadline-500) {
                    check(app !in dpm.getLockTaskPackages(admin))
                    check(dialer in dpm.getLockTaskPackages(admin))
                    SystemClock.sleep(250)
                }
                while(app !in dpm.getLockTaskPackages(admin) && SystemClock.elapsedRealtime()<deadline+15000)
                    SystemClock.sleep(250)
                check(c.appPause()==null && app in dpm.getLockTaskPackages(admin))
                check(dialer in dpm.getLockTaskPackages(admin))
                check(c.getSystemService(ActivityManager::class.java).lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            }
            if(mode=="break") {
                check(ZonedDateTime.now()>=start && ZonedDateTime.now()<start.plusSeconds(10))
                check(app !in policy.put("extraMinutes",15).availableApps(ZonedDateTime.now(),false))
                val deadline=SystemClock.elapsedRealtime()+75000L
                SystemClock.sleep(2000)
                check(i.uiAutomation.rootInActiveWindow?.packageName?.toString()=="org.kidsphone.launcher")
                while(app !in dpm.getLockTaskPackages(admin) && SystemClock.elapsedRealtime()<deadline)
                    SystemClock.sleep(500)
                check(app in dpm.getLockTaskPackages(admin) && ZonedDateTime.now()>=end)
                check(c.getSystemService(ActivityManager::class.java).lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            }
        } finally {
            c.session(1)
            if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
            c.session(0)
        }
    }
}
