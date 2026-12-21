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
}
