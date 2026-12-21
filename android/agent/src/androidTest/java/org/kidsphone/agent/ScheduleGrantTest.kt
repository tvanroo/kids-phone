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
