package org.kidsphone.agent

import android.content.ContextWrapper
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.kidsphone.schedulePause

class ScheduleGrantTest {
    private fun fixture():ContextWrapper {
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") || android.os.Build.FINGERPRINT.contains("generic"))
        val c=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int)=
                target.getSharedPreferences("schedule-unit-$name",mode)
        }
        val pref=c.prefs()
        check(pref.edit().clear().commit())
        return c
    }

    @Test fun temporaryAppMustMatchTheLocalRequest() {
        val c=fixture()
        val app="org.example.reader"
        val rule=JSONObject().put("enabled",true).put("expires",30).put("minutes",5)
        val p=JSONObject().put("revision",1).put("schema",1).put("numbers",JSONArray())
            .put("apps",JSONObject().put(app,"ask")).put("requests",JSONObject().put("app",rule))
        check(runCatching { c.applyPolicy(JSONObject(p.toString()).put("localApp",app)) }.isFailure)
        c.applyPolicy(p)
        val id=randomHex(16)
        val now=ZonedDateTime.now()
        val end=SystemClock.elapsedRealtime()+300000L
        val saved=JSONObject().put("id",id).put("package",app).put("revision",1)
            .put("boot",c.boot()).put("day",now.toLocalDate().toString()).put("zone",now.zone.id)
            .put("deadline",end).put("end",end).put("granted",false)
        val grant=JSONObject().put("id",id).put("package",app).put("revision",1).put("minutes",5).put("until",1300)
        fun save(record:JSONObject=saved)=check(c.prefs().edit().putString("appState",record.toString()).commit())
        fun deliver(value:JSONObject=grant) {
            c.updateApp(JSONObject().put("serverTime",1000).put("appGrant",value),SystemClock.elapsedRealtime())
        }
        deliver()
        check(c.appState()==null)
        for((key,value) in listOf("id" to randomHex(16),"package" to "org.example.other","revision" to 2,
            "until" to 1301,"minutes" to 6,"minutes" to "5","minutes" to 4.5)) {
            save()
            deliver(JSONObject(grant.toString()).put(key,value))
            check(c.appState()==null)
        }
        for(key in listOf("boot","deadline","revision")) {
            save(JSONObject(saved.toString()).put(key,-1))
            deliver()
            check(c.appState()==null)
        }
        save()
        c.updateApp(JSONObject(),SystemClock.elapsedRealtime())
        check(c.appState()?.granted==false)
        deliver()
        check(c.appState()?.granted==true && c.attachApp(p) in 1..300000)
        check(p.getString("localApp")==app && !c.policy().has("localApp"))
        c.updateApp(JSONObject(),SystemClock.elapsedRealtime())
        deliver()
        check(c.appState()==null && c.attachApp(p)==Long.MAX_VALUE && !p.has("localApp"))
    }

    @Test fun extraMinutesNeedALiveRequestOnFirstDelivery() {
        val c=fixture()
        val pref=c.prefs()
        val rule=JSONObject().put("enabled",true).put("expires",30).put("minutes",5)
        c.applyPolicy(JSONObject().put("revision",1).put("schema",1).put("numbers",JSONArray())
            .put("requests",JSONObject().put("time",rule)))
        fun deliver(id:String) {
            val grant=JSONObject().put("id",id).put("minutes",5).put("until",1300)
            c.updateTime(JSONObject().put("serverTime",1000).put("timeGrant",grant),SystemClock.elapsedRealtime())
        }
        deliver(randomHex(16))
        check(c.extraMinutes()==0)
        for(key in listOf("timeBoot","timeDeadline","timeDay")) {
            c.askForTime()
            val id=requireNotNull(c.timeRequest())
            check(pref.edit().remove(key).commit())
            deliver(id)
            check(c.extraMinutes()==0 && c.timeRequest()==null)
        }
        c.askForTime()
        val id=requireNotNull(c.timeRequest())
        deliver(id)
        check(c.extraMinutes()==5 && c.timeRequest()==null)
        val deadline=pref.getLong("bonusDeadline",0)
        deliver(id)
        check(c.extraMinutes()==5 && pref.getLong("bonusDeadline",0)<=deadline)
        c.updateTime(JSONObject(),SystemClock.elapsedRealtime())
        deliver(id)
        check(c.extraMinutes()==0)
    }

    @Test fun automatedRewardRequiresOneCurrentBoundedWindow() {
        val c=fixture()
        val pref=c.prefs()
        val rule=JSONObject().put("enabled",true).put("expires",30).put("minutes",5)
        val policy=JSONObject().put("revision",1).put("schema",1).put("numbers",JSONArray())
            .put("requests",JSONObject().put("time",rule))
        val id=randomHex(16)
        val grant=JSONObject().put("id",id).put("revision",1).put("minutes",5).put("until",1300)
        fun reply(value:JSONObject=grant)=JSONObject().put("serverTime",1000).put("timeReward",value)
        fun deliver(data:JSONObject=reply())=c.applyPolicy(policy,response=data)
        for((key,value) in listOf("id" to "bad","minutes" to 6,"minutes" to "5","minutes" to 5.1,
                "revision" to 2,"revision" to "1","until" to 1301,"until" to 1000)) {
            deliver(reply(JSONObject(grant.toString()).put(key,value)))
            check(c.activeReward()==null && c.extraMinutes()==0)
        }
        deliver(reply().put("timeGrant",grant))
        check(c.extraMinutes()==0)
        c.askForTime()
        deliver()
        check(c.extraMinutes()==0 && c.timeRequest()!=null)
        check(pref.edit().remove("timeRequest").commit())
        deliver()
        check(c.activeReward()==id && c.extraMinutes()==5 && !c.active())
        val first=pref.getLong("bonusDeadline",0)
        deliver(reply().put("serverTime",1100))
        val shortened=pref.getLong("bonusDeadline",0)
        check(shortened<first && c.activeReward()==id)
        deliver()
        check(pref.getLong("bonusDeadline",0)==shortened)
        deliver(JSONObject())
        deliver()
        check(c.activeReward()==null && c.extraMinutes()==0)
        deliver(reply(JSONObject(grant.toString()).put("id",randomHex(16))))
        check(c.activeReward()==null)
        val next=randomHex(16)
        grant.put("id",next).put("until",87700)
        fun again()=deliver(reply().put("serverTime",87400))
        again()
        check(c.activeReward()==next)
        check(pref.edit().putLong("bonusDeadline",SystemClock.elapsedRealtime()).commit())
        check(c.extraMinutes()==0 && c.activeReward()==null)
        again()
        check(c.extraMinutes()==0 && c.activeReward()==null)
        grant.put("id",randomHex(16)).put("until",174100)
        deliver(reply().put("serverTime",173800))
        check(c.extraMinutes()==5)
        c.applyPolicy(policy.put("revision",2))
        check(c.activeReward()==null && c.extraMinutes()==0)
        rule.put("enabled",false)
        policy.put("revision",3)
        grant.put("revision",3).put("id",randomHex(16)).put("until",260500)
        deliver(reply().put("serverTime",260200))
        check(c.extraMinutes()==0 && c.activeReward()==null)
    }

    @Test fun bindToPendingRequestAndLocalInterval() {
        val c=fixture()
        val pref=c.prefs()
        val p=JSONObject().put("revision",1).put("schema",1).put("numbers",JSONArray())
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59")
            .put("requests",JSONObject().put("schedule",JSONObject().put("enabled",true)
                .put("expires",30).put("minutes",5)))
            .put("breaks",JSONArray().put(JSONObject().put("days",JSONArray((1..7).toList()))
                .put("start","00:00").put("end","23:59")))
        check(runCatching { c.applyPolicy(JSONObject(p.toString()).put("localException","break:0")) }.isFailure)
        c.applyPolicy(p)
        val at=ZonedDateTime.parse("2026-12-21T10:00:00Z")
        val both=JSONObject(p.toString()).put("weekdayStart","11:00")
        check(c.scheduleTarget(both,at)==null)
        check(both.put("localException","early").schedulePause(at)=="Scheduled break until 23:59")
        check(both.put("localException","break:0").schedulePause(at)=="Available from 11:00")
        // A context with no endpoints can only create a local pending request.
        c.askForSchedule()
        val pending=requireNotNull(c.scheduleState())
        val saved=pref.getString("scheduleState",null)!!
        fun restore()=check(pref.edit().putString("scheduleState",saved).commit())
        val grant=JSONObject().put("id",pending.id).put("scope",pending.scope)
            .put("revision",1).put("minutes",5).put("until",1300)
        fun deliver(value:JSONObject=grant) {
            c.updateSchedule(JSONObject().put("serverTime",1000).put("scheduleGrant",value),
                SystemClock.elapsedRealtime())
        }
        for((key,value) in mapOf("id" to randomHex(16),"scope" to "early","revision" to 2,
                "minutes" to 6,"until" to 1301)) {
            restore()
            deliver(JSONObject(grant.toString()).put(key,value))
            check(c.scheduleState()==null)
            deliver()
            check(c.scheduleState()==null)
        }
        for((key,value) in mapOf("day" to "other","deadline" to 0,"boot" to -1)) {
            check(pref.edit().putString("scheduleState",JSONObject(saved).put(key,value).toString()).commit())
            deliver()
            check(c.scheduleState()==null)
        }
        restore()
        deliver()
        check(c.scheduleState()?.granted==true)
        c.updateSchedule(JSONObject(),SystemClock.elapsedRealtime())
        deliver()
        check(c.scheduleState()==null)
        restore()
        deliver()
        c.applyPolicy(p.put("revision",2))
        check(c.scheduleState()==null && !c.active())
    }
}
