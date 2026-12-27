package org.kidsphone.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemHomeTest {
    @Test fun excludesKidsPhoneFallbackDisabledAndNegativePriority() {
        val candidates = listOf(
            HomeCandidate("org.kidsphone.launcher", "org.kidsphone.launcher.Home", true, false, 0),
            HomeCandidate("com.android.settings", "com.android.settings.FallbackHome", true, true, 0),
            HomeCandidate("com.example.disabled", "com.example.disabled.Home", false, true, 10),
            HomeCandidate("com.example.negative", "com.example.negative.Home", true, true, -1000)
        )
        assertNull(selectSystemHome(candidates, "org.kidsphone.launcher"))
    }

    @Test fun prefersSystemAppThenHigherPriority() {
        val thirdParty = HomeCandidate("com.example.launcher", "com.example.launcher.Main", true, false, 5)
        val systemLow = HomeCandidate("com.sec.android.app.launcher", "com.sec.android.app.launcher.activities.LauncherActivity", true, true, 0)
        val systemHigh = HomeCandidate("com.google.android.apps.nexuslauncher", "com.google.android.apps.nexuslauncher.NexusLauncherActivity", true, true, 2)

        assertEquals(systemLow, selectSystemHome(listOf(thirdParty, systemLow), "org.kidsphone.launcher"))
        assertEquals(systemHigh, selectSystemHome(listOf(systemLow, systemHigh, thirdParty), "org.kidsphone.launcher"))
        assertEquals(thirdParty, selectSystemHome(listOf(thirdParty), "org.kidsphone.launcher"))
    }
}
