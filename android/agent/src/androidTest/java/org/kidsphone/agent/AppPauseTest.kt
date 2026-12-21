package org.kidsphone.agent

import android.content.ContextWrapper
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.kidsphone.permitsApp

class AppPauseTest {
    @Test fun boundedPause() {
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") || android.os.Build.FINGERPRINT.contains("generic"))
        val c=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int)=
                target.getSharedPreferences("pause-test-$name",mode)
        }
        check(c.prefs().edit().clear().commit())
        val app="org.example.reader"
        val ask="org.example.request"
        val p=JSONObject().put("revision",1).put("schema",1).put("numbers",JSONArray())
            .put("apps",JSONObject().put(app,"allow").put(ask,"ask").put("org.example.hidden","hide"))
            .put("requests",JSONObject().put("app",JSONObject().put("enabled",true)))
        val pause=JSONObject().put("id",randomHex(16)).put("package",app)
            .put("revision",1).put("minutes",1).put("until",1060)
        fun deliver(raw:JSONObject=pause) {
            c.applyPolicy(p,response=JSONObject().put("appPause",raw).put("serverTime",1000))
        }
        for(field in listOf("localPause","localPauseDeadline"))
            check(runCatching { c.applyPolicy(JSONObject(p.toString()).put(field,app)) }.isFailure)
        for((key,value) in listOf("id" to "bad","revision" to 2,"minutes" to "1","minutes" to 0,
            "minutes" to 61,"until" to 1000,"until" to 1061,"package" to "org.example.hidden",
            "package" to "org.example.other")) {
            check(runCatching { deliver(JSONObject(pause.toString()).put(key,value)) }.isFailure)
            check(!c.prefs().contains("policy"))
        }
        deliver()
        val first=requireNotNull(c.appPause())
        check(first.deadline-SystemClock.elapsedRealtime() in 1..60000)
        deliver()
        check(c.appPause()==first)
        val current=c.policy().put("localApp",ask)
        check(c.attachPause(current) in 1..60000 && !current.permitsApp(app) && current.permitsApp(ask))
        check(!c.policy().has("localPause"))
        c.applyPolicy(p)
        deliver()
        check(c.appPause()==null && c.attachPause(current)==Long.MAX_VALUE && current.permitsApp(app))
        deliver(pause.put("id",randomHex(16)).put("package","*"))
        c.attachPause(current)
        check(!current.permitsApp(app) && !current.permitsApp(ask))
        c.applyPolicy(p.put("revision",2))
        check(c.appPause()==null)
    }

    @Test fun rebootUsesRemainingWallTimeWithUpperBound() {
        val saved=JSONObject().put("boot",1).put("deadline",30000).put("wallUntil",60000).put("bound",20000)
        check(rebasedPauseDeadline(saved,1,1200,90000)==30000L)
        check(rebasedPauseDeadline(saved,2,1200,50000)==11200L)
        check(rebasedPauseDeadline(saved,2,1200,20000)==20000L)
        check(rebasedPauseDeadline(saved,2,1200,62000)==0L)
        check(rebasedPauseDeadline(saved.put("deadline",0L),2,1200,42000)==0L)
    }
}
