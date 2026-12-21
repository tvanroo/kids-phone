package org.kidsphone.agent

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kidsphone.budgetSeconds

/** Fresh, account-free KidsPair only. No household or network required. */
class ParentUsageTest {
    @Test fun foregroundAcrossSessionAndSleep() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("usageSession")=="yes")
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        fun shell(cmd:String)=ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd))
            .bufferedReader().use { it.readText().trim() }
        check(shell("getprop ro.kernel.qemu")=="1" && shell("getprop ro.boot.qemu.avd_name")=="KidsPair")
        check(shell("dumpsys account").lineSequence().map { it.trim() }
            .filter { it.startsWith("Accounts:") }.toList()==listOf("Accounts: 0"))
        val reboot=InstrumentationRegistry.getArguments().getString("usageBoot")
        if(reboot!=null)check(c.owner() && reboot in setOf("arm","verify"))
        if(reboot=="verify") {
            val prefs=c.prefs()
            check(prefs.getBoolean("usageFixture",false) && !prefs.contains("hosts"))
            check(c.boot()>prefs.getInt("boot",-1) && !c.active())
            check(prefs.getBoolean("managedKiosk",false))
            val windows=c.parentUsage()
            check(windows.size==2 && windows[1]-windows[0] in 9500..12500)
            val now=ZonedDateTime.now()
            val app="org.example.kidsfixture"
            val charged=c.budgetSeconds(c.policy(),now,false).getValue(app)
            val adjusted=c.budgetSeconds(c.policy(),now,false,windows,checkpoint=true).getValue(app)
            val expected=prefs.getLong("expectedRemaining",0)
            check(expected in 101..112 && adjusted in (expected-1)..expected) {
                "raw=$charged adjusted=$adjusted expected=$expected"
            }
            check(c.getSystemService(android.app.ActivityManager::class.java).lockTaskModeState==
                android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)
            c.startActivity(Intent().setComponent(ComponentName(app,"android.app.Activity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle())
            val deadline=SystemClock.elapsedRealtime()+10000
            while(inst.uiAutomation.rootInActiveWindow?.packageName!=app &&
                SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(100)
            check(inst.uiAutomation.rootInActiveWindow?.packageName==app)
            SystemClock.sleep(5000)
            val later=c.budgetSeconds(c.policy(),ZonedDateTime.now(),false,c.parentUsage(),checkpoint=true)
            val left=later.getValue(app)
            check(adjusted-left in 4..10 && 300-later.getValue("org.example.other")==120-left) {
                "restored=$adjusted remaining=$left"
            }
            shell("input keyevent KEYCODE_HOME")
            check(!c.active() && c.getSystemService(android.app.ActivityManager::class.java)
                .lockTaskModeState==android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)
            return
        }
        check(c.prefs().all.isEmpty())
        val pkg="org.example.kidsfixture"
        val p=JSONObject().put("schema",1).put("revision",1).put("numbers",JSONArray())
            .put("apps",JSONObject().put(pkg,"allow").put("org.example.other","allow"))
            .put("weekday",5).put("weekend",5).put("individual",0)
            .put("appMinutes",JSONObject().put(pkg,2))
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59.999999999")
        c.applyPolicy(p)
        fun usage(exclude:Boolean=true):Long {
            val windows=if(exclude)c.parentUsage() else longArrayOf()
            val times=c.budgetSeconds(p,ZonedDateTime.now(),false,windows)
            val used=120-times.getValue(pkg)
            check(300-times.getValue("org.example.other")==used)
            return used
        }
        check(usage()==0L)
        fun launch() {
            shell("am start -W -n $pkg/android.app.Activity")
            check(inst.uiAutomation.rootInActiveWindow?.packageName==pkg)
        }
        launch()
        SystemClock.sleep(5000)
        c.session(1)
        SystemClock.sleep(5000)
        check(c.active())
        c.session(1)
        SystemClock.sleep(5000)
        check(c.active())
        c.session(0)
        val counted=usage()
        val raw=usage(false)
        check(counted in 4..9 && raw-counted in 9..12) { "child=$counted raw=$raw" }
        check(c.parentUsage(bootId=c.boot()+1).isEmpty())
        check(c.parentUsage(wall=System.currentTimeMillis()+60000).isEmpty())
        try {
            shell("input keyevent KEYCODE_SLEEP")
            SystemClock.sleep(9000)
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
        }
        launch()
        SystemClock.sleep(5000)
        shell("input keyevent KEYCODE_HOME")
        SystemClock.sleep(1200)
        val after=usage()
        check(after-counted in 4..10) { "before=$counted after=$after" }
        check(usage(false)-after in 9..12)
        if(reboot=="arm") {
            check(c.prefs().edit().putBoolean("usageFixture",true).putLong("expectedRemaining",120-after).commit())
            c.session(10)
            KioskSupervisor(c).configure(true)
            check(c.active())
        }
    }
}
