package org.kidsphone.launcher

import org.junit.Assert.*
import org.junit.Test

class SmsAddressTest {
    private val national="2025550100"
    private val explicit="+1"+national

    @Test fun explicitNumbersDoNotDependOnRadioOrHome(){
        assertEquals(explicit,SmsAddress.atReceipt(explicit,null,null,null))
        assertEquals(explicit,SmsAddress.atReceipt(explicit,"GB","us","de"))
        assertEquals(explicit,SmsAddress.forHistory(explicit,"FR"))
    }

    @Test fun nationalNumbersRequireAgreementAtReceipt(){
        assertEquals(explicit,SmsAddress.atReceipt(national,"US","us","us"))
        assertEquals("+44"+"2079460123",SmsAddress.atReceipt("02079460123","GB","gb","GB"))
        assertNull(SmsAddress.atReceipt(national,"GB","us","us"))
        assertNull(SmsAddress.atReceipt(national,"US","GB","us"))
        assertNull(SmsAddress.atReceipt(national,"US","us","GB"))
        assertNull(SmsAddress.atReceipt(national,null,"us","us"))
        assertNull(SmsAddress.atReceipt(national,"US",null,"us"))
        assertNull(SmsAddress.atReceipt(national,"US","us",""))
        assertEquals(explicit,SmsAddress.forHistory(national,"US"))
        assertNull(SmsAddress.forHistory(national,null))
    }

    @Test fun senderIsNotAFreeFormContactField(){
        for(raw in listOf("","BANK","911","5550100","00"+"442079460123","011"+"442079460123",
            "++1"+national,explicit+";1",explicit+"#","202-555-0100","1-800-FLOWERS","+44"+"02079460123")){
            assertNull(raw,SmsAddress.atReceipt(raw,"US","us","us"))
        }
    }
}
