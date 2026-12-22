package org.kidsphone.agent

import org.kidsphone.ContactNumber
import org.junit.Assert.*
import org.junit.Test

class ContactNumberTest {
    @Test fun localAndExplicitNumbers() {
        val us="+1"+"2025550191"
        val uk="+44"+"2079460123"
        assertEquals(us,ContactNumber.normalize("(202) 555-0191","US"))
        assertEquals(uk,ContactNumber.normalize("020 7946 0123","GB"))
        assertEquals(uk,ContactNumber.normalize("00 44 20 7946 0123","US"))
        assertEquals(us,ContactNumber.normalize("+1 (202) 555-0191","GB"))
        assertEquals(us,ContactNumber.normalize(ContactNumber.display(us),null))
        assertNull(ContactNumber.normalize("2025550191",null))
        assertNull(ContactNumber.normalize("2025550191 ext 1","US"))
        assertNull(ContactNumber.normalize("123","US"))
    }

    @Test fun explicitCountryWinsAndTiesDoNotGuess() {
        val numbers=listOf("+1"+"2025550191","+44"+"2079460123")
        assertNull(ContactNumber.region(null,numbers))
        assertEquals("US",ContactNumber.region(null,numbers.take(1)))
        assertEquals("GB",ContactNumber.region("GB",numbers.take(1)))
    }
}
