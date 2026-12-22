package org.kidsphone.agent

import org.json.JSONObject
import java.time.ZonedDateTime
import org.junit.Test

class StudioTest {
    @Suppress("DEPRECATION")
    @Test fun savedWifiFilter(){
        val wifi=android.net.wifi.WifiConfiguration()
        wifi.SSID="Sample"
        wifi.networkId=7
        check(wifi.childNetwork()==null)
        wifi.allowedKeyManagement.set(android.net.wifi.WifiConfiguration.KeyMgmt.WPA_PSK)
        check(wifi.childNetwork()=="Sample")
        wifi.hiddenSSID=true
        check(wifi.childNetwork()==null)
        wifi.hiddenSSID=false
        wifi.allowedKeyManagement.set(android.net.wifi.WifiConfiguration.KeyMgmt.NONE)
        check(wifi.childNetwork()==null)
    }

    @Test fun locationReport(){
        val coarse=android.Manifest.permission.ACCESS_COARSE_LOCATION
        val background=android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
        val requested=setOf(coarse,background)
        check(locationStatus(emptySet(),emptySet())=="installed")
        check(locationStatus(requested,emptySet())=="locationDenied")
        check(locationStatus(requested,setOf(coarse))=="locationLimited")
        check(locationStatus(requested,requested)=="locationGranted")
    }

    @Suppress("DEPRECATION")
    @Test fun managedConnections(){
        val args=androidx.test.platform.app.InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(args.getString("connectionTest")=="disposable")
        val target=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") && target.owner() && !target.prefs().contains("hosts"))
        val c=object:android.content.ContextWrapper(target){
            override fun getSharedPreferences(name:String,mode:Int)=target.getSharedPreferences("connection-test-"+name,mode)
        }
        val manager=target.getSystemService(android.net.wifi.WifiManager::class.java)
        val config=android.net.wifi.WifiConfiguration().apply {
            SSID="\"Example lab\""
            allowedKeyManagement.set(android.net.wifi.WifiConfiguration.KeyMgmt.WPA_PSK)
            preSharedKey="\""+java.util.UUID.randomUUID().toString()+"\""
        }
        check(manager.configuredNetworks.none { it.SSID==config.SSID })
        val id=manager.addNetwork(config)
        check(id>=0)
        try {
            check(c.prefs().edit().putString("policy","""{"childControls":["wifi","bluetooth"]}""").commit())
            check(c.connectionControl("wifi",null).getString(id.toString())=="Example lab"){
                val row=manager.configuredNetworks.firstOrNull { it.networkId==id }
                "found=${row!=null}, hidden=${row?.hiddenSSID}, flags=${row?.allowedKeyManagement}, match=${row?.SSID==config.SSID}"
            }
            val selection=android.os.Bundle().apply { putInt("id",id);putString("name","Changed") }
            check(runCatching { c.connectionControl("wifi",selection) }.isFailure)
            selection.putString("name","Example lab")
            check(c.connectionControl("wifi",selection).getBoolean("requested"))
            check(c.prefs().edit().remove("policy").commit())
            check(runCatching { c.connectionControl("wifi",selection) }.isFailure)
        } finally {
            manager.removeNetwork(id)
            c.prefs().edit().clear().commit()
        }
    }

    @Test fun ownerProtections(){
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("studioOwner")=="yes")
        val target=instrumentation.targetContext
        check(android.os.Build.MODEL.contains("sdk") && target.owner() && !target.prefs().contains("hosts"))
        val c=object:android.content.ContextWrapper(target){
            override fun getSharedPreferences(name:String,mode:Int)=target.getSharedPreferences("owner-test-"+name,mode)
        }
        check(runCatching { c.connectionControl("wifi",null) }.isFailure)
        check(runCatching { c.connectionControl("bluetooth",null) }.isFailure)
        val admin=android.content.ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val pkg="org.example.kidsfixture"
        val old=dpm.getUserControlDisabledPackages(admin).toSet()
        check(pkg !in old && !dpm.isUninstallBlocked(admin,pkg))
        val policy=JSONObject().put("backgroundApps",org.json.JSONArray(listOf(pkg)))
        try {
            fun observation(background:Boolean)=AppChecks(c).observe(pkg,false,background)
            check(observation(true)=="limited")
            check(c.prefs().edit().putBoolean("managedKiosk",true).commit())
            check(observation(true)=="removalOpen")
            c.protectRequired(policy)
            check(observation(true)=="both")
            dpm.setUninstallBlocked(admin,pkg,false)
            check(observation(true)=="controlOnly")
            c.protectRequired(policy)
            check(observation(true)=="both")
            check(dpm.isUninstallBlocked(admin,pkg))
            check(pkg in dpm.getUserControlDisabledPackages(admin))
            c.protectRequired(JSONObject().put("requiredApps",org.json.JSONArray(listOf(pkg))).put("backgroundApps",org.json.JSONArray()))
            check(dpm.isUninstallBlocked(admin,pkg))
            check(pkg !in dpm.getUserControlDisabledPackages(admin))
            check(observation(true)=="controlMissing")
            check(observation(false)=="removalBlocked")
            c.protectRequired(null)
            check(!dpm.isUninstallBlocked(admin,pkg))
            check(dpm.getUserControlDisabledPackages(admin).toSet()==old)
        } finally {
            c.protectRequired(null)
            check(c.prefs().edit().remove("managedKiosk").commit())
        }
    }

    @Test fun restrictionWakeups(){
        val policy=JSONObject("""{
            "weekdayStart":"07:00","weekendStart":"08:00","end":"20:00",
            "school":{"start":"09:00","end":"14:00","zone":"test"},
            "breaks":[{"days":[1],"start":"16:00","end":"17:00"}]
        }""")
        fun next(from:String,to:String,closingOnly:Boolean=true){
            val now=ZonedDateTime.parse(from)
            val delay=org.kidsphone.nextScheduleCheckMillis(policy,now,closingOnly)
            check(now.plusNanos(delay*1000000)==ZonedDateTime.parse(to))
        }
        next("2026-01-05T06:00Z","2026-01-05T07:00Z",false)
        next("2026-01-05T06:00Z","2026-01-05T09:00Z")
        next("2026-01-05T09:00Z","2026-01-05T16:00Z")
        next("2026-01-05T16:00Z","2026-01-05T17:00Z",false)
        next("2026-01-05T16:00Z","2026-01-05T20:00Z")
        next("2026-01-04T06:00Z","2026-01-04T20:00Z")
        next("2026-01-04T20:00Z","2026-01-05T00:00Z")
        policy.getJSONObject("school").put("zone","")
        next("2026-01-05T06:00Z","2026-01-05T16:00Z")
    }

    @Test fun wakeupAcrossClockChanges(){
        val plan=JSONObject("""{"periods":[{"days":[7],"start":"20:00","end":"07:00"}]}""")
        fun edge(from:String,to:String){
            check(plan.nextStudioCheck(ZonedDateTime.parse(from))==ZonedDateTime.parse(to).toInstant().toEpochMilli())
        }
        edge("2026-01-04T19:59:04.123456Z","2026-01-04T20:00Z")
        edge("2026-01-04T19:59Z","2026-01-04T20:00Z")
        edge("2026-01-04T20:00Z","2026-01-05T00:00Z")
        edge("2026-01-05T00:00Z","2026-01-05T07:00Z")
        edge("2026-01-05T07:00Z","2026-01-06T00:00Z")
        val day=plan.getJSONArray("periods").getJSONObject(0)
        day.put("start","01:30").put("end","02:30")
        edge("2026-03-08T01:40-08:00[America/Los_Angeles]","2026-03-08T10:00Z")
        edge("2026-11-01T01:40-07:00[America/Los_Angeles]","2026-11-01T09:00Z")
        edge("2026-11-01T01:00-08:00[America/Los_Angeles]","2026-11-01T09:30Z")
        check(JSONObject("""{"periods":[]}""").nextStudioCheck(ZonedDateTime.now())==null)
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
        check(night.getJSONObject("calendarRules").length()==0)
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
