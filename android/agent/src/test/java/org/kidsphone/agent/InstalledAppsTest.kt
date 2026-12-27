package org.kidsphone.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstalledAppsTest {
    private fun serializedSize(map: Map<String, String>): Int {
        val entries = map.entries.joinToString(",") { (k, v) -> "\"$k\":\"$v\"" }
        return "{$entries}".toByteArray(Charsets.UTF_8).size
    }

    @Test
    fun prioritizesUserInstalledAppsWhenTruncated() {
        val apps = listOf(
            InstalledApp("com.system.alpha", "Alpha System", userInstalled = false),
            InstalledApp("com.system.beta", "Beta System", userInstalled = false),
            InstalledApp("org.example.cardbox", "CardBox", userInstalled = true),
            InstalledApp("org.example.reader", "Reader", userInstalled = true),
        )
        val payload = buildInstalledAppsMap(apps, maxBytes = 80)
        assertTrue(payload.containsKey("org.example.cardbox"))
        assertTrue(payload.containsKey("org.example.reader"))
        assertFalse(payload.containsKey("com.system.alpha"))
        assertFalse(payload.containsKey("com.system.beta"))
        assertEquals("CardBox", payload["org.example.cardbox"])
    }

    @Test
    fun respectsMaxCountAndPreservesLabels() {
        val apps = (1..10).map {
            InstalledApp("org.example.app$it", "App $it", userInstalled = it % 2 == 0)
        }
        val payload = buildInstalledAppsMap(apps, maxBytes = 4096, maxCount = 3)
        assertEquals(3, payload.size)
        assertTrue(payload.containsKey("org.example.app2"))
        assertEquals("App 2", payload["org.example.app2"])
    }

    @Test
    fun respectsByteBudget() {
        val apps = (1..50).map {
            InstalledApp("org.example.longpackagename$it", "Long Friendly Label $it", userInstalled = true)
        }
        val payload = buildInstalledAppsMap(apps, maxBytes = 300)
        assertTrue(payload.isNotEmpty())
        assertTrue(serializedSize(payload) <= 300)
    }

    @Test
    fun returnsEmptyMapForZeroBudget() {
        val apps = listOf(InstalledApp("org.example.cardbox", "CardBox", userInstalled = true))
        assertTrue(buildInstalledAppsMap(apps, maxBytes = 0).isEmpty())
        assertTrue(buildInstalledAppsMap(apps, maxBytes = 100, maxCount = 0).isEmpty())
    }
}
