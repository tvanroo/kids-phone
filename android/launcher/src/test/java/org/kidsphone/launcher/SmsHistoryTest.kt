package org.kidsphone.launcher

import org.junit.Assert.*
import org.junit.Test

class SmsHistoryTest {
    private fun key(id:Long=1L, date:Long=5000L, address:String="demo",
                    canonical:String="approved", body:String="hello", outgoing:Boolean=false) =
        smsFingerprint(id,date,address,canonical,body,outgoing)

    @Test fun reusedRowCannotInheritGrant() {
        val binding="5/"+key()
        assertTrue(matchesGrant(binding,5,key()))
        for (other in listOf(key(id=2),key(date=5001),key(address="alias"),
            key(canonical="other"),key(body="edited"),key(outgoing=true))) {
            assertFalse(matchesGrant(binding,5,other))
        }
        assertNotEquals(key(address="a",canonical="bc"),key(address="ab",canonical="c"))
    }

    @Test fun missingLegacyOrStaleRecordsAreParentOnly() {
        assertFalse(matchesGrant(null,5,key()))
        assertFalse(matchesGrant("5",5,key()))
        assertFalse(matchesGrant("0/"+key(),0,key()))
        assertFalse(matchesGrant("5/"+key(),6,key()))
    }

    @Test fun sentRequiresSuccessOfEveryUniquePart() {
        val start=Submission(setOf(0,1,2))
        assertEquals(start,start.result(3,true))
        val partial=start.result(2,true).result(0,true)
        assertEquals(SendState.PENDING,partial.state)
        assertEquals(partial,partial.result(2,true))
        val sent=partial.result(1,true)
        assertEquals(SendState.SENT,sent.state)
        assertEquals(sent,sent.result(0,false))
    }

    @Test fun partialFailureIsTerminal() {
        val failure=Submission(setOf(0,1,2)).result(1,true).result(0,false)
        assertEquals(SendState.FAILED,failure.state)
        assertEquals(failure,failure.result(2,true))
    }
}
