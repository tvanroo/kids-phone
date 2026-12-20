package org.kidsphone

import org.junit.Assert.*
import org.junit.Test

class ScreenTimeTest {
    @Test fun ignoreLockedPlaybackAndLatePause() {
        val events=sequenceOf(UseEvent(0,Use.RESUME,"music"), UseEvent(300000,Use.SCREEN_OFF),
            UseEvent(301000,Use.LOCK),UseEvent(1800000,Use.SCREEN_ON),
            UseEvent(2100000,Use.UNLOCK),UseEvent(2100000,Use.RESUME,"reader"),
            UseEvent(2100100,Use.PAUSE,"music"))
        val totals=foregroundMillis(0,2160000,setOf("music","reader"),events)
        assertEquals(mapOf("music" to 300000L,"reader" to 60000L),totals)
    }

    @Test fun midnightAndRestart() {
        val events=sequenceOf(UseEvent(10,Use.RESUME,"music"),UseEvent(150,Use.RESTART),
            UseEvent(160,Use.RESUME,"dialer"),UseEvent(200,Use.RESUME,"music"))
        assertEquals(mapOf("music" to 60L),foregroundMillis(100,210,setOf("music"),events))
    }

    @Test fun schoolRequiresReliableLocation() {
        assertTrue(insideZone(80.0,10.0,100.0,0,30))
        assertFalse(insideZone(95.0,10.0,100.0,0,30))
        assertFalse(insideZone(10.0,2.0,100.0,1800001,30))
        assertFalse(insideZone(Double.NaN,2.0,100.0,0,30))
    }
}
