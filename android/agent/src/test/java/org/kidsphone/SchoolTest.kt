package org.kidsphone

import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class SchoolTest {
    private val monday=ZonedDateTime.parse("2026-01-05T08:00:00-08:00")
    private fun inClass(now:ZonedDateTime)=schoolWindow(now,LocalTime.of(8,0),LocalTime.of(15,0))

    @Test fun boundariesAreHalfOpen() {
        assertFalse(inClass(monday.minusSeconds(1)))
        assertTrue(inClass(monday))
        assertTrue(inClass(monday.plusHours(7).minusSeconds(1)))
        assertFalse(inClass(monday.plusHours(7)))
    }

    @Test fun weekendsUseOrdinarySchedule() {
        assertTrue(inClass(monday.plusDays(4)))
        assertFalse(inClass(monday.plusDays(5)))
        assertFalse(inClass(monday.plusDays(6)))
    }

    @Test fun fallbackPreservesUsage() {
        val budget=Budget(60,30,LocalTime.of(7,0),LocalTime.of(19,0))
        fun left(age:Long)=budget.remaining(monday.toLocalTime(),1200,900,
            school=inClass(monday) && insideZone(50.0,5.0,100.0,age,1))
        assertEquals(0L,left(60000))
        assertEquals(900L,left(60001))
        assertEquals(900L,left(-1))
    }
}
