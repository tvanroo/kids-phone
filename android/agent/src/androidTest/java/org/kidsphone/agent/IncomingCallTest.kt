package org.kidsphone.agent

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only the host harness drives the emulator modem. The Agent observes phone state only. */
class IncomingCallTest {
    @Test fun kiosk() {
        val phase=InstrumentationRegistry.getArguments().getString("incomingPhase")
        assumeTrue(phase!=null)
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        check(Build.MODEL.contains("sdk") && c.owner())
        check(android.os.ParcelFileDescriptor.AutoCloseInputStream(
            inst.uiAutomation.executeShellCommand("getprop ro.boot.qemu.avd_name")
        ).bufferedReader().use { it.readText().trim() }=="KidsPair")
        val p=c.prefs()
        check(!p.contains("hosts"))
        val supervisor=KioskSupervisor(c)
        val admin=ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val tasks=c.getSystemService(ActivityManager::class.java)
        val app="org.example.kidsfixture"
        fun applyRule(rule:String?){
            val apps=JSONObject()
            if(rule!=null)apps.put(app,rule)
            c.applyPolicy(JSONObject().put("schema",1).put("revision",c.policy().optLong("revision")+1)
                .put("numbers",JSONArray()).put("apps",apps)
                .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59"))
        }
        when(phase){
            "prepare","prepareApp" -> {
                check((p.all.isEmpty() || p.getBoolean("incomingFixture",false)) && dpm.getLockTaskPackages(admin).isEmpty())
                check(p.edit().putBoolean("incomingFixture",true).commit())
                c.session(2)
                if(phase=="prepareApp"){
                    check(!c.packageManager.isPackageSuspended(app))
                    applyRule("allow")
                } else applyRule(null)
                supervisor.configure(true)
                c.session(0)
                check(p.getBoolean("managedKiosk",false))
                check(JSONObject().also(supervisor::report).getBoolean("phoneStateAccess"))
            }
            "hangup" -> {
                check(p.getBoolean("incomingFixture",false) && p.getBoolean("managedKiosk",false))
                check(!c.active() && tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
                check(android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    inst.uiAutomation.executeShellCommand("getprop ro.kernel.qemu")
                ).bufferedReader().use { it.readText().trim() }=="1")
                val dialer="com.google.android.dialer"
                check(c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage==dialer)
                val until=SystemClock.elapsedRealtime()+6000
                while(true){
                    val root=inst.uiAutomation.rootInActiveWindow
                    val end=root?.findAccessibilityNodeInfosByText("End call")?.singleOrNull {
                        it.packageName==dialer && it.isVisibleToUser && it.isEnabled &&
                            it.contentDescription?.toString().equals("End call",true)
                    }
                    if(end!=null){
                        check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED && !c.active())
                        check(end.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                        break
                    }
                    check(SystemClock.elapsedRealtime()<until)
                    Thread.sleep(120)
                }
            }
            "secure" -> {
                check(p.getBoolean("incomingFixture",false) && p.getBoolean("managedKiosk",false))
                ManagedPinTest().secureIncomingCall()
            }
            "withdraw","verify","permissionLost" -> {
                check(p.getBoolean("incomingFixture",false) && p.getBoolean("managedKiosk",false))
                check(!c.active() && tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
                if(phase=="withdraw"){
                    check(dpm.isLockTaskPermitted(app) && !c.packageManager.isPackageSuspended(app))
                    applyRule("block")
                    supervisor.reconcile()
                    check(!dpm.isLockTaskPermitted(app) && c.packageManager.isPackageSuspended(app))
                }
                val report=JSONObject().also(supervisor::report)
                check(report.getBoolean("phoneStateAccess") == (phase!="permissionLost"))
                check(report.getBoolean("kiosk") && report.getBoolean("dialerReady") &&
                    report.getBoolean("systemGuard") && report.getBoolean("activityGuard") &&
                    !report.getBoolean("lockInterrupted") && !report.getBoolean("parent"))
            }
            "release" -> {
                check(p.getBoolean("incomingFixture",false))
                c.session(1)
                val until=SystemClock.elapsedRealtime()+8000
                while(tasks.lockTaskModeState!=ActivityManager.LOCK_TASK_MODE_NONE &&
                    SystemClock.elapsedRealtime()<until)Thread.sleep(100)
                check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_NONE)
                supervisor.configure(false)
                if(c.policy().getJSONObject("apps").has(app))check(!c.packageManager.isPackageSuspended(app))
                c.session(0)
                check(dpm.getLockTaskPackages(admin).isEmpty() && !p.contains("guardBaseline"))
            }
            else -> error("Unexpected fixture phase")
        }
    }
}
