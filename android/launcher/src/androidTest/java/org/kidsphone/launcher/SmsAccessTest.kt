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
        check(phase in listOf("child","withdrawn","parent","approved","receive","off","parentOff","resume"))
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk"))
        val first="+1"+"2025550100"
        val second="+1"+"2025550101"
        fun allowed(number:String,text:String="Demo")=runCatching {
            c.authorizeSms(number,text).first
        }.getOrNull()
        val parent=phase=="parent" || phase=="parentOff"
        val blocked=phase in listOf("withdrawn","receive","off")
        val state=c.snapshot()
        check(state.parent==parent)
        if(parent) {
            check(state.parentStart>0 && state.parentDeadline>android.os.SystemClock.elapsedRealtime())
            check(state.sameMessageAccess(c.snapshot()))
            check(c.authorizeSms(second,"Demo",state).first==second)
            for(stale in listOf(state.copy(parentStart=state.parentStart-1),
                state.copy(parentDeadline=state.parentDeadline-1))) {
                check(!stale.sameMessageAccess(state))
                check(c.messages(stale).isEmpty())
                check(runCatching { c.authorizeSms(second,"Demo",stale) }.isFailure)
            }
        } else check(state.parentStart==0L && state.parentDeadline==0L)
        check(c.hasSmsRole()==(phase!="withdrawn"))
        check(allowed(first)==if(blocked)null else first)
        check(allowed(second)==if(parent || phase=="approved" || phase=="resume")second else null)
        val third="+1"+"2025550102"
        check(allowed(third)==if(parent)third else null)
        when(phase) {
            "receive" -> {
                check(state.settings.getString("texting")=="receive")
                check(state.periods.has(first) && state.periods.has(second))
                check(c.messages().isNotEmpty())
            }
            "off" -> {
                check(state.settings.getString("texting")=="off")
                check(c.messages().isEmpty())
            }
            "parentOff" -> {
                check(state.settings.getString("texting")=="off")
                check(c.messages().isNotEmpty())
            }
            "resume" -> {
                check(state.settings.getString("texting")=="approved")
                check(c.messages().isEmpty())
            }
        }
        check(allowed("$first,$second")==null)
        check(allowed(first," ")==null && allowed(first,"x".repeat(1001))==null)
        if(phase=="withdrawn")check(runCatching { c.messages() }.isFailure)
    }
}
