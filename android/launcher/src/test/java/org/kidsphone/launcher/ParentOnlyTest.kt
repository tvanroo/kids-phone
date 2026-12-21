package org.kidsphone.launcher

import org.junit.Test
import org.junit.Assert.*
import org.kidsphone.knownParentOnly

class ParentOnlyTest {
    @Test fun protectedPackages() {
        for(pkg in listOf("com.android.settings","com.android.chrome","com.android.vending",
            "com.android.contacts","com.google.android.contacts","com.samsung.android.app.contacts",
            "com.android.calendar","com.google.android.calendar","com.samsung.android.calendar",
            "com.google.android.gm","io.homeassistant.companion.android",
            "io.homeassistant.companion.android.minimal","com.samsung.android.email.provider"))
            assertTrue(pkg,knownParentOnly(pkg))
        for(pkg in listOf("com.apple.android.music","org.example.reader","com.google.android.dialer"))
            assertFalse(pkg,knownParentOnly(pkg))
    }
}
