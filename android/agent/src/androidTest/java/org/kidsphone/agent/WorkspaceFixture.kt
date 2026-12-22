package org.kidsphone.agent

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

class WorkspaceFixture {
    @Test fun calendarPolicy(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("calendarWrite")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") && c.prefs().all.isEmpty())
        val policy=org.json.JSONObject("""{"schema":1,"revision":1,"apps":{},"numbers":[]}""")
        val response=org.json.JSONObject("""{"studio":{"version":1,"periods":[],
            "rows":{"everyday":{"calendars":"family"}},
            "policies":{"required":{},"background":{},"optional":{},
            "calendars":{"family":{"Demo":["write",false],"Reference":["read",false]}}}}}""")
        c.applyPolicy(policy,response=response)
    }

    @Test fun legacyPolicy(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("workspaceTest")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") && c.prefs().all.isEmpty())
        c.applyPolicy(org.json.JSONObject("""{"schema":1,"revision":1,"apps":{},"numbers":[]}"""))
    }
}
