package org.kidsphone.agent

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.kidsphone.visible

class ApprovalHistoryTest {
    @Test fun offlineRevocationAndLegacyUpgrade() {
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        val run=randomHex(8)
        val c=object : ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int)=
                target.getSharedPreferences("history-$run-$name",mode)
        }
        val number="+1"+"2025550100"
        val first=(1L shl 51)+10L
        fun change(rev:Int, epoch:Long?=null) {
            val policy=JSONObject().put("schema",1).put("revision",rev)
                .put("numbers",JSONArray().put(number))
            if(epoch!=null)policy.put("approvalPeriods",JSONObject().put(number,epoch))
            c.applyPolicy(JSONObject(policy.toString()))
        }
        fun current()=JSONObject(c.prefs().getString("periods","{}")!!).getLong(number)
        change(1)
        change(2)
        assertEquals(1L,current())
        change(4)
        assertFalse(visible(false,1L,current()))
        change(5,first)
        assertFalse(visible(false,4L,current()))
        change(8,first)
        assertTrue(visible(false,first,current()))
        change(11,first+1)
        assertFalse(visible(false,first,current()))
        assertTrue(runCatching{change(12)}.isFailure)
        assertTrue(runCatching{change(12,0L)}.isFailure)
        assertEquals(first+1,current())
    }
}
