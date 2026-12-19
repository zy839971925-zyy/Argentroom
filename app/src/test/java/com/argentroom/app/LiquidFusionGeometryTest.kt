/* Argentroom — elastic bounds regression. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app

import com.argentroom.app.ui.LiquidFusionGeometry
import com.argentroom.app.ui.LiquidFusionGeometry.Pill
import org.junit.Assert.*
import org.junit.Test

class LiquidFusionGeometryTest {
    private val a = Pill(4f, 4f, 44f, 44f)
    private val b = Pill(52f, 4f, 92f, 44f)

    @Test fun onlyNearbyPressedControlsFuse() {
        assertNull(LiquidFusionGeometry.neck(a, b, 0f, 0f, 1f))
        assertNull(LiquidFusionGeometry.neck(a, b, .12f, 0f, 1f))
        val active = a.swell(1f, 1f)
        val joined = requireNotNull(LiquidFusionGeometry.neck(active, b, 1f, 0f, 1f))
        assertTrue(joined.x0 < active.right)
        assertTrue(joined.x1 > b.left)
        assertTrue(joined.waistTop < joined.waistBottom)
        assertNull(LiquidFusionGeometry.neck(active, b.shifted(20f, 0f), 1f, 0f, 1f))
        assertNull(LiquidFusionGeometry.neck(active, b.shifted(0f, 30f), 1f, 0f, 1f))
    }

    @Test fun neckNarrowsContinuouslyAndReturnsToRest() {
        val widths = (0..100).map { n ->
            val p = n * .01f
            val geometry = LiquidFusionGeometry.neck(a.swell(p, 1f), b, p, 0f, 1f)
            (geometry?.waistBottom ?: 0f) - (geometry?.waistTop ?: 0f)
        }
        assertEquals(0f, widths.first(), 0f)
        assertTrue(widths.last() > 3f)
        assertTrue(widths.zipWithNext().all { (old, next) -> next >= old && next - old < 1.0f })
    }

    @Test fun leftAndRightPressProduceMirroredNecks() {
        val left = requireNotNull(LiquidFusionGeometry.neck(a.swell(1f, 1f), b, 1f, 0f, 1f))
        val right = requireNotNull(LiquidFusionGeometry.neck(a, b.swell(1f, 1f), 0f, 1f, 1f))
        assertEquals(96f, left.x0 + right.x1, .001f)
        assertEquals(96f, left.x1 + right.x0, .001f)
        assertEquals(left.top0, right.top1, .001f)
        assertEquals(left.waistBottom, right.waistBottom, .001f)
    }

    @Test fun realDensitiesScaleBridgeAndSurviveLandscapeTranspose() {
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f, 4f)) {
            fun Pill.scale() = Pill(left * density, top * density, right * density, bottom * density)
            val active = a.scale().transposed().transposed().swell(1f, density)
            val other = b.scale().transposed().transposed()
            val joined = requireNotNull(LiquidFusionGeometry.neck(active, other, 1f, 0f, density))
            val ordinary = requireNotNull(LiquidFusionGeometry.neck(a.swell(1f, 1f), b, 1f, 0f, 1f))
            assertEquals(ordinary.waistTop * density, joined.waistTop, .001f)
            assertEquals(ordinary.waistBottom * density, joined.waistBottom, .001f)
            assertEquals(active, active.transposed().transposed())
        }
    }

    @Test fun tinyInvalidAndOvershootingInputsDoNotInventGeometry() {
        assertEquals(a, a.swell(Float.NaN, 1f))
        assertEquals(a, a.swell(-1f, 1f))
        assertEquals(a.swell(1f, 1f), a.swell(2f, 1f))
        assertNull(LiquidFusionGeometry.neck(a, b, 1f, 0f, 0f))
        assertNull(LiquidFusionGeometry.neck(a, b, 1f, 0f, Float.POSITIVE_INFINITY))
        val invalid = Pill(Float.NaN, 0f, 0f, 0f)
        assertNull(LiquidFusionGeometry.neck(invalid, b, 1f, 0f, 1f))
        assertNull(LiquidFusionGeometry.neck(b, a, 1f, 0f, 1f))
    }

    @Test fun usualToolbarWidthAndGapReachBothSidesButNeverTheNextGroup() {
        for (width in listOf(48f, 56f, 68f, 100f)) {
            for (spacing in listOf(0f, 1f, 2f)) {
                val left = Pill(4.08f, 4.08f, width - 4.08f, 43.92f).swell(1f, 1f)
                val right = Pill(width + spacing + 4.08f, 4.08f, 2f * width + spacing - 4.08f, 43.92f)
                assertNotNull(LiquidFusionGeometry.neck(left, right, 1f, 0f, 1f))
                assertNull(LiquidFusionGeometry.neck(left, right.shifted(26f, 0f), 1f, 0f, 1f))
            }
        }
    }

    @Test fun tallActionsKeepTheirShortAxisAndBridgeInsideEachCap() {
        val first = Pill(4f, 4f, 160f, 60f).swell(.8f, 1f)
        val second = Pill(169f, 4f, 213f, 60f)
        val n = requireNotNull(LiquidFusionGeometry.neck(first, second, .8f, 0f, 1f))
        assertTrue(n.top0 > first.top && n.bottom0 < first.bottom)
        assertTrue(n.top1 > second.top && n.bottom1 < second.bottom)
        assertTrue(n.x0 in (first.right - first.radius)..first.right)
        assertTrue(n.x1 in second.left..(second.left + second.radius))
    }
}
