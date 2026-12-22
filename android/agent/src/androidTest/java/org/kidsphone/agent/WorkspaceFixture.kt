package org.kidsphone.agent

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

class WorkspaceFixture {
    @Test fun legacyPolicy(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("workspaceTest")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") && c.prefs().all.isEmpty())
        c.applyPolicy(org.json.JSONObject("""{"schema":1,"revision":1,"apps":{},"numbers":[]}"""))
    }
}
