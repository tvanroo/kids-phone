package org.kidsphone

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

class RulesTest {
    @Test fun approvalDoesNotExposeHistory() {
        val old = mapOf("family" to 1L, "removed" to 2L)
        val next = approvalPeriods(old, setOf("family","new"), 3L)
        assertTrue(visible(false,1,next.getValue("family")))
        assertFalse(visible(false,0,next.getValue("new")))
        assertFalse(visible(false,2,approvalPeriods(next,setOf("removed"),4L).getValue("removed")))
        assertTrue(visible(true,0,0))
        assertFalse(visible(false,0,0))
    }

    @Test fun parentExpiry() {
        assertTrue(parentActive(100,60099,1,2,2))
        assertFalse(parentActive(100,60100,1,2,2))
        assertFalse(parentActive(100,200,1,2,3))
        assertFalse(parentActive(100,99,1,2,2))
        assertFalse(parentActive(100,101,1,-1,-1))
    }

    @Test fun budgetBoundaries() {
        val start=LocalTime.of(8,0)
        val end=LocalTime.of(18,0)
        val b=Budget(60,30,start,end)
        assertEquals(0L,b.remaining(end,0,0))
        assertEquals(0L,b.remaining(start,0,0,school=true))
        assertEquals(60L,b.remaining(start,3540,10))
        assertEquals(1790L,b.remaining(start,0,10))
    }
}
