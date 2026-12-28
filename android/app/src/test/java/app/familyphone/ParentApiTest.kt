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
        assertEquals(
            "Sam's Galaxy S22+ · 45s left",
            formatRequestSubtitle(unlockItem, nowEpochSec = 1000L, deviceNames = mapOf("999999112233" to "Sam's Galaxy S22+")),
        )

        val qItem = PendingRequestItem(
            id = "q1",
            child = "Olive",
            device = "012345abcdef",
            kind = "quarantine",
            state = "pending",
            until = 5000L,
            pkg = "com.kiloo.subwaysurf",
            label = "Subway Surfers",
        )
        assertEquals("Olive downloaded Subway Surfers", formatRequestTitle(qItem))
        assertEquals(
            "Paused & hidden on Olive's Galaxy S22+ until you decide.",
            formatRequestSubtitle(qItem, nowEpochSec = 1000L, deviceNames = mapOf("012345abcdef" to "Olive's Galaxy S22+")),
        )
    }

    @Test
    fun formatPlanHeadlineMatchesTrialMonthlyAnnual() {
        assertTrue(formatPlanHeadline("trial", "trial", 1800000000L, false, true).contains("14-day free trial"))
        assertTrue(formatPlanHeadline("purchase", "monthly", 1800000000L, true, true).contains("\$2.99/mo"))
        assertTrue(formatPlanHeadline("purchase", "annual", 1800000000L, true, true).contains("\$19.99/yr"))
        assertTrue(formatPlanHeadline("purchase", "monthly", 1800000000L, false, false).contains("Plan ended"))
    }

    @Test
    fun formatApiErrorMatchesAuthAndRateLimitCodes() {
        assertEquals(
            "Incorrect username, email, phone, or passphrase. Try again or tap Forgot passphrase.",
            formatApiError("login", 400),
        )
        assertEquals(
            "That username, email, or phone is already registered or invalid. Tap Sign in if you already have an account.",
            formatApiError("register", 400),
        )
        assertEquals(
            "Enter a valid username, email, or phone number to request a reset link.",
            formatApiError("requestRecovery", 400),
        )
        assertEquals(
            "Too many attempts. Please wait 5 minutes and try again.",
            formatApiError("login", 429),
        )
        assertEquals(
            "Access denied or session expired. Please sign in again.",
            formatApiError("read", 403),
        )
        assertEquals(
            "Could not complete request (HTTP 502). Please try again.",
            formatApiError("read", 502),
        )
    }
}
