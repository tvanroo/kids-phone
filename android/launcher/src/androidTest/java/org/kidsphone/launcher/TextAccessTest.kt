package org.kidsphone.launcher

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TextAccessTest {
    @Test fun receiveOnlyCannotSendAndOldDraftExpires(){
        val policy=JSONObject("""{"localTextAccess":{"send":{"a":12},"receive":{"b":13}}}""")
        val view=Snapshot(settings=policy)
        assertFalse(view.allows("b"))
        assertTrue(view.allows("a"))
        assertEquals(0L,view.grant("a",false))
        assertEquals(13L,view.grant("b",false))
        assertFalse(view.sameMessageAccess(Snapshot()))
        assertTrue(Snapshot(parent=true,settings=policy).allows("c"))
    }

    @Test fun audienceChangeExpiresDraftEvenWithOlderAgentGrants(){
        val original=JSONObject("""{"localTextAccess":{"send":{"a":12,"b":13},"receive":{"a":12,"b":13}}}""")
        val restricted=JSONObject(original.toString()).put("contactAudience",JSONObject().put("a",true))
        val view=Snapshot(settings=restricted)
        assertFalse(view.allows("b"))
        assertEquals(0L,view.grant("b",false))
        assertEquals(12L,view.grant("a",false))
        assertTrue(view.allows("a"))
        assertFalse(view.sameMessageAccess(Snapshot(settings=original)))
        assertTrue(Snapshot(parent=true,settings=restricted).allows("b"))
        val fallback=Snapshot(settings=JSONObject().put("contactAudience",JSONObject()),periods=JSONObject().put("b",13))
        assertFalse(fallback.allows("b"))
    }
}
