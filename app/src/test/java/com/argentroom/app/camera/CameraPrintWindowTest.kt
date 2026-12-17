// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.*
import org.junit.Test

/** The contact mount uses the original JPEG's aspect, the print can be independently cropped. */
class CameraPrintWindowTest {
    @Test fun mapTapsOnlyInsideTheActualPrint() {
        val landscape = IntSize(384, 288)
        val square = IntSize(384, 384)
        assertNull(proofPoint(Offset(20f, 144f), landscape, square))
        assertEquals(Offset(.5f, .5f), proofPoint(Offset(192f, 144f), landscape, square))
        assertEquals(Offset(.25f, .75f), proofPoint(Offset(120f, 216f), landscape, square))
        assertNull(proofPoint(Offset(192f, 12f), square, landscape))
        assertNull(proofPoint(Offset.Zero, IntSize.Zero, square))
    }

    @Test fun edgesShiftTheWindowRatherThanShrinkingOrResampling() {
        val viewport = IntSize(736, 548)
        val photo = IntSize(4032, 3024)
        assertEquals(IntRect(0, 0, 736, 548), proofWindow(Offset.Zero, viewport, photo))
        assertEquals(IntRect(3296, 2476, 4032, 3024), proofWindow(Offset(1f, 1f), viewport, photo))
        assertEquals(IntRect(1648, 1238, 2384, 1786), proofWindow(Offset(.5f, .5f), viewport, photo))
        assertNull(proofWindow(Offset(-.1f, .3f), viewport, photo))
        assertNull(proofWindow(Offset.Zero, viewport, IntSize.Zero))
    }

    @Test fun boundBothDimensionsAndNeverEnlargeSmallJPEGs() {
        val large = IntSize(10240, 6830)
        val small = IntSize(42, 25)
        for (x in 0..16) for (y in 0..16) {
            val point = Offset(x / 16f, y / 16f)
            val crop = requireNotNull(proofWindow(point, IntSize(2671, 1384), large))
            assertEquals(1024, crop.width)
            assertEquals(1024, crop.height)
            assertTrue(crop.left >= 0 && crop.top >= 0 && crop.right <= large.width && crop.bottom <= large.height)
            assertEquals(IntRect(0, 0, 42, 25), proofWindow(point, large, small))
        }
    }
}
