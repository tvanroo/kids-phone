package org.kidsphone.agent

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue

/** Opt-in steps for an emulator with synthetic SMS only. */
class InboxFixture {
    @Test fun step() {
        val op = InstrumentationRegistry.getArguments().getString("demoStep")
        assumeTrue(op != null)
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk"))
        check(!c.prefs().contains("hosts"))
        val first = "+1"+"2025550100"
        val second = "+1"+"2025550101"
        check(c.policy().getJSONArray("numbers").getString(0)==first)
        when (op) {
            "parent" -> {
                val proof=randomHex(32)
                val encrypted=DeviceProof.seal("test",proof)
                assertTrue(DeviceProof.open("test",encrypted)==proof)
                assertTrue(runCatching { DeviceProof.open("other",encrypted) }.isFailure)
                c.session(1)
                assertTrue(c.active())
            }
            "temporary" -> {
                c.session(0)
                val rule=JSONObject().put("enabled",true).put("minutes",5).put("expires",30)
                c.applyPolicy(JSONObject().put("revision",4).put("schema",1).put("numbers",JSONArray().put(first))
                    .put("requests",JSONObject().put("contact",rule)))
                check(runCatching { c.askForContact(second+",") }.isFailure)
                c.askForContact(second)
                val state=requireNotNull(c.contactState())
                val saved=c.prefs().getString("contactState",null)!!
                val grant=JSONObject().put("id",state.id).put("number",second).put("minutes",5)
                    .put("revision",4).put("until",1300)
                fun deliver(value:JSONObject) {
                    c.updateContact(JSONObject().put("serverTime",1000).put("contactGrant",value),
                        android.os.SystemClock.elapsedRealtime())
                }
                for((key,value) in listOf("id" to randomHex(16),"number" to first,"revision" to 3,
                    "minutes" to 6,"until" to 1301)) {
                    deliver(JSONObject(grant.toString()).put(key,value))
                    check(!c.smsPeriods().has(second))
                    check(c.prefs().edit().putString("contactState",saved).commit())
                }
                deliver(grant)
                val deadline=requireNotNull(c.contactState()).deadline
                deliver(grant)
                check(requireNotNull(c.contactState()).deadline<=deadline)
                check(c.smsPeriods().getLong(second)>=(1L shl 52))
            }
            "endTemporary" -> {
                val saved=JSONObject(c.prefs().getString("contactState",null)!!)
                check(c.prefs().edit().putString("contactState",saved.put("deadline",0).toString()).commit())
                check(!c.smsPeriods().has(second))
            }
            "approve" -> {
                c.session(0)
                c.applyPolicy(JSONObject().put("revision",5).put("schema",1)
                    .put("numbers",JSONArray().put(first).put(second)))
            }
            "expired" -> assertFalse(c.active())
            else -> error("Unknown step")
        }
    }
}
