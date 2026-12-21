package org.kidsphone.agent

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** English disposable ordinary emulator only. No server or real accounts. */
class AppRequestUiTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private val launcher="org.kidsphone.launcher"
    private val fixture="org.example.kidsfixture"

    private fun waitFor(pkg:String, label:String):AccessibilityNodeInfo {
        fun find(node:AccessibilityNodeInfo?):AccessibilityNodeInfo? {
            if(node==null || node.packageName!=pkg)return null
            if(node.text?.contains(label)==true)return node
            for(i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        val end=SystemClock.elapsedRealtime()+35000
        while(SystemClock.elapsedRealtime()<end) {
            val root=inst.uiAutomation.rootInActiveWindow
            find(root)?.let { return it }
            SystemClock.sleep(200)
        }
        error("Missing synthetic view $label")
    }

    private fun click(item:AccessibilityNodeInfo) {
        var node=item
        while(!node.isClickable)node=requireNotNull(node.parent)
        check(node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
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
            val shortcut=waitFor(launcher,"Disposable APK fixture · 1 min left")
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
