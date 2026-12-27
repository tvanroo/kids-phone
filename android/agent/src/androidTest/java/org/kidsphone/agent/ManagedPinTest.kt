package org.kidsphone.agent

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Fresh disposable owner emulator only. Keep the generated PIN inside the agent process. */
class ManagedPinTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private val am=c.getSystemService(ActivityManager::class.java)
    private val launcher="org.kidsphone.launcher"

    private fun shell(command:String)=
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    private fun await(stage:String, ready:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+30000
        while(!ready()) {
            check(SystemClock.elapsedRealtime()<until) { stage }
            SystemClock.sleep(120)
        }
    }

    private fun locked()=am.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_LOCKED

    private fun button(pkg:String, label:String):AccessibilityNodeInfo? {
        val root=inst.uiAutomation.rootInActiveWindow ?: return null
        if(root.packageName!=pkg || !root.refresh())return null
        fun find(n:AccessibilityNodeInfo?):AccessibilityNodeInfo? {
            if(n==null)return null
            if(n.text?.toString()==label && n.isVisibleToUser)return n
            for(i in 0 until n.childCount)find(n.getChild(i))?.let { return it }
            return null
        }
        var node=find(root) ?: return null
        while(!node.isClickable)node=node.parent ?: return null
        return node.takeIf { it.isEnabled }
    }

    private fun click(pkg:String,label:String) {
        await(label) { button(pkg,label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true }
    }

    private fun nodes():List<AccessibilityNodeInfo> = buildList {
        fun walk(n:AccessibilityNodeInfo?) {
            if(n==null)return
            if(n.isVisibleToUser)add(n)
            for(i in 0 until n.childCount)walk(n.getChild(i))
        }
        walk(inst.uiAutomation.rootInActiveWindow)
    }

    private fun saveContact(pkg:String) {
        fun tap(label:String)=await(label) {
            var node=nodes().firstOrNull { it.packageName==pkg &&
                (it.contentDescription?.toString()==label || it.text?.toString().equals(label,true)) } ?: return@await false
            while(!node.isClickable)node=node.parent ?: return@await false
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
        }
        fun enter(label:String,value:String)=await(label) {
            val node=nodes().firstOrNull { it.packageName==pkg && it.isEditable &&
                (it.hintText?.toString()==label || it.text?.toString()==label) }
            node?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
            })==true
        }
        val google=pkg=="com.google.android.contacts"
        tap(if(google)"Create contact" else "Create new contact")
        if(!google)tap("Cancel")
        enter(if(google)"+1" else "Phone","5550184")
        enter("First name","DemoParent")
        tap("Save")
        await("saved contact") { nodes().any { it.packageName==pkg && !it.isEditable &&
            it.text?.contains("DemoParent")==true } }
    }

    internal fun requestScheduleFromHome() {
        check(locked() && c.owner() && !c.active() && c.scheduleTarget()?.scope=="break:0")
        fun tap(pkg:String,label:String) {
            repeat(6){
                if(button(pkg,label)!=null){
                    click(pkg,label)
                    return
                }
                val scroll=nodes().firstOrNull { it.packageName==pkg && it.isScrollable }
                scroll?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                Thread.sleep(300)
            }
            error("Missing schedule control")
        }
        await("Home focus") {
            shell("dumpsys window").lineSequence().any {
                "mCurrentFocus" in it && "$launcher/" in it && ".Home}" in it
            }
        }
        val monitor=inst.addMonitor(Main::class.java.name,null,false)
        val activity=try {
            tap(launcher,"Parent access")
            requireNotNull(inst.waitForMonitorWithTimeout(monitor,15000) as? Main)
        } finally { inst.removeMonitor(monitor) }
        fun focused():Boolean {
            var ready=false
            inst.runOnMainSync { ready=activity.hasWindowFocus() && !activity.busy }
            return ready
        }
        await("agent focus") { focused() }
        // Expire the Launcher's foreground lease before the child asks.
        Thread.sleep(7500)
        check(focused() && locked() && !c.active())
        tap(c.packageName,"Ask for a schedule exception")
        await("submitted") { c.scheduleState()!=null }
    }

    private fun verifyHome() {
        await("locked") { locked() && !c.active() }
        // KioskBase shares the package and both buttons with Home.
        await("launcher home") { nodes().any { it.packageName==launcher && it.text?.toString()=="KIDS PHONE" } }
        await("phone button") { button(launcher,"Phone")!=null }
        await("parent button") { button(launcher,"Parent access")!=null }
        check(locked() && !c.active())
        val dialer=requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        check(c.getSystemService(DevicePolicyManager::class.java).isLockTaskPermitted(dialer))
        check(KioskSupervisor(c).warning()==null)
    }

    private val keyguard=c.getSystemService(KeyguardManager::class.java)
    private val policy=c.getSystemService(DevicePolicyManager::class.java)

    // Disposable test ONLY. Never change an existing Android credential.
    private fun setupScreenLock():String {
        check(!keyguard.isDeviceSecure && !keyguard.isKeyguardLocked)
        val admin=ComponentName(c,Admin::class.java)
        val random=SecureRandom()
        val token=ByteArray(32).also { random.nextBytes(it) }
        val digits=(10000000+random.nextInt(90000000)).toString()
        check(!policy.isResetPasswordTokenActive(admin))
        var created=false
        try {
            created=policy.setResetPasswordToken(admin,token)
            check(created)
            check(policy.isResetPasswordTokenActive(admin))
            check(policy.resetPasswordWithToken(admin,digits,token,0))
        } finally {
            token.fill(0)
            if(created)check(policy.clearResetPasswordToken(admin))
        }
        await("secure screen lock") { keyguard.isDeviceSecure }
        return digits
    }

    private fun unlockScreen(digits:String) {
        check(keyguard.isDeviceSecure && keyguard.isDeviceLocked)
        shell("wm dismiss-keyguard")
        val ui="com.android.systemui"
        await("system PIN pad") {
            keyguard.isDeviceLocked && nodes().count { it.packageName==ui &&
                it.text?.toString()?.matches(Regex("[0-9]"))==true }>=10
        }
        for(digit in digits) {
            check(keyguard.isDeviceLocked)
            await("system keypad input") {
                check(keyguard.isDeviceLocked)
                button(ui,digit.toString())?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
            }
        }
        if(keyguard.isDeviceLocked) {
            val enter=nodes().firstOrNull { it.packageName==ui && it.viewIdResourceName?.endsWith("/key_enter")==true }
            if(enter==null) shell("input keyevent KEYCODE_ENTER")
            else check(enter.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        await("Android unlocked") { !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked }
    }

    // The host controls only the synthetic modem. Keep Android credentials here.
    internal fun secureIncomingCall() {
        check(Build.MODEL.contains("sdk") && shell("getprop ro.kernel.qemu")=="1")
        check(shell("getprop ro.boot.qemu.avd_name")=="KidsPair")
        check(shell("dumpsys account").lineSequence().map { it.trim() }
            .filter { it.startsWith("Accounts:") }.toList()==listOf("Accounts: 0"))
        check(c.owner() && c.phoneStateAccess() && !c.prefs().contains("hosts"))
        val run=requireNotNull(InstrumentationRegistry.getArguments().getString("ringRun"))
        check(run.matches(Regex("[a-f0-9]{16}")))
        val dialer=requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        check(dialer=="com.google.android.dialer")
        val power=c.getSystemService(PowerManager::class.java)
        val phone=c.getSystemService(android.telephony.TelephonyManager::class.java)
        @Suppress("DEPRECATION")
        fun state()=phone.callState
        fun protected(){
            check(locked() && !c.active() && keyguard.isDeviceSecure && keyguard.isDeviceLocked)
        }
        verifyHome()
        val digits=setupScreenLock()
        shell("input keyevent KEYCODE_SLEEP")
        await("screen locked before ring") { !power.isInteractive && keyguard.isDeviceLocked }
        protected()
        check(c.getFileStreamPath("ring-$run").createNewFile())
        var control:AccessibilityNodeInfo?=null
        await("incoming screen above keyguard") {
            protected()
            control=nodes().firstOrNull { it.packageName==dialer &&
                it.viewIdResourceName=="$dialer:id/incoming_call_puck_container" }
            power.isInteractive && control!=null && state()==android.telephony.TelephonyManager.CALL_STATE_RINGING
        }
        val rect=android.graphics.Rect()
        requireNotNull(control).getBoundsInScreen(rect)
        check(!rect.isEmpty)
        protected()
        shell("input swipe ${rect.centerX()} ${rect.centerY()} ${rect.centerX()} ${rect.centerY()/3} 160")
        await("answer while locked") {
            protected()
            state()==android.telephony.TelephonyManager.CALL_STATE_OFFHOOK
        }
        check(c.getFileStreamPath("answered-$run").createNewFile())
        await("remote hangup") {
            protected()
            state()==android.telephony.TelephonyManager.CALL_STATE_IDLE
        }
        shell("input keyevent KEYCODE_WAKEUP")
        await("secure keyguard after hangup") {
            protected()
            power.isInteractive && keyguard.isKeyguardLocked &&
                inst.uiAutomation.rootInActiveWindow?.packageName=="com.android.systemui"
        }
        unlockScreen(digits)
        verifyHome()
    }

    private fun expireBehindLock(digits:String,idle:Boolean) {
        val power=c.getSystemService(PowerManager::class.java)
        val end=c.prefs().getLong("start",-1)+60000L
        check(c.active() && !locked() && KioskSupervisor(c).exactAccess())
        // Android 12 may still be returning from KioskBase when lock task ends.
        await("parent controls") { button(c.packageName,"Return to kids mode")!=null }
        shell("am start -W -a android.settings.SETTINGS")
        await("parent Settings") {
            shell("dumpsys window").lineSequence().any { "mCurrentFocus" in it && "com.android.settings/" in it }
        }
        check(c.active() && end-SystemClock.elapsedRealtime()>30000L)
        shell("input keyevent KEYCODE_SLEEP")
        await("parent screen locked") { !power.isInteractive && keyguard.isDeviceLocked }
        check(c.active() && !locked())
        try {
            if(idle) {
                shell("dumpsys battery unplug")
                shell("cmd deviceidle force-idle")
                check(shell("cmd deviceidle get deep")=="IDLE" && c.active())
            }
            SystemClock.sleep((end+3000-SystemClock.elapsedRealtime()).coerceAtLeast(0))
            if(idle)check(shell("cmd deviceidle get deep")=="IDLE")
            check(!power.isInteractive && keyguard.isDeviceLocked && !c.active())
            val guards=KioskGuards(c)
            check(guards.systemGuard() && guards.activityGuard())
            check(locked())
        } finally {
            if(idle) {
                shell("cmd deviceidle unforce")
                shell("dumpsys battery reset")
            }
        }
        shell("input keyevent KEYCODE_WAKEUP")
        await("wake after expiry") { power.isInteractive && keyguard.isKeyguardLocked }
        check(keyguard.isDeviceLocked && locked())
        unlockScreen(digits)
        await("locked Home after Android unlock") {
            check(locked() && !c.active())
            val window=inst.uiAutomation.rootInActiveWindow?.packageName?.toString()
            check(window!="com.android.settings")
            window==launcher
        }
        verifyHome()
    }

    @Test fun interruptedUnlockAndReturn() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("managedPin")=="yes")
        check(Build.MODEL.contains("sdk") && shell("getprop ro.kernel.qemu")=="1")
        check(shell("getprop ro.boot.qemu.avd_name")=="KidsPair")
        check(shell("dumpsys account").lineSequence().map { it.trim() }
            .filter { it.startsWith("Accounts:") }.toList()==listOf("Accounts: 0"))
        check(c.owner() && c.prefs().all.isEmpty() && !c.active())
        val screenMode=InstrumentationRegistry.getArguments().getString("secureScreen")
        check(screenMode==null || screenMode in setOf("yes","expiry","idle"))
        val expire=screenMode=="expiry" || screenMode=="idle"
        val secure=screenMode=="yes" || expire
        val screenCode=if(secure)setupScreenLock() else null
        val code=(10000000+SecureRandom().nextInt(90000000)).toString()
        check(code!=screenCode)
        c.preparePin(code,code).finish()
        val minutes=if(expire)1 else 3
        c.applyPolicy(JSONObject().put("schema",1).put("revision",1)
            .put("numbers",JSONArray())
            .put("offlineMinutes",minutes))
        val kiosk=KioskSupervisor(c)
        c.session(1)
        kiosk.configure(true)
        c.session(0)
        verifyHome()

        await("Home focus") {
            shell("dumpsys window").lineSequence().any {
                "mCurrentFocus" in it && "$launcher/" in it && ".Home}" in it
            } && button(launcher,"Parent access")!=null
        }
        val monitor=inst.addMonitor(Main::class.java.name,null,false)
        val activity=try {
            click(launcher,"Parent access")
            requireNotNull(inst.waitForMonitorWithTimeout(monitor,15000) as? Main)
        } finally { inst.removeMonitor(monitor) }
        fun resumed():Boolean {
            var ready=false
            inst.runOnMainSync { ready=activity.hasWindowFocus() && !activity.busy }
            return ready
        }
        await("agent focus") { resumed() }
        check(locked() && !c.active())
        inst.runOnMainSync { activity.pin=code }
        await("entry") { button(c.packageName,"Unlock offline")!=null }
        val power=c.getSystemService(PowerManager::class.java)
        try {
            shell("input keyevent KEYCODE_SLEEP")
            if(secure)await("device locked") { keyguard.isDeviceLocked }
            await("screen off") { !power.isInteractive && !resumed() }
            inst.runOnMainSync { check(activity.pin.isEmpty()) }
            check(locked() && !c.active())
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            if(screenCode==null) shell("wm dismiss-keyguard") else {
                await("secure keyguard") { power.isInteractive && keyguard.isDeviceLocked && keyguard.isKeyguardLocked }
                inst.runOnMainSync {
                    check(activity.pin.isEmpty())
                    activity.pin=code
                    activity.submitPin()
                    check(!activity.busy)
                    activity.pin=""
                }
                check(!c.active() && locked() && !c.prefs().contains("fails"))
                unlockScreen(screenCode)
            }
        }
        await("wake") { resumed() }
        // Window focus can return before the first post-wake Compose frame.
        // Require cleared input and confinement throughout accessibility refresh.
        await("cleared unlock control") {
            check(locked() && !c.active())
            inst.runOnMainSync { check(activity.pin.isEmpty()) }
            resumed() && nodes().any { it.packageName==c.packageName && it.text?.toString()=="Unlock offline" } &&
                button(c.packageName,"Unlock offline")==null
        }
        inst.runOnMainSync {
            activity.pin=code
            activity.submitPin()
            check(activity.busy)
            activity.onWindowFocusChanged(false)
            activity.onWindowFocusChanged(true)
        }
        await("interrupted verification") { resumed() }
        check(locked() && !c.active() && c.prefs().getInt("fails",0)==1)
        await("retry") { c.pinRetrySeconds()==0L }
        inst.runOnMainSync { activity.pin=code }
        click(c.packageName,"Unlock offline")
        await("parent session") { c.active() && am.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_NONE }
        check(c.prefs().getInt("minutes",0)==minutes && !c.prefs().contains("fails"))
        if(expire)expireBehindLock(requireNotNull(screenCode),screenMode=="idle")
        else click(c.packageName,"Return to kids mode")
        verifyHome()
    }
}
