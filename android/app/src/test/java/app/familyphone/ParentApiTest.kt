package app.familyphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentApiTest {
    @Test
    fun diffNewRequestIdsReturnsOnlyUnseen() {
        val fresh = diffNewRequestIds(
            currentPendingIds = setOf("a", "b", "c"),
            previouslyNotifiedIds = setOf("a", "old"),
        )
        assertEquals(setOf("b", "c"), fresh)
    }

    @Test
    fun formatRequestTitleAndSubtitleCoverAllKinds() {
        val appItem = PendingRequestItem(
            id = "req1",
            child = "Olive",
            device = "012345abcdef",
            kind = "app",
            state = "pending",
            until = 2000L,
            minutes = 15,
            pkg = "org.example.cardbox",
        )
        assertEquals("Olive asks to open CardBox", formatRequestTitle(appItem, mapOf("org.example.cardbox" to "CardBox")))
        assertEquals("Phone abcdef · Up to 15 min · 2m left", formatRequestSubtitle(appItem, nowEpochSec = 1880L))

        val unlockItem = PendingRequestItem(
            id = "req2",
            child = "Sam",
            device = "999999112233",
            kind = "unlock",
            state = "pending",
            until = 1045L,
        )
        assertEquals("Sam wants parent mode", formatRequestTitle(unlockItem))
        assertEquals("Phone 112233 · 45s left", formatRequestSubtitle(unlockItem, nowEpochSec = 1000L))
    }

    @Test
    fun formatPlanHeadlineMatchesTrialMonthlyAnnual() {
        assertTrue(formatPlanHeadline("trial", "trial", 1800000000L, false, true).contains("14-day free trial"))
        assertTrue(formatPlanHeadline("purchase", "monthly", 1800000000L, true, true).contains("\$2.99/mo"))
        assertTrue(formatPlanHeadline("purchase", "annual", 1800000000L, true, true).contains("\$19.99/yr"))
        assertTrue(formatPlanHeadline("purchase", "monthly", 1800000000L, false, false).contains("Plan ended"))
    }
}
