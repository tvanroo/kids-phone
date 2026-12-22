package org.kidsphone.agent

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** English disposable emulators only. No server or real accounts. */
class AppRequestUiTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private val launcher="org.kidsphone.launcher"
    private val fixture="org.example.kidsfixture"

    private fun find(node:AccessibilityNodeInfo?,pkg:String,label:String):AccessibilityNodeInfo? {
        if(node==null || node.packageName!=pkg)return null
        if(node.text?.contains(label)==true)return node
        for(i in 0 until node.childCount) find(node.getChild(i),pkg,label)?.let { return it }
        return null
    }

    private fun waitFor(pkg:String, label:String, exact:Boolean=false):AccessibilityNodeInfo {
        val end=SystemClock.elapsedRealtime()+35000
        while(SystemClock.elapsedRealtime()<end) {
            val root=inst.uiAutomation.rootInActiveWindow
            find(root,pkg,label)?.let { if(!exact || it.text?.toString()==label)return it }
            SystemClock.sleep(200)
        }
        error("Missing synthetic view $label")
    }

    private fun click(item:AccessibilityNodeInfo) {
        var node=item
        while(!node.isClickable)node=requireNotNull(node.parent)
        check(node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    @Test fun externalSuspension() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("suspensionUi")=="yes")
        val prefs=c.prefs()
        check(android.os.Build.MODEL.contains("sdk") && c.owner() && prefs.all.isEmpty())
        val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val admin=android.content.ComponentName(c,Admin::class.java)
        val kiosk=KioskSupervisor(c)
        check(!c.packageManager.isPackageSuspended(fixture) && dpm.getLockTaskPackages(admin).isEmpty())
        val label="Disposable APK fixture"
        fun setPause(on:Boolean) {
            check(dpm.setPackagesSuspended(admin,arrayOf(fixture),on).isEmpty())
            check(c.packageManager.isPackageSuspended(fixture)==on)
            check(dpm.isLockTaskPermitted(fixture))
            val report=JSONObject()
            kiosk.report(report)
            check(report.getJSONObject("apps").getString(fixture)==if(on)"external" else "allowed")
        }
        try {
            c.session(2)
            c.applyPolicy(JSONObject().put("schema",1).put("revision",1).put("numbers",JSONArray())
                .put("apps",JSONObject().put(fixture,"allow"))
                .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59.999999999"))
            kiosk.configure(true)
            c.session(0)
            waitFor(launcher,label)
            // Model an existing Android suspension outside the Agent's own journal.
            setPause(true)
            val end=SystemClock.elapsedRealtime()+10000
            var absentSince=0L
            while(true) {
                val root=inst.uiAutomation.rootInActiveWindow
                val home=find(root,launcher,"KIDS PHONE")!=null && find(root,launcher,"Parent access")!=null
                val now=SystemClock.elapsedRealtime()
                if(home && find(root,launcher,label)==null) {
                    if(absentSince==0L)absentSince=now
                    if(now-absentSince>=3000)break
                } else absentSince=0L
                check(now<end) { "Suspended app shortcut still visible" }
                SystemClock.sleep(200)
            }
            check(!c.active() && c.packageManager.isPackageSuspended(fixture))
            setPause(false)
            click(waitFor(launcher,label))
            val deadline=SystemClock.elapsedRealtime()+10000
            while(inst.uiAutomation.rootInActiveWindow?.packageName!=fixture) {
                check(SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(200)
            }
            check(!c.active())
        } finally {
            c.session(1)
            if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
            dpm.setPackagesSuspended(admin,arrayOf(fixture),false)
            c.session(0)
        }
    }

    @Test fun installationReviewDoesNotAllowLaunch() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("installUi")=="yes")
        val prefs=c.prefs()
        check(android.os.Build.MODEL.contains("sdk") && !c.active() && !c.owner())
        check(prefs.getBoolean("fixture",false) && !prefs.contains("hosts"))
        val original=c.policy()
        val rule=JSONObject().put("enabled",true).put("minutes",5).put("expires",30)
        val apps=JSONObject().put(fixture,"install").put("org.example.hidden","hide")
            .put("com.android.settings","install").put("com.android.vending","install")
            .put("io.homeassistant.companion.android","install").put("org.example.vpn","install")
        val p=JSONObject(original.toString()).put("apps",apps).put("vpn","org.example.vpn")
            .put("requests",JSONObject().put("install",rule))
        check(prefs.edit().putString("policy",p.toString()).putString("hosts","[]").commit())
        try {
            check(c.installChoices()==setOf(fixture))
            c.session(1)
            check(c.parentAppIntent(fixture,ParentAction.PLAY_LISTING)==null)
            c.session(0)
            inst.startActivitySync(Intent(c,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            click(waitFor(c.packageName,"Ask to install an app"))
            click(waitFor(c.packageName,"Request installation of $fixture"))
            waitFor(c.packageName,"Check installation request")
            waitFor(c.packageName,"Unavailable")
            val pending=requireNotNull(c.installState())
            check(!pending.granted && pending.pkg==fixture && !c.active())
            val grant=JSONObject().put("id",pending.id).put("package",fixture)
                .put("revision",p.getLong("revision")).put("minutes",1).put("until",1060)
            val reply=JSONObject().put("serverTime",1000).put("installGrant",grant)
            c.updateInstall(reply,SystemClock.elapsedRealtime())
            waitFor(c.packageName,"Give the phone to a parent")
            check(!c.active() && c.parentAppIntent(fixture,ParentAction.PLAY_LISTING)==null)
            c.session(2)
            waitFor(c.packageName,"Approved installation request")
            check(c.apkApproval()==null && c.installedApp(fixture)==null)
            val file=JSONObject().put("id",randomHex(16)).put("package",fixture).put("version",1)
                .put("revision",p.getLong("revision")).put("sha256",randomHex(32))
                .put("signer",randomHex(32)).put("until",1060)
            c.updateApkApproval(reply.put("apkApproval",file),SystemClock.elapsedRealtime())
            check(c.apkApproval()?.pkg==fixture)
            val saved=JSONObject(prefs.getString("installRequestState",null)!!)
            check(prefs.edit().putString("installRequestState",saved.put("id",randomHex(16)).toString()).commit())
            check(c.apkApproval()==null)
            saved.put("id",pending.id).put("deadline",0)
            check(prefs.edit().putString("installRequestState",saved.toString()).commit())
            check(c.installState()==null && c.apkApproval()==null)
            check(c.parentAppIntent(fixture,ParentAction.PLAY_LISTING)==null)
        } finally {
            c.session(0)
            check(prefs.edit().remove("hosts").remove("installRequestState").remove("apkApproval")
                .remove("apkHandoff").remove("apkId").remove("apkBoot").remove("apkEnd")
                .putString("policy",original.toString()).commit())
        }
    }

    @Test fun ordinaryRequestAndShortcut() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("appUi")=="yes")
        val prefs=c.prefs()
        check(android.os.Build.MODEL.contains("sdk") && !c.active() && !c.owner())
        check(prefs.getBoolean("fixture",false) && !prefs.contains("hosts"))
        val original=c.policy()
        val p=JSONObject(original.toString()).put("apps",JSONObject().put(fixture,"ask")
            .put("com.android.settings","ask").put("org.example.absent","ask"))
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59.999999999")
            .put("individual",30).put("weekday",60).put("weekend",90).put("breaks",JSONArray())
            .put("requests",JSONObject().put("app",JSONObject().put("enabled",true).put("minutes",5).put("expires",30)))
        check(prefs.edit().putString("policy",p.toString()).putString("hosts","[]").commit())
        try {
            check(c.requestableApps()==setOf(fixture))
            inst.startActivitySync(Intent(c,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            click(waitFor(c.packageName,"Ask to use Disposable APK fixture"))
            waitFor(c.packageName,"Check request for Disposable APK fixture")
            waitFor(c.packageName,"Unavailable")
            val state=requireNotNull(c.appState())
            check(!state.granted && state.pkg==fixture && !c.active())
            val grant=JSONObject().put("id",state.id).put("package",fixture)
                .put("revision",p.getLong("revision")).put("minutes",1).put("until",1060)
            c.updateApp(JSONObject().put("serverTime",1000).put("appGrant",grant),SystemClock.elapsedRealtime())
            waitFor(c.packageName,"Disposable APK fixture approved")
            c.startActivity(Intent().setClassName(launcher,"$launcher.Home").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // An exact label excludes the disabled " · Paused" state during refresh.
            val shortcut=waitFor(launcher,"Disposable APK fixture",exact=true)
            click(shortcut)
            val end=SystemClock.elapsedRealtime()+10000
            while(inst.uiAutomation.rootInActiveWindow?.packageName!=fixture) {
                check(SystemClock.elapsedRealtime()<end)
                SystemClock.sleep(200)
            }
            check(!c.active())
        } finally {
            check(prefs.edit().remove("hosts").remove("appState").putString("policy",original.toString()).commit())
        }
    }
}
