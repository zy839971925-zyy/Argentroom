/* Argentroom — read-only version labels and compatibility. GPL-3.0-or-later. */
package com.argentroom.app

import com.argentroom.app.library.VersionReceipt
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class VersionReceiptTest {
    @Test fun savedRecipeFieldsAreReadWithoutInventingOrChangingValues() {
        val json="""{"filmProfile":"cinestill_800t","printProfile":"kodak_2383","camera":{"exposureCompensationEv":0.75,"filmEdge":{"active":true,"format":"120_645"}},"grade":{"displayLook":"filmic.lc_standard.219e3035"},"input":{"crop":true},"masks":{"schema":"org.argentroom.mask-set","version":2,"adjustments":[{},{}]},"output":{"scanFilm":false,"digitalIntermediate":true}}"""
        val info=VersionReceipt.parse(json)
        assertEquals("cinestill_800t",info.filmId)
        assertEquals("kodak_2383",info.printId)
        assertEquals("filmic.lc_standard.219e3035",info.displayLook)
        assertEquals(.75,info.filmExposureEv!!,0.0)
        assertEquals("120_645",info.filmEdge)
        assertTrue(info.cropped);assertEquals(2,info.masks)
        assertFalse(info.directScan);assertTrue(info.digitalIntermediate)
        assertEquals(2,JSONObject(json).getJSONObject("masks").getJSONArray("adjustments").length())
    }
    @Test fun missingMalformedAndLegacyFieldsRemainSafe() {
        assertEquals(VersionReceipt(),VersionReceipt.parse("not json"))
        assertEquals(VersionReceipt(),VersionReceipt.parse("{}"))
        assertEquals(1,VersionReceipt.parse("""{"masks":[{}]}""").masks)
        assertEquals(0,VersionReceipt.parse("""{"masks":{"schema":"unrecognized","adjustments":[{}]}}""").masks)
        assertNull(VersionReceipt.parse("""{"camera":{"filmEdge":{"active":false,"format":"135"}}}""").filmEdge)
    }
}
