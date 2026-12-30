// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw
import org.junit.Assert.*
import org.junit.Test
class FreshAutoBudgetTest {
    @Test fun budgetsLargestAdvertisedAndActualCompanion(){
        assertEquals(4080L*3072*4+4032L*3024*4+64L*1024*1024,
            freshAutoReserveBytes(listOf(2000 to 1500,4080 to 3072),4032 to 3024))
    }
    @Test fun unknownMalformedOrLargeNormalReadoutRefused(){
        assertNull(freshAutoReserveBytes(emptyList(),4000 to 3000))
        assertNull(freshAutoReserveBytes(listOf(4000 to 3000),null))
        assertNull(freshAutoReserveBytes(listOf(4000 to 3000,8000 to 6000),4000 to 3000))
        assertNull(freshAutoReserveBytes(listOf(4000 to 3000),8000 to 6000))
        assertNull(freshAutoReserveBytes(listOf(-1 to 3000),4000 to 3000))
    }
}
