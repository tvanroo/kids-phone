package org.kidsphone.launcher

import org.junit.Test
import org.junit.Assert.*
import org.kidsphone.isAppStore
import org.kidsphone.knownParentOnly

class ParentOnlyTest {
    @Test fun protectedPackages() {
        for(pkg in listOf("android","com.android.settings","com.android.systemui",
            "com.android.permissioncontroller","com.google.android.permissioncontroller",
            "com.android.packageinstaller","com.google.android.packageinstaller",
            "org.kidsphone.agent","org.kidsphone.launcher",
            "io.homeassistant.companion.android","io.homeassistant.companion.android.minimal"))
            assertTrue(pkg,knownParentOnly(pkg))
        for(pkg in listOf("com.android.vending","com.sec.android.app.samsungapps",
            "com.amazon.venezia","com.huawei.appmarket","com.xiaomi.mipicks","org.fdroid.fdroid")) {
            assertTrue(pkg,isAppStore(pkg))
            assertTrue(pkg,knownParentOnly(pkg))
        }
        for(pkg in listOf("com.google.android.apps.messaging","com.android.contacts",
            "com.google.android.contacts","com.samsung.android.app.contacts",
            "com.android.calendar","com.google.android.calendar","com.samsung.android.calendar",
            "com.android.chrome","com.sec.android.app.sbrowser","com.google.android.gm",
            "com.samsung.android.email.provider","com.apple.android.music",
            "org.example.reader","com.google.android.dialer"))
            assertFalse(pkg,knownParentOnly(pkg))
    }
}
