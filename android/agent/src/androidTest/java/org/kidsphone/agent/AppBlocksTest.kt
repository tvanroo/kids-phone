package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.Build
import android.telecom.TelecomManager
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class AppBlocksTest {
    @Test fun modeTransitions(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("appBlocks")=="yes")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk"))
        val prefs=c.prefs()
        check(prefs.all.isEmpty() || prefs.getBoolean("fixture",false))
        check(!prefs.contains("hosts") && !prefs.contains("managedKiosk"))
        val pkg="org.kidsphone.launcher.test"
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val admin=ComponentName(c,Admin::class.java)
        val dialer=requireNotNull(c.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        val kiosk=KioskSupervisor(c)
        check(!c.protectedPackage(pkg) && c.protectedPackage(dialer))
        check(!c.packageManager.isPackageSuspended(pkg))
        check(prefs.edit().putBoolean("fixture",true).commit())
        fun change(mode:String){
            val apps=JSONObject().put(pkg,mode).put("org.example.missing","hide").put(dialer,"block")
            c.applyPolicy(JSONObject().put("schema",1).put("revision",c.policy().optLong("revision")+1)
                .put("numbers",JSONArray()).put("apps",apps))
        }
        fun state():String {
            val report=JSONObject()
            kiosk.report(report)
            val apps=report.getJSONObject("apps")
            check(apps.length()==3 && apps.getString("org.example.missing")=="missing")
            check(!c.packageManager.isPackageSuspended(dialer))
            return apps.getString(pkg)
        }
        c.session(0)
        change("block")
        check(state()=="limited" && !c.packageManager.isPackageSuspended(pkg))
        if(!c.owner())return
        check(dpm.getLockTaskPackages(admin).isEmpty())
        try {
            c.session(1)
            kiosk.configure(true)
            check(state()=="parent")
            c.session(0)
            check(state()=="suspended")
            check(c.packageManager.isPackageSuspended(pkg))
            check(pkg !in dpm.getLockTaskPackages(admin) && dialer in dpm.getLockTaskPackages(admin))
            check(JSONObject().also(kiosk::report).getJSONObject("apps").getString(dialer)=="protected")
            c.session(1)
            check(!c.packageManager.isPackageSuspended(pkg) && state()=="parent")
            c.session(0)
            check(state()=="suspended")
            change("hide")
            check(state()=="hidden" && !c.packageManager.isPackageSuspended(pkg))
            change("allow")
            check(state()=="unprepared")
            check(dpm.setPackagesSuspended(admin,arrayOf(pkg),true).isEmpty())
            change("block")
            check(state()=="external")
            c.session(1)
            check(c.packageManager.isPackageSuspended(pkg))
        } finally {
            c.session(1)
            if(prefs.getBoolean("managedKiosk",false))kiosk.configure(false)
            dpm.setPackagesSuspended(admin,arrayOf(pkg),false)
            c.session(0)
        }
        check(!c.packageManager.isPackageSuspended(pkg))
    }
}
