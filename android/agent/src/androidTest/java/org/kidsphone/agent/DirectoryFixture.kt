package org.kidsphone.agent

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in synthetic policy on a disposable unpaired emulator after OfflineTest. */
class DirectoryFixture {
    @Test fun stage(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("directoryTest")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk") && !c.prefs().contains("hosts"))
        check(c.prefs().getBoolean("fixture",false) && !c.active())
        val a="+1"+"2025550100"
        val b="+1"+"2025550101"
        val pending="+1"+"2025550102"
        val policy=JSONObject("""{"schema":1,"numbers":[],"approvalPeriods":{},"textPlan":{
            "periods":{"$a":2251799813685251,"$b":2251799813685252},
            "members":{"$a":["Parents"],"$b":["Friends"]},
            "rules":[{"name":"Test","zone":"","days":"daily","start":"","end":"",
            "send":{"groups":["Parents"],"numbers":[]},"receive":{"groups":["Friends"],"numbers":[]}}]}}""")
        policy.put("revision",c.policy().getLong("revision")+1)
        val directory=JSONArray("""[{"name":"First","number":"$a","address":"Sample Street"},
             {"name":"Second","number":"$b","address":"Example Way"},
             {"name":"Waiting","number":"$pending","address":"","pending":true}]""")
        val response=JSONObject().put("addressBook",directory)
        val selection=InstrumentationRegistry.getArguments().getString("contacts")
        val friendsOnly=selection=="friends"
        val parentsOnly=selection=="parents"
        if(friendsOnly || parentsOnly){
            val group=if(friendsOnly)"Friends" else "Parents"
            policy.put("apps",JSONObject())
            response.put("studio",JSONObject("""{"version":1,"periods":[],
                "rows":{"everyday":{"contacts":"selected"}},
                "policies":{"contacts":{"selected":["$group"]},"required":{},"optional":{},"background":{}},
                "tags":{"$a":["Parents"],"$b":["Friends"]}}"""))
        }
        c.applyPolicy(policy,response=response)
        check(c.smsPeriods().length()==0)
        check(c.textAccess(c.policy()).getJSONObject("send").has(a)==!friendsOnly)
    }
}
