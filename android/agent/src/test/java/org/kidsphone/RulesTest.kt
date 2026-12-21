package org.kidsphone

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

class RulesTest {
    @Test fun childTextingModes() {
        assertEquals(TextingMode.APPROVED, TextingMode.fromWire(null))
        assertTrue(TextingMode.fromWire("approved").send)
        assertTrue(TextingMode.fromWire("receive").read)
        assertFalse(TextingMode.fromWire("receive").send)
        for (invalid in listOf("off","", "RECEIVE", true, 1, Any())) {
            assertFalse(TextingMode.fromWire(invalid).read)
            assertFalse(TextingMode.fromWire(invalid).send)
        }
    }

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

    @Test fun packageLimitsRespectSharedTimeAndExceptions() {
        val now=LocalTime.NOON
        val defaults=Budget(60,30,LocalTime.of(8,0),LocalTime.of(18,0))
        val limits=mapOf("org.example.music" to 5, "org.example.reader" to 0)
        val music=defaults.forPackage("org.example.music",limits)
        val reader=defaults.forPackage("org.example.reader",limits)
        assertEquals(1L,music.remaining(now,299,299,bonus=15))
        assertEquals(0L,music.remaining(now,300,300,bonus=15))
        assertEquals(0L,music.remaining(LocalTime.of(19,0),300,300,exception="late"))
        assertEquals(0L,reader.remaining(now,3600,2250))
        assertEquals(600L,reader.remaining(now,3600,2250,bonus=10))
        assertEquals(0L,reader.remaining(now,0,0,school=true))
        assertEquals(1800L,defaults.forPackage("org.example.other",limits).remaining(now,0,0))
        assertEquals(10L,defaults.copy(individual=0).forPackage("org.example.music",limits)
            .remaining(now,3590,10))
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
