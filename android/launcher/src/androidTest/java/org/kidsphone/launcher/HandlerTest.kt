package org.kidsphone.launcher

import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.kidsphone.parentOnly
import org.kidsphone.parentProbes

class HandlerTest {
    @Test fun siteLinksAreNotGenericBrowsers() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val filter=IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
        }
        fun matches()=parentProbes().any { filter.match(c.contentResolver,it,false,"test")>=0 }
        assertTrue(matches())
        filter.addDataAuthority("music.example.org",null)
        assertFalse(matches())
        val settings=c.packageManager.queryIntentActivities(Intent(Settings.ACTION_SETTINGS),0)
        assertTrue(settings.isNotEmpty())
        for(result in settings)assertTrue(c.parentOnly(result.activityInfo.packageName))
    }
}
