package org.kidsphone.launcher

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Check the launcher's real submission gate without recording a row or contacting a carrier. */
class SmsAccessTest {
    @Test fun recipientRules() {
        val phase=InstrumentationRegistry.getArguments().getString("smsPhase")
        assumeTrue(phase!=null)
        check(phase in listOf("child","withdrawn","parent","approved"))
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk"))
        val first="+1"+"2025550100"
        val second="+1"+"2025550101"
        fun allowed(number:String,text:String="Demo")=runCatching {
            c.authorizeSms(number,text).first
        }.getOrNull()
        check(c.snapshot().parent==(phase=="parent"))
        check(c.hasSmsRole()==(phase!="withdrawn"))
        check(allowed(first)==if(phase=="withdrawn")null else first)
        check(allowed(second)==if(phase=="parent" || phase=="approved")second else null)
        check(allowed("$first,$second")==null)
        check(allowed(first," ")==null && allowed(first,"x".repeat(1001))==null)
        if(phase=="withdrawn")check(runCatching { c.messages() }.isFailure)
    }
}
