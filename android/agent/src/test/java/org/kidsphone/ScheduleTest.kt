package org.kidsphone

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime
import java.time.ZonedDateTime

class ScheduleTest {
    private val start=LocalTime.of(16,0)
    private val end=LocalTime.of(16,30)
    private val pause=ScheduleBreak(setOf(1,3),start,end)

    @Test fun daysAndEndpoints() {
        val monday=ZonedDateTime.parse("2026-12-21T16:00:00Z")
        assertFalse(pause.includes(monday.minusNanos(1)))
        assertTrue(pause.includes(monday))
        assertFalse(pause.includes(monday.plusMinutes(30)))
        assertFalse(pause.includes(monday.plusDays(1)))
        assertTrue(pause.includes(monday.plusDays(2)))
        assertFalse(pause.includes(monday.plusDays(5)))
        assertEquals(250L,nextLocalCheckMillis(monday.minusNanos(250000000),listOf(start,end)))
        assertEquals(1800000L,nextLocalCheckMillis(monday,listOf(start,end)))
    }

    @Test fun exceptionCannotOverrideOtherLimits() {
        val b=Budget(10,5,start,end)
        val early=start.minusMinutes(1)
        assertEquals(300L,b.remaining(early,0,0,exception="early"))
        assertEquals(300L,b.remaining(end,0,0,exception="late"))
        assertEquals(0L,b.remaining(early,0,0,exception="late"))
        assertEquals(0L,b.remaining(end,0,0,exception="break:0"))
        assertEquals(0L,b.remaining(end,0,0,school=true,exception="late"))
        assertEquals(0L,b.remaining(end,600,0,exception="late"))
        assertEquals(0L,b.remaining(early,0,300,exception="early"))
    }

    @Test fun invalidIntervals() {
        for(days in listOf(emptySet(),setOf(0),setOf(2,8)))
            assertTrue(runCatching { ScheduleBreak(days,start,end) }.isFailure)
        assertTrue(runCatching { ScheduleBreak(setOf(1),end,start) }.isFailure)
        assertTrue(runCatching { ScheduleBreak(setOf(1),start,start) }.isFailure)
    }

    @Test fun midnightAndSpringGap() {
        val night=ZonedDateTime.parse("2026-03-07T23:59:58-08:00[America/Los_Angeles]")
        assertEquals(2000L,nextLocalCheckMillis(night,listOf(start)))
        val before=night.plusHours(2)
        assertEquals(2000L,nextLocalCheckMillis(before,listOf(LocalTime.of(2,30))))
        val rest=ScheduleBreak(setOf(7),LocalTime.of(2,30),LocalTime.of(3,30))
        assertFalse(rest.includes(before))
        assertTrue(rest.includes(before.plusSeconds(2)))
    }

    @Test fun repeatedHour() {
        val first=ZonedDateTime.parse("2026-11-01T01:30:00-07:00[America/Los_Angeles]")
        val rest=ScheduleBreak(setOf(7),LocalTime.of(1,30),LocalTime.of(1,45))
        assertTrue(rest.includes(first))
        assertFalse(rest.includes(first.plusMinutes(30)))
        assertTrue(rest.includes(first.plusHours(1)))
        assertEquals(1000L,nextLocalCheckMillis(first.plusMinutes(30).minusSeconds(1),listOf(rest.start)))
        assertEquals(1800000L,nextLocalCheckMillis(first.plusMinutes(30),listOf(rest.start)))
    }

    @Test fun pauseLabelsRespect12hAnd24hPreferences() {
        val afternoon = LocalTime.of(15, 0)
        val breakEnd = LocalTime.of(16, 30)
        val morning = LocalTime.of(7, 5)

        // Unset / 24h defaults to HH:mm so legacy fixtures remain compatible.
        assertEquals("15:00", formatPolicyClock(afternoon, null))
        assertEquals("15:00", formatPolicyClock(afternoon, ""))
        assertEquals("15:00", formatPolicyClock(afternoon, "24h"))
        assertEquals("16:30", formatPolicyClock(breakEnd, "24h"))
        assertEquals("07:05", formatPolicyClock(morning, "24h"))

        // 12h formats times with AM/PM.
        assertEquals("3:00 PM", formatPolicyClock(afternoon, "12h"))
        assertEquals("4:30 PM", formatPolicyClock(breakEnd, "12h"))
        assertEquals("7:05 AM", formatPolicyClock(morning, "12h"))
    }
}
