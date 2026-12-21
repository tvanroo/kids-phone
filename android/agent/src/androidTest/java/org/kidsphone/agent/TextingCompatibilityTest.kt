package org.kidsphone.agent

import android.content.ContextWrapper
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

// Run three times on an unpaired emulator, replacing the launcher between runs.
class TextingCompatibilityTest {
    @Test fun receiveAcrossLauncherReplacement() {
        val phase=InstrumentationRegistry.getArguments().getString("textingPhase")
        assumeTrue(phase!=null)
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk") && !target.owner() && !target.prefs().contains("hosts"))
        val c=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String, mode:Int)=
                target.getSharedPreferences("fixture-text-$name",mode)
        }
        val number="+1"+"2025550100"
        val period=(1L shl 51)+42
        fun policy(show:Boolean)=JSONObject().put("schema",1).put("revision",1)
            .put("texting","receive")
            .put("numbers",if(show) JSONArray().put(number) else JSONArray())
            .put("approvalPeriods",if(show) JSONObject().put(number,period) else JSONObject())
        when(phase) {
            "legacy" -> {
                assertFalse(c.supportsTextingModes())
                check(c.prefs().edit().clear().commit())
                c.applyPolicy(policy(false))
                assertTrue(runCatching { c.applyPolicy(policy(true)) }.isFailure)
            }
            "current" -> {
                assertTrue(c.supportsTextingModes())
                assertEquals(policy(false).toString(),c.policy().toString())
                assertTrue(runCatching { c.applyPolicy(policy(true).put("offlineMinutes",60)) }.isFailure)
                c.applyPolicy(policy(true))
                assertEquals(period,c.smsPeriods().getLong(number))
                val changed=policy(true).put("approvalPeriods",JSONObject().put(number,period+1))
                assertTrue(runCatching { c.applyPolicy(changed) }.isFailure)
                assertTrue(runCatching { c.applyPolicy(policy(false)) }.isFailure)
                return
            }
            "rollback" -> {
                assertFalse(c.supportsTextingModes())
                assertEquals(policy(true).toString(),c.policy().toString())
                assertEquals(0,c.smsPeriods().length())
                c.applyPolicy(policy(false))
            }
            else -> error("Unknown launcher phase")
        }
        assertEquals(0,c.smsPeriods().length())
    }
}
