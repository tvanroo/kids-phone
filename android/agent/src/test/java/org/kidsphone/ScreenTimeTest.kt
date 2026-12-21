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

    @Test fun parentTimeSpansMidnightAndAppSwitches() {
        val events=sequenceOf(UseEvent(0,Use.RESUME,"music"), UseEvent(150,Use.RESUME,"reader"),
            UseEvent(200,Use.SCREEN_OFF),UseEvent(240,Use.SCREEN_ON),UseEvent(280,Use.RESUME,"music"))
        val windows=longArrayOf(50,120,140,170,190,250,270,300)
        val totals=foregroundMillis(100,320,setOf("music","reader"),events,windows)
        assertEquals(mapOf("music" to 40L,"reader" to 40L),totals)
    }

    @Test fun manualReturnAndNaturalExpiry() {
        val first=parentWindows(longArrayOf(),100,1,300,1000)
        assertArrayEquals(longArrayOf(1100,1300),first)
        val later=parentWindows(first,500,1,90000,1000)
        assertArrayEquals(longArrayOf(1100,1300,1500,61500),later)
        assertArrayEquals(later,parentWindows(later,90000,0,100000,1000))
        assertArrayEquals(longArrayOf(),parentWindows(later,90000,0,200000000,1000))
    }

    @Test fun invalidOrOverlappingIntervalsCannotGrantBonusTime() {
        for(invalid in listOf(longArrayOf(1),longArrayOf(2,1),longArrayOf(1,3,2,4),longArrayOf(1,5000)))
            assertTrue(parentWindows(invalid,0,0,500,1000).isEmpty())
        assertTrue(parentWindows(longArrayOf(),800,1,500,1000).isEmpty())
    }

    @Test fun rebootKeepsClosedTimeOnly() {
        val history=longArrayOf(1050,1200)
        fun restore(wall:Long,closed:Boolean)=priorBootWindows(history,300,1,1000,wall,500,closed)
        assertArrayEquals(history,restore(90000,false))
        assertArrayEquals(history,restore(5000,true))
        assertArrayEquals(longArrayOf(1050,1200,1300,61300),restore(90000,true))
        assertTrue(restore(1700,true).isEmpty())
        assertTrue(restore(200000000,true).isEmpty())
        assertTrue(priorBootWindows(longArrayOf(1050,1400),300,1,1000,90000,500,true).isEmpty())
    }

    @Test fun rebootDoesNotRestoreOrDoubleChargeSpentTime() {
        for(full in listOf(3000L,5000L,13000L))
            assertEquals(13000L,measuredUsage(full,3000,10000,10000))
        assertEquals(15000L,measuredUsage(15000,3000,10000,10000))
        assertEquals(14000L,measuredUsage(3000,3000,10000,14000))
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

    @Test fun bonusOnlyExtendsSharedTime() {
        val start=java.time.LocalTime.of(8,0)
        val end=java.time.LocalTime.of(16,0)
        val rule=Budget(60,20,start,end)
        assertEquals(300L,rule.remaining(start,3600L,0L,5))
        assertEquals(0L,rule.remaining(start,3600L,1200L,5))
        assertEquals(0L,rule.remaining(end,3600L,0L,5))
        assertEquals(0L,rule.remaining(start,3600L,0L,5,school=true))
    }
}
