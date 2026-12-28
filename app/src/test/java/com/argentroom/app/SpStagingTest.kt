// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.look.histogramHeights
import com.argentroom.app.silverphase.SpMorph
import com.argentroom.app.silverphase.SpStaging
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The parts of the staging vocabulary that decide order, timing and shape, without a screen. */
class SpStagingTest {
    @Test fun openingCascadeIsCappedAndScrolledToItemsDoNotWait() {
        assertEquals(0L, SpStaging.delayMillis(0, 0L))
        assertEquals(2L * SpStaging.STEP_MS, SpStaging.delayMillis(2, 40L))
        assertEquals(SpStaging.delayMillis(SpStaging.LAST_STEP, 0L), SpStaging.delayMillis(500, 0L))
        assertEquals(0L, SpStaging.delayMillis(5, SpStaging.OPENING_MS + 1))
        assertEquals(0L, SpStaging.delayMillis(5, -1L))
        assertEquals(0L, SpStaging.delayMillis(-3, 0L))
    }

    @Test fun removedRowsStayBehindTheNeighbourTheyFollowed() {
        val live = listOf("a", "b", "c")
        assertSame(live, SpStaging.mergeLeaving(listOf("c", "a"), live))
        assertEquals(listOf("a", "b", "c"), SpStaging.mergeLeaving(listOf("a", "b", "c"), listOf("a", "c")))
        assertEquals(listOf("a", "b", "c"), SpStaging.mergeLeaving(listOf("a", "b", "c"), listOf("b", "c")))
        assertEquals(listOf("a", "b", "c"), SpStaging.mergeLeaving(listOf("a", "b", "c"), emptyList()))
        // Added and removed in the same change: the new order wins, the leaver keeps its place.
        assertEquals(listOf("new", "a", "b", "c"), SpStaging.mergeLeaving(listOf("a", "b", "c"), listOf("new", "a", "c")))
    }

    @Test fun aMorphStartsAtTheOldShapeAndAnImmediateOneAtTheNew() {
        val old = floatArrayOf(0f, .5f, 1f)
        val new = floatArrayOf(1f, .5f, 0f)
        val morph = SpMorph(old, new, immediate = false)
        assertArrayEquals(old, morph.snapshot(), 0f)
        assertEquals(-1f, morph.lagAt(0f), 1e-6f)
        assertEquals(1f, morph.lagAt(1f), 1e-6f)
        val now = SpMorph(old, new, immediate = true)
        assertArrayEquals(new, now.snapshot(), 0f)
        assertEquals(0f, now.lagAt(.3f), 0f)
        // Different sampling cannot be blended, so it must not try.
        assertArrayEquals(new, SpMorph(FloatArray(7), new, immediate = false).snapshot(), 0f)
    }

    @Test fun histogramHeightsAreNormalisedAndEmptySafe() {
        assertArrayEquals(FloatArray(256), histogramHeights(null), 0f)
        assertArrayEquals(FloatArray(256), histogramHeights(IntArray(256)), 0f)
        val h = histogramHeights(IntArray(256).also { it[3] = 9; it[200] = 1000 })
        assertEquals(1f, h[200], 0f)
        assertEquals((kotlin.math.ln(10f) / kotlin.math.ln(1001f)), h[3], 1e-6f)
        assertEquals(0f, h[4], 0f)
    }
}