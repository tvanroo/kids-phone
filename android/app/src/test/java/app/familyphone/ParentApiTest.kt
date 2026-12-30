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
            child = "Sam",
            device = "012345abcdef",
            kind = "app",
            state = "pending",
            until = 2000L,
            minutes = 15,
            pkg = "org.example.cardbox",
        )
        assertEquals("Sam asks to open CardBox", formatRequestTitle(appItem, mapOf("org.example.cardbox" to "CardBox")))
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
            child = "Sam",
            device = "012345abcdef",
            kind = "quarantine",
            state = "pending",
            until = 5000L,
            pkg = "com.kiloo.subwaysurf",
            label = "Subway Surfers",
        )
        assertEquals("Sam downloaded Subway Surfers", formatRequestTitle(qItem))
        assertEquals(
            "Paused & hidden on Sam's Galaxy S22+ until you decide.",
            formatRequestSubtitle(qItem, nowEpochSec = 1000L, deviceNames = mapOf("012345abcdef" to "Sam's Galaxy S22+")),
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

    @Test
    fun buildPolicyEditorItemsDeduplicatesOemGhostsAndDisambiguatesInstalledCollisions() {
        // 1. Pre-pairing (empty installedMap): cross-OEM starter pairs collapse into 1 tile per app
        val (starterItems, starterSelected) = buildPolicyEditorItems(
            installedMap = emptyMap(),
            catalog = emptyMap(),
            existingApps = listOf(
                "com.google.android.GoogleCamera",
                "com.sec.android.app.camera",
                "com.google.android.calculator",
            ),
        )
        assertEquals(starterItems.map { it.label }.distinct().size, starterItems.size)
        assertEquals(1, starterItems.count { it.label == "Camera" })
        assertEquals(1, starterItems.count { it.label == "Calculator" })
        // Toggling/seeding any OEM alias pre-pairing activates the unified starter group
        assertTrue("com.sec.android.app.popupcalculator" in starterSelected)

        // 2. Paired Samsung Galaxy S22+ with uninstalled Google Camera ghost in existingApps
        //    AND two genuinely installed "Messages" apps (Google Messages + Samsung Messages)
        val samsungInstalled = linkedMapOf(
            "com.sec.android.app.camera" to "Camera",
            "com.sec.android.app.popupcalculator" to "Calculator",
            "com.sec.android.app.clockpackage" to "Clock",
            "com.google.android.apps.messaging" to "Messages",
            "com.samsung.android.messaging" to "Messages",
            "solutions.tvr.cardbox" to "CardBox",
        )
        val (pairedItems, pairedSelected) = buildPolicyEditorItems(
            installedMap = samsungInstalled,
            catalog = mapOf("com.google.android.GoogleCamera" to "Camera (Google)"),
            existingApps = listOf(
                "com.sec.android.app.popupcalculator",
                "com.google.android.GoogleCamera", // stale uninstalled ghost after parent unchecked Samsung Camera!
                "com.google.android.apps.messaging",
                "com.samsung.android.messaging",
            ),
        )
        val labels = pairedItems.map { it.label }
        assertEquals(listOf("Calculator", "Camera", "CardBox", "Clock", "Messages (Google)", "Messages (Samsung)"), labels)
        // Stale uninstalled com.google.android.GoogleCamera must be pruned so Camera stays unchecked
        assertEquals(
            setOf(
                "com.sec.android.app.popupcalculator",
                "com.google.android.apps.messaging",
                "com.samsung.android.messaging",
            ),
            pairedSelected,
        )

        // 3. Visible policy apps preserve both installed Messages apps with distinct disambiguated names
        val visible = resolveVisiblePolicyApps(
            installedMap = samsungInstalled,
            catalog = emptyMap(),
            rawPkgs = pairedSelected.toList(),
        )
        assertEquals(
            listOf(
                "com.sec.android.app.popupcalculator" to "Calculator",
                "com.google.android.apps.messaging" to "Messages (Google)",
                "com.samsung.android.messaging" to "Messages (Samsung)",
            ),
            visible,
        )
    }

    @Test
    fun schoolAlertHelpersDiffFormattingAndRouting() {
        val alert = SchoolAlertItem(
            id = "sa-abc123",
            child = "Noah",
            device = "dev1",
            state = "active",
            schoolLabel = "Lincoln High",
            triggeredAt = 1800000000L,
            lat = 47.6702,
            lon = -122.3421,
            distanceMeters = 966,
        )
        assertEquals("Noah is away from Lincoln High", formatSchoolAlertTitle(alert))
        assertEquals("0.6 mi away", formatSchoolAlertDistance(alert.distanceMeters))
        assertEquals("140 m away", formatSchoolAlertDistance(140))
        assertEquals(
            "Outside School Hours zone · 0.6 mi away · Tap to view live map",
            formatSchoolAlertSubtitle(alert),
        )
        assertEquals(setOf("sa-new"), diffNewSchoolAlertIds(setOf("sa-old", "sa-new"), setOf("sa-old")))

        assertEquals(1, ParentNotifications.TAB_MAP)
        assertEquals("focus_child", ParentNotifications.EXTRA_FOCUS_CHILD)
        assertEquals("alert_id", ParentNotifications.EXTRA_ALERT_ID)
        assertEquals("app.familyphone.ACTION_DISMISS_SCHOOL_ALERT", ParentNotifications.ACTION_DISMISS_SCHOOL_ALERT)

        val route = schoolAlertMapRoute(alert)
        assertEquals(1, route.tab)
        assertEquals("Noah", route.focusChild)
        assertEquals("sa-abc123", route.alertId)

        val nid = ParentNotifications.schoolAlertNotifId(alert.id)
        assertTrue(nid >= 20_000)
        assertEquals(nid, ParentNotifications.schoolAlertNotifId(alert.id))
    }
}
