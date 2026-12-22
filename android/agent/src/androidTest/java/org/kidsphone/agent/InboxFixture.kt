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
        check(c.prefs().getBoolean("fixture",false))
        if(op=="parentOff" || op=="resume") {
            check(c.policy().getString("texting")=="off" && c.smsPeriods().length()==0)
        } else check(c.policy().getJSONArray("numbers").getString(0)==first)
        when (op) {
            "homeUS","homeGB" -> {
                check(!c.active() && c.policy().getLong("revision")==3L)
                check(c.prefs().edit().putString("contactCountry",op.takeLast(2)).commit())
            }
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
            "receive", "off", "resume" -> {
                c.session(0)
                val revision=when(op) { "receive" -> 6; "off" -> 7; else -> 8 }
                check(c.policy().getInt("revision")==revision-1)
                val prior=c.smsPeriods()
                val numbers=if(op=="off") JSONArray() else JSONArray().put(first).put(second)
                val rule=JSONObject().put("enabled",true).put("minutes",5).put("expires",30)
                val policy=JSONObject().put("revision",revision).put("schema",1)
                    .put("texting",if(op=="resume")"approved" else op)
                    .put("numbers",numbers).put("requests",JSONObject().put("contact",rule))
                if(op=="off")policy.put("approvalPeriods",JSONObject())
                if(op=="resume")policy.put("approvalPeriods",JSONObject()
                    .put(first,(1L shl 51)+8).put(second,(1L shl 51)+9))
                c.applyPolicy(policy)
                if(op!="resume") {
                    // Even stale contact-request settings must not enable a temporary grant.
                    runCatching { c.askForContact("+1"+"2025550102") }
                    check(c.contactState()==null)
                }
                val current=c.smsPeriods()
                when(op) {
                    "receive" -> for(n in listOf(first,second))check(prior.getLong(n)==current.getLong(n))
                    "off" -> check(current.length()==0)
                    else -> check(current.getLong(first)==(1L shl 51)+8 && current.getLong(second)==(1L shl 51)+9)
                }
            }
            "parentOff" -> {
                c.session(1)
                check(c.active())
            }
            "expired" -> assertFalse(c.active())
            else -> error("Unknown step")
        }
    }
}
