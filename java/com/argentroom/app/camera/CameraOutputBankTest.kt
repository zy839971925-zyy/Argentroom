/* Argentroom — local capture recipe identity and boundaries. GPL-3.0-or-later. */
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

class CameraOutputBankTest {
    private val a = CameraOutputPreset(true,"120_645",leaks=1.8f,stamp=CameraStamp.BOTH,headroomEv=2f,frameSeed=9801)
    private val b = CameraOutputPreset()

    @Test fun namedRecipesRoundTripEverySettingButNotPerShutterSeed() {
        val one=CameraOutputBank.save(emptyList(),"  夜间 645  ",a,CameraPixelLimit.MAX)!!
        val two=CameraOutputBank.save(one,"Daily",b,CameraPixelLimit.MP12)!!
        assertEquals(2,two.size)
        assertEquals("夜间 645",two.first().name)
        assertEquals(a.copy(frameSeed=1),two.first().preset)
        assertTrue(two.first().matches(a,CameraPixelLimit.MAX))
        assertFalse(two.first().matches(a,CameraPixelLimit.MP24))
        assertEquals(two,CameraOutputBank.decode(CameraOutputBank.encode(two)))
        assertEquals(9801,a.frameSeed)
    }
    @Test fun duplicateNeedsExplicitReplaceAndCannotEraseOtherRecipes() {
        val one=CameraOutputBank.save(emptyList(),"Night",a,CameraPixelLimit.MP12)!!
        assertNull(CameraOutputBank.save(one,"night",b,CameraPixelLimit.MP24))
        val two=CameraOutputBank.save(one,"Day",b,CameraPixelLimit.MP12)!!
        val replaced=CameraOutputBank.save(two,"NIGHT",b,CameraPixelLimit.MP48,replace=true)!!
        assertEquals(listOf("NIGHT","Day"),replaced.map{it.name})
        assertEquals(CameraPixelLimit.MP48,replaced.first().pixelLimit)
        assertEquals(listOf(replaced.last()),CameraOutputBank.remove(replaced,"night"))
        assertEquals(two,CameraOutputBank.remove(two,"none"))
    }
    @Test fun limitsAndInvalidInputFailClosedWithoutChangingCurrentPreset() {
        var bank=emptyList<CameraSavedSetup>()
        repeat(CameraOutputBank.MAX_SETUPS) { i -> bank=CameraOutputBank.save(bank,"S$i",a,CameraPixelLimit.MP12)!! }
        assertNull(CameraOutputBank.save(bank,"extra",a,CameraPixelLimit.MP12))
        assertNotNull(CameraOutputBank.save(bank,"s0",b,CameraPixelLimit.MAX,replace=true))
        for (name in listOf("  ","a".repeat(41),"a\nb","a\u202e")) {
            assertNull(CameraOutputBank.save(emptyList(),name,a,CameraPixelLimit.MP12))
        }
        assertNull(CameraOutputBank.save(emptyList(),"invalid",a.copy(leaks=Float.NaN),CameraPixelLimit.MP12))
        assertTrue(CameraOutputBank.decode(null).isEmpty())
        assertTrue(CameraOutputBank.decode("{\"version\":2}").isEmpty())
        assertTrue(CameraOutputBank.decode("{\"version\":1,\"setups\":[{}]}").isEmpty())
        assertTrue(CameraOutputBank.decode("x".repeat(25000)).isEmpty())
    }
    @Test fun estimateNeverExceedsReportedContentOrRequestedCeiling() {
        assertNull(estimatedCapturePixelCeiling(0,CameraPixelLimit.MP12))
        assertEquals(8_000_000L,estimatedCapturePixelCeiling(8_000_000,CameraPixelLimit.MP12))
        assertEquals(12_000_000L,estimatedCapturePixelCeiling(50_000_000,CameraPixelLimit.MP12))
        assertEquals(24_000_000L,estimatedCapturePixelCeiling(50_000_000,CameraPixelLimit.MP24))
        assertEquals(50_000_000L,estimatedCapturePixelCeiling(50_000_000,CameraPixelLimit.MAX))
    }
}
