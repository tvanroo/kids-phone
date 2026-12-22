package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run on an unpaired disposable owner emulator with the separate fixture installed. */
class PeriodAppsTest {
    @Test fun inheritedAppReturns() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("periodApps")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.prefs()
        check(Build.MODEL.contains("sdk") && c.owner() && !prefs.contains("hosts"))
        check(prefs.all.isEmpty() || prefs.getBoolean("periodFixture",false))
        check(!prefs.getBoolean("managedKiosk",false))
        val admin=android.content.ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val app="org.example.kidsfixture"
        check(dpm.getLockTaskPackages(admin).isEmpty() && !c.protectedPackage(app))
        check(!c.packageManager.isPackageSuspended(app))
        val kiosk=KioskSupervisor(c)
        check(prefs.edit().putBoolean("periodFixture",true).commit())
        fun apply(rule:String?, plan:JSONObject?=null, start:String="00:00") {
            val policy=JSONObject().put("schema",1).put("revision",c.policy().optLong("revision")+1)
                .put("numbers",JSONArray()).put("apps",JSONObject().put(app,rule))
                .put("weekdayStart",start).put("weekendStart",start).put("end","23:59:59")
            c.applyPolicy(policy,response=JSONObject().put("studio",plan))
        }
        fun allowed()=dpm.isLockTaskPermitted(app)
        fun paused()=c.packageManager.isPackageSuspended(app)
        fun prepared()=app in prefs.getStringSet("preparedApps",emptySet()).orEmpty()
        fun school():JSONObject {
            val now=ZonedDateTime.now()
            val end=now.plusSeconds(18)
            check(now.dayOfYear==end.dayOfYear && now.offset==end.offset)
            return JSONObject("""{
                "version":1,"periods":[{"id":"school","name":"School","days":[1,2,3,4,5,6,7],
                "start":"${now.minusMinutes(1).toLocalTime()}","end":"${end.toLocalTime()}"}],
                "rows":{"everyday":{},"school":{"required":"none"}},
                "policies":{"optional":{},"required":{"none":[]},"background":{}}
            }""")
        }
        try {
            c.session(1)
            apply("allow")
            kiosk.configure(true)
            c.session(0)
            check(allowed() && !paused() && prepared())
            // Simulate a lost strict DNS setting after a parent previously applied it.
            val network=JSONObject().put("dns","family.cloudflare-dns.com").put("vpn","")
            val original=JSONObject(prefs.getString("policy",null)!!)
            original.put("dns",network.getString("dns")).put("vpn","")
            check(dpm.getGlobalPrivateDnsMode(admin)==DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
            check(prefs.edit().putString("policy",original.toString()).putString("networkChange",network.toString()).commit())
            try {
                kiosk.reconcile()
                check(!allowed() && paused() && prepared()) { "Network drift left a prepared app available" }
                val dialer=c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage
                check(dpm.getLockTaskPackages(admin).toSet()==setOf(c.packageName,"org.kidsphone.launcher",dialer))
                c.session(1)
                check(!paused() && kiosk.warning()?.contains("network settings")==true)
                c.session(0)
                check(!allowed() && paused())
                c.session(1)
                check(NetworkPolicy(c).release().startsWith("Automatic DNS restored"))
                c.session(0)
                check(allowed() && !paused() && prepared())
            } finally {
                check(prefs.edit().remove("networkChange").commit())
            }
            // An assigned policy without an active period must still observe
            // opening time before the ordinary 15-second retry.
            val everyday=school().put("periods",JSONArray())
            val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
            val label=c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(app,0)).toString()
            fun shown(text:String,node:AccessibilityNodeInfo?=automation.rootInActiveWindow):Boolean {
                if(node==null || node.packageName!="org.kidsphone.launcher")return false
                return node.text?.toString()==text || (0 until node.childCount).any { shown(text,node.getChild(it)) }
            }
            val ready=SystemClock.elapsedRealtime()+20000
            while(!shown(label) && SystemClock.elapsedRealtime()<ready)Thread.sleep(150)
            check(shown(label)) { "Missing initial fixture shortcut" }
            val opens=ZonedDateTime.now().plusSeconds(6)
            apply("allow",everyday,opens.toLocalTime().toString())
            check(!allowed() && prepared())
            check(paused()) { "Prepared app not suspended before opening" }
            val limit=SystemClock.elapsedRealtime()+10000
            var sawPause=false
            while(!allowed() && SystemClock.elapsedRealtime()<limit){
                if(!sawPause)sawPause=shown("Optional apps paused · Available from ${opens.toLocalTime()}")
                Thread.sleep(100)
            }
            check(sawPause) { "Missing opening time on Home" }
            check(allowed() && !ZonedDateTime.now().isBefore(opens)) { "Opening time lost to retry" }
            while(!shown(label) && SystemClock.elapsedRealtime()<limit)Thread.sleep(100)
            check(shown(label) && !paused()) { "Home did not restore the app at opening time" }
            // A background assignment hides the shortcut but must not inherit
            // the foreground suspension, even outside ordinary app hours.
            val background=school().apply {
                getJSONObject("rows").getJSONObject("school").put("background","service")
                getJSONObject("policies").getJSONObject("background").put("service",JSONArray().put(app))
            }
            apply("allow",background,"23:59")
            check(!allowed() && !paused() && prepared())
            check(c.policy().getJSONObject("apps").getString(app)=="hide")
            apply("allow",school())
            check(!allowed() && paused())
            check(prepared()) { "Temporary override erased the base approval" }
            val until=SystemClock.elapsedRealtime()+28000
            while((!allowed() || paused()) && SystemClock.elapsedRealtime()<until) Thread.sleep(150)
            check(c.policy().getString("currentPeriod")=="Everyday" && allowed() && !paused())
            val list=school().apply {
                getJSONObject("rows").getJSONObject("everyday").put("optional","reader")
                getJSONObject("policies").getJSONObject("optional").put("reader",JSONArray().put(app))
            }
            apply(null,list)
            check(allowed() && !paused())
            val pausedPlan=school().apply {
                getJSONObject("rows").getJSONObject("everyday").put("optional","reader")
                getJSONObject("rows").getJSONObject("school").put("optional","none")
                getJSONObject("policies").getJSONObject("optional")
                    .put("reader",JSONArray().put(app)).put("none",JSONArray())
            }
            apply(null,pausedPlan)
            check(!allowed() && paused())
            check(c.studioReport()!!.getJSONObject("checks").getString(app)=="suspended")
            apply(null)
            check(!allowed() && paused() && !prepared()) { "Removed app must remain suspended" }
            c.session(1)
            check(!paused())
            c.session(0)
            check(paused() && !allowed())
            apply(null,list)
            check(!allowed() && !prepared() && paused())
            c.session(1)
            kiosk.configure(true)
            c.session(0)
            check(allowed() && !paused())
            val permanent=school().apply {
                getJSONObject("rows").getJSONObject("everyday").put("required","none")
            }
            apply("allow",permanent)
            check(!allowed() && paused() && !prepared())
            apply("allow")
            check(!allowed() && !prepared())
            c.session(1)
            kiosk.configure(true)
            c.session(0)
            check(allowed())
            apply("block",school())
            check(!allowed() && paused() && !prepared())
            apply("allow")
            check(!allowed() && !prepared())
            c.session(1)
            kiosk.configure(true)
            c.session(0)
            apply(null)
            check(paused() && !allowed())
        } finally {
            c.session(1)
            if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
            c.session(0)
        }
        check(!paused() && dpm.getLockTaskPackages(admin).isEmpty())
    }
}
