package org.kidsphone.launcher

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONArray
import org.kidsphone.budgetSeconds
import org.kidsphone.availableApps
import org.kidsphone.appMinutes
import org.kidsphone.permitsApp
import org.kidsphone.scheduleBreaks
import java.time.ZonedDateTime
import org.junit.Assume.assumeTrue
import org.junit.Test

class TimeLimitsTest {
    @Test fun scheduleAndPermissionsWithoutUsageAccess() {
        val now=ZonedDateTime.parse("2026-03-02T12:00:00Z")
        val pkg="org.example.reader"
        val rules=JSONObject().put(pkg,"allow")
        val policy=JSONObject().put("apps",rules).put("weekdayStart","08:00").put("end","19:00")
            .put("individual",1).put("weekday",1).put("appMinutes",JSONObject().put(pkg,1))
        check(policy.availableApps(now,false)==setOf(pkg))
        check(policy.availableApps(now,true).isEmpty())
        for(hour in listOf(7,19))check(policy.availableApps(now.withHour(hour),false).isEmpty())
        for(mode in listOf("block","hide","install","ask")){
            rules.put(pkg,mode)
            check(policy.availableApps(now,false).isEmpty())
        }
        policy.put("requests",JSONObject().put("app",JSONObject().put("enabled",true))).put("localApp",pkg)
        check(policy.availableApps(now,false)==setOf(pkg))
        for(paused in listOf("*",pkg))check(policy.put("localPause",paused).availableApps(now,false).isEmpty())
    }

    @Test fun verifyParentUsage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("usageSession")=="yes")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val state=c.snapshot()
        check(!state.parent && state.parentUsage.size==2)
        val pkg="org.example.kidsfixture"
        val adjusted=c.remainingTime(state)
        val raw=c.budgetSeconds(state.settings,ZonedDateTime.now(),false)
        val used=120-adjusted.getValue(pkg)
        check(used in 8..19 && 300-adjusted.getValue("org.example.other")==used)
        check(adjusted.getValue(pkg)-raw.getValue(pkg) in 9..12)
    }

    @Test fun validateAppMinutes() {
        fun invalid(raw:Any) {
            check(runCatching { JSONObject().put("appMinutes",raw).appMinutes() }.isFailure)
        }
        check(JSONObject().appMinutes().isEmpty())
        val app="org.example.reader"
        for(value in listOf(-1,1441,"15",true,1.5,JSONObject.NULL)) invalid(JSONObject().put(app,value))
        invalid(JSONObject.NULL)
        invalid(JSONArray())
        for(pkg in listOf("org.kidsphone.agent","single","org.1bad","org.tést","org."+ "a".repeat(252)))
            invalid(JSONObject().put(pkg,15))
        val full=JSONObject()
        repeat(200) { full.put("org.example.app$it",if(it==0) 0 else 1440) }
        check(JSONObject().put("appMinutes",full).appMinutes().size==200)
        invalid(full.put(app,1))
    }

    @Test fun usagePermissionAndSchedule() {
        val mode=InstrumentationRegistry.getArguments().getString("usage")
        assumeTrue(mode!=null)
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val app="org.example.reader"
        val settings=JSONObject().put("apps",JSONObject().put(app,"allow"))
            .put("weekday",60).put("weekend",90).put("individual",20)
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59.999999999")
        val snapshot=Snapshot(settings=settings)
        val temporary=JSONObject(settings.toString())
            .put("requests",JSONObject().put("app",JSONObject().put("enabled",true)))
        temporary.getJSONObject("apps").put(app,"ask")
        check(!temporary.permitsApp(app))
        temporary.put("localApp","org.example.other")
        check(!temporary.permitsApp(app))
        temporary.put("localApp",app)
        check(temporary.permitsApp(app))
        for(modeName in listOf("hide","block","unknown")) {
            temporary.getJSONObject("apps").put(app,modeName)
            check(!temporary.permitsApp(app))
        }
        temporary.getJSONObject("apps").put(app,"ask")
        if(mode=="deny") {
            check(c.remainingTime(Snapshot(settings=temporary)).isEmpty())
            check(!c.hasUsageAccess())
            check(c.remainingTime(snapshot).isEmpty())
            return
        }
        check(c.hasUsageAccess())
        check(c.remainingTime(snapshot)[app]==1200L)
        val sample=ZonedDateTime.now(java.time.ZoneOffset.UTC).minusDays(2).withHour(16).withMinute(0).withSecond(0).withNano(0)
        val rule=JSONObject().put("days",JSONArray().put(sample.dayOfWeek.value)).put("start","16:00").put("end","16:30")
        check(c.budgetSeconds(temporary,sample,false)[app]==1200L)
        check(c.budgetSeconds(temporary,sample,true)[app]==0L)
        temporary.put("appMinutes",JSONObject().put(app,3)).put("extraMinutes",10)
        check(c.budgetSeconds(temporary,sample,false)[app]==180L)
        temporary.getJSONObject("appMinutes").put(app,0)
        val daily=if(sample.dayOfWeek.value>=6) 90L else 60L
        check(c.budgetSeconds(temporary,sample,false)[app]==(daily+10)*60)
        temporary.put("breaks",JSONArray().put(rule))
        check(c.budgetSeconds(temporary,sample,false)[app]==0L)
        temporary.remove("localApp")
        check(app !in c.budgetSeconds(temporary,sample.plusMinutes(30),false))
        settings.put("breaks",JSONArray().put(rule)).put("extraMinutes",10)
        check(c.budgetSeconds(settings,sample,false)[app]==0L)
        settings.put("localException","break:1")
        check(c.budgetSeconds(settings,sample,false)[app]==0L)
        settings.put("localException","break:0")
        check(c.budgetSeconds(settings,sample,false)[app]==1200L)
        check(c.budgetSeconds(settings,sample,true)[app]==0L)
        settings.remove("localException")
        check(c.budgetSeconds(settings,sample.plusMinutes(30),false)[app]==1200L)
        check(c.budgetSeconds(settings,sample.plusDays(1),false)[app]==1200L)
        settings.put("breaks",JSONArray().put(rule).put(rule))
        check(runCatching { settings.scheduleBreaks() }.isFailure)
        settings.put("breaks",JSONArray().put(rule.put("days",JSONArray().put("1"))))
        check(runCatching { settings.scheduleBreaks() }.isFailure)
        settings.remove("breaks")
        settings.put("end","00:00")
        check(c.remainingTime(snapshot)[app]==0L)
        check(c.remainingTime(snapshot.copy(parent=true)).isEmpty())
        check(!snapshot.allows("unapproved"))
    }
}
