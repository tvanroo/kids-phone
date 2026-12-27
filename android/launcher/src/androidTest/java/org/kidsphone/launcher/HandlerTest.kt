package org.kidsphone.launcher

import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.kidsphone.parentOnly
import org.kidsphone.defaultDialPad
import org.kidsphone.parentProbes

class HandlerTest {
    @Test fun phoneOpensAnEmptyDefaultDialPad(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val dialer=c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage
        org.junit.Assume.assumeTrue(dialer!=null)
        val intent=requireNotNull(c.defaultDialPad())
        assertEquals(Intent.ACTION_DIAL,intent.action)
        assertEquals(dialer,intent.`package`)
        assertTrue(intent.data==null || intent.dataString=="tel:")
        assertNull(intent.extras)
    }

    @Test fun onlyAppStoresAndSettingsAreProbed() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val browser=IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
        }
        assertFalse(parentProbes().any { browser.match(c.contentResolver,it,false,"test")>=0 })
        val market=IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("market")
        }
        assertTrue(parentProbes().any { market.match(c.contentResolver,it,false,"test")>=0 })
        val settings=c.packageManager.queryIntentActivities(Intent(Settings.ACTION_SETTINGS),0)
        assertTrue(settings.isNotEmpty())
        for(result in settings)assertTrue(c.parentOnly(result.activityInfo.packageName))
    }
}
