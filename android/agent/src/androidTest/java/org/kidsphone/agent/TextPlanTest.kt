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
        assertEquals("Everyday",resolveText(plan,morning){true}.getString("name"))
        assertEquals("School",resolveText(plan,morning.plusMinutes(1)){true}.getString("name"))
    }
}
