package org.kidsphone.agent

import org.json.JSONObject
import java.time.ZonedDateTime
import org.junit.Test

class StudioTest {
    @Test fun locationReport(){
        val coarse=android.Manifest.permission.ACCESS_COARSE_LOCATION
        val background=android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
        val requested=setOf(coarse,background)
        check(locationStatus(emptySet(),emptySet())=="installed")
        check(locationStatus(requested,emptySet())=="locationDenied")
        check(locationStatus(requested,setOf(coarse))=="locationLimited")
        check(locationStatus(requested,requested)=="locationGranted")
    }

    @Test fun ownerProtections(){
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("studioOwner")=="yes")
        val target=instrumentation.targetContext
        check(android.os.Build.MODEL.contains("sdk") && target.owner() && !target.prefs().contains("hosts"))
        val c=object:android.content.ContextWrapper(target){
            override fun getSharedPreferences(name:String,mode:Int)=target.getSharedPreferences("owner-test-"+name,mode)
        }
        val admin=android.content.ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val pkg="org.example.kidsfixture"
        val old=dpm.getUserControlDisabledPackages(admin).toSet()
        check(pkg !in old && !dpm.isUninstallBlocked(admin,pkg))
        val policy=JSONObject().put("backgroundApps",org.json.JSONArray(listOf(pkg)))
        try {
            c.protectRequired(policy)
            check(dpm.isUninstallBlocked(admin,pkg))
            check(pkg in dpm.getUserControlDisabledPackages(admin))
            c.protectRequired(JSONObject().put("requiredApps",org.json.JSONArray(listOf(pkg))).put("backgroundApps",org.json.JSONArray()))
            check(dpm.isUninstallBlocked(admin,pkg))
            check(pkg !in dpm.getUserControlDisabledPackages(admin))
            c.protectRequired(null)
            check(!dpm.isUninstallBlocked(admin,pkg))
            check(dpm.getUserControlDisabledPackages(admin).toSet()==old)
        } finally { c.protectRequired(null) }
    }

    @Test fun singleWinnerAndReturn(){
        val studio=JSONObject("""{
          "version":1,"tags":{"first":["family"],"other":[]},
          "periods":[
            {"id":"2","priority":20,"name":"Morning","days":[1],"start":"06:00","end":"09:00"},
            {"id":"1","priority":10,"name":"Night","days":[7],"start":"20:00","end":"07:00"}
          ],
          "rows":{"everyday":{"messages":"a","optional":"o","settings":"s","contacts":"f"},
            "1":{"optional":"none","messages":"b"},"2":{"background":"bg"}},
          "policies":{"messages":{"a":"approved","b":"off"},"optional":{"o":["org.example.reader"],"none":[]},
             "settings":{"s":["volume"]},"required":{},"background":{"bg":["org.example.reader"]},"contacts":{"f":["family"]}}
        }""")
        fun at(time:String)=JSONObject().put("apps",JSONObject()).projectStudio(studio,ZonedDateTime.parse("2026-01-05T"+time+":00Z"))
        val night=at("05:59")
        check(night.getString("texting")=="off")
        check(night.getJSONObject("apps").getString("org.example.reader")=="block")
        val morning=at("06:00")
        check(morning.getString("texting")=="approved" && morning.getString("currentPeriod")=="Morning")
        check(morning.getJSONObject("apps").getString("org.example.reader")=="hide")
        check(morning.getJSONObject("optionalApps").length()==0)
        check(morning.getJSONObject("contactAudience").length()==1)
        check(morning.getJSONArray("childControls").getString(0)=="volume")
        check(at("09:00").getJSONObject("apps").getString("org.example.reader")=="allow")
    }
}
