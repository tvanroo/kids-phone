package org.kidsphone.launcher

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

class DirectoryAccessTest {
    @Test fun verifyProvider(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("directoryTest")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk"))
        val state=c.snapshot()
        val a="+1"+"2025550100"
        val b="+1"+"2025550101"
        check(!state.parent && state.settings.getBoolean("localDirectory"))
        check(state.settings.getJSONObject("localNames").length()==2)
        check(state.periods.length()==0 && state.grant(a,false)==0L && state.grant(b,false)>0L)
        check(c.authorizeSms(a,"Example",state).first==a)
        check(runCatching { c.authorizeSms(b,"Example",state) }.isFailure)
        check(!state.allows("+1"+"2025550102"))
    }
}
