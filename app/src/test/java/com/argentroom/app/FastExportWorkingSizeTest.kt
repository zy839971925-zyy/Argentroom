/* Argentroom for Android. GPLv3. */
package com.argentroom.app

import com.argentroom.app.export.fastExportSampledEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.max

class FastExportWorkingSizeTest {
    private val wholeLimit = 32L * 1024 * 1024

    @Test fun portraitFiftyMegapixelUsesDifferentBoundedInputsForEachSelectedSize() {
        val sourceW = 6144
        val sourceH = 8192
        for (target in listOf(1024, 2048, 4096)) {
            val working = fastExportSampledEdge(sourceW, sourceH, target, true, wholeLimit, ::max)
            assertEquals(target, working)
            val sample = sourceH / checkNotNull(working)
            val pixels = (sourceW / sample).toLong() * (sourceH / sample)
            assertEquals(3L * target * target / 4, pixels)
        }
        // 3000 needs a codec sample above the cap; only the final writer shrinks it.
        assertEquals(4096, fastExportSampledEdge(sourceW, sourceH, 3000, true, wholeLimit, ::max))
        assertEquals(4096, fastExportSampledEdge(sourceH, sourceW, 4096, true, wholeLimit, ::max))
    }

    @Test fun doesNotReduceOriginalSizeExactOrInputsWithNoTrueCodecSample() {
        assertNull(fastExportSampledEdge(6144, 8192, null, true, wholeLimit, ::max))
        assertNull(fastExportSampledEdge(6144, 8192, 1024, false, wholeLimit, ::max))
        assertNull(fastExportSampledEdge(6144, 8192, 8192, true, wholeLimit, ::max))
        assertNull(fastExportSampledEdge(6144, 8192, 6000, true, wholeLimit, ::max))
        assertNull(fastExportSampledEdge(4032, 3024, 1024, true, wholeLimit, ::max))
        assertNull(fastExportSampledEdge(-1, 8192, 1024, true, wholeLimit, ::max))
    }

    @Test fun tightCropAndStraightenKeepTheEditedFrameAtOrAboveTheRequestedSize() {
        // Geometry comes from the real crop/rotation routines in the editor. The planner
        // deliberately makes the decision using edited dimensions rather than crop area.
        val halfFrame = { w: Int, h: Int -> maxOf(w, h) / 2 }
        assertEquals(8192 / 2, fastExportSampledEdge(6144, 8192, 2048, true, wholeLimit, halfFrame))
        assertNull(fastExportSampledEdge(6144, 8192, 3000, true, wholeLimit, halfFrame))
        val straightenAndCrop = { w: Int, h: Int -> maxOf(w, h) * 3 / 8 }
        assertEquals(4096, fastExportSampledEdge(6144, 8192, 1024, true, wholeLimit, straightenAndCrop))
        assertNull(fastExportSampledEdge(6144, 8192, 2048, true, wholeLimit, straightenAndCrop))
    }
}
