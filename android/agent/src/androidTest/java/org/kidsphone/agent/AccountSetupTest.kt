package org.kidsphone.agent

import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AccountSetupTest {
    @Test fun checkCapabilitiesAndSettingsRoutes() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk"))
        val report=c.accountChecks()
        assertTrue(report.has("google"))
        if (InstrumentationRegistry.getArguments().getString("relayTest")=="installed") {
            assertTrue(report.getBoolean("relay"))
            assertFalse(report.getBoolean("sms"))
            assertFalse(report.getBoolean("camera"))
        }
        assertTrue(report.keys().asSequence().all { report.get(it) is Boolean })
        assertFalse(report.has("email"))
        for(action in listOf("add","remove")){
            val intent=setupIntent(action)
            assertEquals("com.android.settings",intent.`package`)
            assertEquals(listOf("com.google"),intent.getStringArrayExtra(Settings.EXTRA_ACCOUNT_TYPES)?.toList())
            assertNotNull(intent.resolveActivity(c.packageManager))
        }
        assertTrue(runCatching { setupIntent("wipe") }.isFailure)
        assertTrue(runCatching { c.accountExchange(-1,null) }.isFailure)
    }
}
