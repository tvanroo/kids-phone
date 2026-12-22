package org.kidsphone.agent

import java.time.ZonedDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TextPlanTest {
    @Test fun overnightBelongsToStartingDay(){
        val saturday=ZonedDateTime.parse("2026-01-03T01:00:00Z")
        assertTrue(matchesDay(saturday,"weekdays","22:00","02:00"))
        assertFalse(matchesDay(saturday,"weekends","22:00","02:00"))
        assertFalse(matchesDay(saturday.plusHours(1),"daily","22:00","02:00"))
        assertTrue(matchesDay(saturday,"6","01:00","12:00"))
    }

    @Test fun independentDirectionsAndOverrideExpiration(){
        val plan=JSONObject("""{
            "periods":{"a":11,"b":12,"c":13},
            "members":{"a":["Friends","Team"],"b":["Parents"],"unapproved":["Friends"]},
            "rules":[
              {"name":"School","zone":"campus","days":"weekdays","start":"08:00","end":"15:00",
               "send":{"groups":["Parents"],"numbers":["c"]},"receive":{"groups":["Team"],"numbers":[]}},
              {"name":"Quiet","zone":"","days":"daily","start":"09:00","end":"11:00",
               "send":{"groups":[],"numbers":[]},"receive":"all"},
              {"name":"Everyday","zone":"","days":"daily","start":"","end":"","send":"all","receive":"all"}
            ]}""")
        val morning=ZonedDateTime.parse("2026-01-05T10:00:00Z")
        val access=resolveText(plan,morning){true}
        assertEquals(setOf("b","c"),access.getJSONObject("send").keys().asSequence().toSet())
        assertEquals(setOf("a"),access.getJSONObject("receive").keys().asSequence().toSet())
        assertEquals("Quiet",resolveText(plan,morning){false}.getString("name"))
        plan.put("override",JSONObject().put("index",2).put("until",morning.toEpochSecond()+60))
        val original=plan.toString()
        val uncertain=resolveText(plan,morning){true}
        assertEquals(setOf("b","c"),uncertain.getJSONObject("send").keys().asSequence().toSet())
        assertEquals(setOf("a"),uncertain.getJSONObject("receive").keys().asSequence().toSet())
        assertEquals(original,plan.toString())
        assertEquals("Everyday",resolveText(plan,morning,state=OverrideState.MANUAL){true}.getString("name"))
        assertEquals("School",resolveText(plan,morning.plusMinutes(1),state=OverrideState.SCHEDULED){true}.getString("name"))
    }

    @Test fun timedOverrideUsesServerSecondsAndIntersectsWhenUncertain(){
        val target=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val c=object:android.content.ContextWrapper(target){
            override fun getSharedPreferences(name:String,mode:Int)=target.getSharedPreferences("timer-test-"+name,mode)
        }
        val policy=JSONObject("""{"schema":1,"revision":1,"numbers":[],"texting":"approved",
            "textPlan":{"periods":{"a":11,"b":12},"members":{},"override":{"until":1060,"index":0},
            "rules":[{"name":"Manual","days":"daily","zone":"unused","start":"","end":"",
                "send":"all","receive":{"numbers":["b"],"groups":[]}},
                {"name":"Everyday","days":"daily","zone":"","start":"","end":"",
                "send":{"numbers":["a"],"groups":[]},"receive":"all"}]}}""")
        fun access(send:Int,receive:Int){
            val result=c.textAccess(c.policy())
            assertEquals(send,result.getJSONObject("send").length())
            assertEquals(receive,result.getJSONObject("receive").length())
            assertEquals(11L,result.getJSONObject("send").getLong("a"))
            assertEquals(12L,result.getJSONObject("receive").getLong("b"))
        }
        fun sync(now:Long)=c.applyPolicy(policy,response=JSONObject().put("serverTime",now))
        check(c.prefs().edit().clear().commit())
        try {
            c.applyPolicy(policy)
            access(1,1)
            val cached=c.policy()
            val original=cached.toString()
            c.textAccess(cached)
            assertEquals(original,cached.toString())
            sync(1000)
            access(2,1)
            val timer="textOverrideTimer"
            fun record()=JSONObject(c.prefs().getString(timer,null)!!)
            val deadline=record().getLong("late")
            sync(990)
            assertEquals(deadline,record().getLong("late"))
            sync(1059)
            access(1,1)
            Thread.sleep(1100)
            access(1,2)
            sync(1000)
            access(1,2)
            sync(1060)
            access(1,2)
            policy.put("revision",2).getJSONObject("textPlan").remove("override")
            sync(1061)
            check(!c.prefs().contains(timer))
            access(1,2)
        } finally { check(c.prefs().edit().clear().commit()) }
    }

    @Test fun sharedContactsNarrowBothDirectionsWithoutChangingTheStoredPlan(){
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val policy=JSONObject("""{
            "texting":"approved","contactAudience":{"a":true,"b":true},
            "textPlan":{"periods":{"a":11,"b":12,"c":13},"members":{"a":["Team"],"c":["Team"]},
            "rules":[{"name":"Everyday","zone":"","days":"daily","start":"","end":"",
              "send":"all","receive":{"groups":["Team"],"numbers":[]}}]}}""")
        val original=policy.getJSONObject("textPlan").toString()
        val access=context.textAccess(policy)
        assertEquals(2,access.getJSONObject("send").length())
        assertEquals(12L,access.getJSONObject("send").getLong("b"))
        assertEquals(1,access.getJSONObject("receive").length())
        assertEquals(11L,access.getJSONObject("receive").getLong("a"))
        policy.put("contactAudience",JSONObject())
        val blocked=context.textAccess(policy)
        for(key in listOf("send","receive"))assertEquals(0,blocked.getJSONObject(key).length())
        assertEquals(original,policy.getJSONObject("textPlan").toString())
        policy.remove("contactAudience")
        assertEquals(13L,context.textAccess(policy).getJSONObject("receive").getLong("c"))
    }
}
