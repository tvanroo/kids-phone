package org.kidsphone.agent

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.view.accessibility.AccessibilityNodeInfo
import android.telecom.TelecomManager
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Attempts only a local, inert fixture activity on an empty disposable owner emulator. */
class KioskGuardTest {
    @Test fun lockAndRestore() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("kioskGuards")=="yes")
        val i=InstrumentationRegistry.getInstrumentation()
        val c=i.targetContext
        val prefs=c.prefs()
        check(Build.MODEL.contains("sdk") && c.owner())
        check(prefs.all.isEmpty() || prefs.getBoolean("fixture",false))
        check(!prefs.contains("hosts") && !prefs.contains("managedKiosk"))
        val admin=ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val initialFeatures=dpm.getLockTaskFeatures(admin)
        val initialKeyguard=dpm.getKeyguardDisabledFeatures(admin)
        fun rules()=dpm.getUserRestrictions(admin).keySet().toSet()
        val initialRules=rules()
        check(dpm.getLockTaskPackages(admin).isEmpty())
        val keep=UserManager.DISALLOW_CONFIG_VPN
        val reserved=listOf("com.android.settings","com.android.vending","com.android.chrome",
            "com.google.android.gm","io.homeassistant.companion.android")
        val probe="org.kidsphone.launcher.test"
        val target=Intent().setClassName(probe,"android.app.Activity")
        check(target.resolveActivityInfo(c.packageManager,0)!=null)
        val tasks=c.getSystemService(ActivityManager::class.java)
        val kiosk=KioskSupervisor(c)
        fun awaitWindow(pkg:String) {
            val deadline=SystemClock.elapsedRealtime()+10000L
            while(i.uiAutomation.rootInActiveWindow?.packageName?.toString()!=pkg) {
                check(SystemClock.elapsedRealtime()<deadline) { "Timed out waiting for fixture window" }
                SystemClock.sleep(200)
            }
        }
        fun tryActivity(locked:Boolean) {
            val activity=i.startActivitySync(Intent(c,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            awaitWindow(c.packageName)
            check(activity.hasWindowFocus())
            check((tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)==locked)
            i.runOnMainSync { activity.startActivity(target) }
            if(locked) {
                // Both API 31 and 36 display a system block notice. The dump labels differ.
                awaitWindow("android")
                val top=android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    i.uiAutomation.executeShellCommand("dumpsys activity activities")
                ).bufferedReader().useLines { lines->
                    lines.first { line->
                        val field=line.trimStart()
                        field.startsWith("topResumedActivity=") || field.startsWith("mResumedActivity:")
                    }
                }
                check("android/com.android.internal.app.BlockedAppActivity" in top)
                check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
                check(i.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                awaitWindow(c.packageName)
                val dialer=requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
                i.runOnMainSync { activity.startActivity(Intent(Intent.ACTION_DIAL)) }
                awaitWindow(dialer)
                check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            } else {
                awaitWindow(probe)
                check(!activity.hasWindowFocus())
            }
        }
        check(prefs.edit().putBoolean("fixture",true).commit())
        try {
            c.session(3)
            val apps=JSONObject()
            for(pkg in reserved)apps.put(pkg,"allow")
            c.applyPolicy(JSONObject().put("schema",1).put("revision",c.policy().optLong("revision")+1)
                .put("numbers",JSONArray()).put("apps",apps))
            tryActivity(false)
            dpm.addUserRestriction(admin,keep)
            val baseline=rules()
            val outgoing=UserManager.DISALLOW_OUTGOING_CALLS
            check(outgoing !in baseline)
            try {
                dpm.addUserRestriction(admin,outgoing)
                check(!JSONObject().also(kiosk::report).getBoolean("dialerReady"))
                check(kiosk.configure(true).startsWith("Check the default Phone app"))
                check(!prefs.contains("managedKiosk") && dpm.getLockTaskPackages(admin).isEmpty())
            } finally {
                dpm.clearUserRestriction(admin,outgoing)
            }
            kiosk.configure(true)
            check(dpm.getLockTaskPackages(admin).none { it in reserved })
            c.session(0)
            SystemClock.sleep(1800)
            val report=JSONObject().also(kiosk::report)
            check(report.getBoolean("managed") && !report.getBoolean("parent"))
            check(report.getBoolean("activityGuard"))
            check(report.getBoolean("systemGuard")) { "Missing: "+KioskGuards(c).missing().sorted() }
            check(report.getBoolean("kiosk") && report.getBoolean("dialerReady"))
            for(pkg in reserved)check(report.getJSONObject("apps").getString(pkg)=="reserved")
            check(c.getSystemService(TelecomManager::class.java).defaultDialerPackage in dpm.getLockTaskPackages(admin))
            check(UserManager.DISALLOW_OUTGOING_CALLS !in rules())
            check(tasks.appTasks.none { it.taskInfo?.baseActivity==ComponentName(c,Main::class.java) })
            // Test the child's navigation buttons offline, with no parent activity open.
            awaitWindow("org.kidsphone.launcher")
            for(key in listOf("KEYCODE_HOME","KEYCODE_APP_SWITCH","KEYCODE_BACK")){
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    i.uiAutomation.executeShellCommand("input keyevent $key")
                ).use { it.readBytes() }
                SystemClock.sleep(600)
                check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED) { "$key left lock task" }
                check(i.uiAutomation.rootInActiveWindow?.packageName=="org.kidsphone.launcher") {
                    "$key left Kids Phone Home"
                }
            }
            // Use the Launcher control rather than a separate test intent.
            fun phone(node:AccessibilityNodeInfo?):AccessibilityNodeInfo? {
                if(node==null)return null
                if(node.text?.toString()=="Phone")return node
                return (0 until node.childCount).firstNotNullOfOrNull { phone(node.getChild(it)) }
            }
            var button=requireNotNull(phone(i.uiAutomation.rootInActiveWindow))
            while(!button.isClickable)button=requireNotNull(button.parent)
            check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitWindow(requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage))
            check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            repeat(4){
                if(i.uiAutomation.rootInActiveWindow?.packageName!="org.kidsphone.launcher"){
                    check(i.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                    SystemClock.sleep(600)
                }
            }
            awaitWindow("org.kidsphone.launcher")
            check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED)
            check(UserManager.DISALLOW_MODIFY_ACCOUNTS in rules())
            tryActivity(true)
            dpm.clearUserRestriction(admin,UserManager.DISALLOW_INSTALL_APPS)
            check(!KioskGuards(c).systemGuard())
            kiosk.reconcile()
            check(KioskGuards(c).systemGuard())
            c.session(2)
            check(rules()==baseline && !prefs.contains("guardBaseline"))
            check(dpm.getLockTaskFeatures(admin)==initialFeatures)
            check(dpm.getKeyguardDisabledFeatures(admin)==initialKeyguard)
        } finally {
            c.session(1)
            if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
            if(keep !in initialRules)dpm.clearUserRestriction(admin,keep)
            c.session(0)
        }
        check(rules()==initialRules && dpm.getLockTaskPackages(admin).isEmpty())
    }
}
