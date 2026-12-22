package org.kidsphone.agent

import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Resolve real handset activities on a disposable emulator without starting a store or uninstall. */
class ParentAppsTest {
    @Test fun parentOnlyActions() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("parentAppsTest")=="yes")
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk"))
        val c=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String, mode:Int) =
                target.getSharedPreferences("parent-apps-fixture-$name",mode)
        }
        val app="org.kidsphone.launcher.test"
        val missing="org.example.notinstalled"
        val installed=ParentAction.REMOVAL_DETAILS
        val play=ParentAction.PLAY_LISTING
        check(c.packageManager.getLaunchIntentForPackage(app)!=null)
        val apps=JSONObject().put(app,"allow").put(missing,"hide")
            .put("org.kidsphone.launcher","allow").put(c.packageName,"allow")
            .put("com.android.settings","allow").put("io.homeassistant.companion.android","allow")
        val p=JSONObject().put("apps",apps)
        val prefs=c.prefs()
        fun save()=check(prefs.edit().putString("policy",p.toString()).commit())
        try {
            save()
            check(prefs.edit().putInt("minutes",0).commit())
            check(!c.active())
            check(c.parentAppIntent(app,installed)==null && c.parentAppIntent(missing,play)==null)
            c.session(1)
            check(c.active())
            check(prefs.edit().remove("sessionInstall").commit())
            check(!c.active() && c.parentAppIntent(app,installed)==null)
            c.clearReplacedAccess()
            check(prefs.getInt("minutes",-1)==0)
            val request=c.beginRequest()
            check(c.pendingRequest()==request)
            check(prefs.edit().putString("requestInstall","prior").commit())
            check(c.pendingRequest()==null)
            c.clearReplacedAccess()
            check(!prefs.contains("request") && c.beginRequest()!=request)
            val current=c.pendingRequest()
            c.clearReplacedAccess()
            check(current!=null && c.pendingRequest()==current)
            c.session(1)
            check(c.active())
            val started=prefs.getLong("start",-1)
            val boot=c.boot()
            c.clearReplacedAccess()
            c.closeInterruptedUpdate(started+1,boot)
            c.closeInterruptedUpdate(started,boot+1)
            check(c.active() && prefs.getLong("start",-1)==started)
            val details=checkNotNull(c.parentAppIntent(app,installed))
            check(details.action==Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            check(details.component!=null && details.dataString=="package:$app")
            check(c.parentAppIntent(missing,installed)==null)
            for (name in listOf(c.packageName,"org.kidsphone.launcher","com.android.settings",
                "io.homeassistant.companion.android","org.example.notconfigured")) {
                check(c.parentAppIntent(name,installed)==null && c.parentAppIntent(name,play)==null)
            }
            val listing=c.parentAppIntent(missing,play)
            if(listing!=null) {
                val component=checkNotNull(listing.component)
                check(component.packageName=="com.android.vending")
                val flags=c.packageManager.getApplicationInfo(component.packageName,0).flags
                check(flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0)
                check(listing.action==Intent.ACTION_VIEW && listing.dataString=="market://details?id=$missing")
            }
            apps.put(missing,"block")
            p.put("vpn",app)
            save()
            check(c.parentAppIntent(app,installed)==null && c.parentAppIntent(missing,play)==null)
            p.remove("vpn")
            apps.remove(app)
            save()
            check(c.parentAppIntent(app,installed)==null)
            apps.put(app,"hide")
            save()
            check(c.parentAppIntent(app,installed)!=null)
            check(prefs.edit().putInt("boot",-1).commit())
            check(c.parentAppIntent(app,installed)==null)
        } finally {
            check(prefs.edit().clear().commit())
        }
    }
}
