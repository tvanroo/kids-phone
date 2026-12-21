package org.kidsphone.agent

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
import java.security.SecureRandom

class OfflineTest {
    @Test fun recoveryAndApproval() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk"))
        check(!c.prefs().contains("hosts"))
        check(c.prefs().all.isEmpty() || c.prefs().getBoolean("fixture",false))
        check(c.prefs().edit().clear().putBoolean("fixture",true).commit())
        val proof=randomHex(32)
        val sealed=DeviceProof.seal("demo",proof)
        assertTrue(proof==DeviceProof.open("demo",sealed))
        assertTrue(runCatching { DeviceProof.open("different",sealed) }.isFailure)
        val pin=SecureRandom().nextInt(90000000).plus(10000000).toString()
        val number="+1"+"2025550100"
        fun change(rev:Int,approved:Boolean) {
            c.applyPolicy(JSONObject().put("schema",1).put("revision",rev)
                .put("numbers",if(approved) JSONArray().put(number) else JSONArray()))
        }
        c.preparePin(pin,pin).finish()
        assertFalse(c.active())
        change(1,true)
        change(2,false)
        change(3,true)
        assertTrue(runCatching { change(1,false) }.isFailure)
        assertEquals(3,JSONObject(c.prefs().getString("periods","{}")!!).getInt(number))
        val wrong=if(pin.first()=='1') "2"+pin.drop(1) else "1"+pin.drop(1)
        assertTrue(c.preparePin(wrong,"").finish()=="Access denied")
        check(c.prefs().edit().putLong("retry",0).commit())
        assertTrue(c.preparePin(pin,"").finish()=="Try again later")
        assertFalse(c.active())
        android.os.SystemClock.sleep(2100)
        c.preparePin(pin,"").finish()
        assertTrue(c.active())
        c.session(0)
        assertFalse(c.active())
    }
}
