/* Argentroom for Android · comparison geometry. GPLv3. */
package com.argentroom.app

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.argentroom.app.editor.ComparisonFocus
import com.argentroom.app.editor.comparisonSpace
import com.argentroom.app.editor.comparisonWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class CompareDetailGeometryTest {
    private val frame = IntSize(1080, 720)

    @Test fun onlyUsesLowerLetterboxAndKeepsAFullTouchRow() {
        var placed = 0
        for (scale in listOf(1f, 1.5f, 2.625f, 3f)) {
            for (w in listOf(250, 288, 320, 390, 600, 840, 1024)) {
                for (h in 140..1100 step 7) {
                    for (source in listOf(frame, IntSize(768, 1024), IntSize(1920, 800), IntSize(2714, 2549))) {
                        val target = IntSize((w * scale).roundToInt(), (h * scale).roundToInt())
                        val rect = comparisonSpace(target, source, source, scale) ?: continue
                        val photoHeight = (target.width * source.height.toDouble() / source.width).roundToInt()
                        val bottom = target.height - (target.height - photoHeight) / 2
                        assertTrue(rect.top >= bottom + (6 * scale).roundToInt())
                        assertTrue(rect.bottom <= target.height - (6 * scale).roundToInt())
                        assertTrue(rect.left >= 0 && rect.right <= target.width)
                        assertTrue(rect.height >= (112 * scale).roundToInt())
                        assertTrue(rect.width >= (264 * scale).roundToInt())
                        placed++
                    }
                }
            }
        }
        assertTrue(placed > 1000)
    }

    @Test fun shortNarrowOrUnregisteredPairsHaveNoExtraSurface() {
        val large = IntSize(390, 670)
        assertNull(comparisonSpace(IntSize(350, 320), frame, frame, 1f))
        assertNull(comparisonSpace(IntSize(270, 850), frame, frame, 1f))
        assertNull(comparisonSpace(IntSize(844, 320), frame, frame, 1f))
        assertNull(comparisonSpace(large, frame, IntSize(1000, 1000), 1f))
        val thin = IntSize(3000, 30)
        assertNull(comparisonSpace(large, thin, thin, 1f))
        assertNull(comparisonSpace(large, frame, frame, Float.NaN))
        assertNull(comparisonSpace(IntSize.Zero, frame, frame, 1f))
        assertNull(comparisonSpace(large, IntSize.Zero, frame, 1f))
    }

    @Test fun magnificationRefersToExistingPreviewNotNativeSensorPixels() {
        val source = IntSize(2000, 1000)
        val cell = IntSize(180, 80)
        fun rect(zoom: Float, x: Float, y: Float) = comparisonWindow(source, 500, cell, zoom, x, y)
        assertEquals(IntRect(820, 420, 1180, 580), rect(2f, .5f, .5f))
        assertEquals(IntRect(910, 460, 1090, 540), rect(4f, .5f, .5f))
        assertEquals(IntRect(0, 0, 180, 80), rect(4f, 0f, 0f))
        assertEquals(IntRect(1820, 920, 2000, 1000), rect(4f, 1f, 1f))
        assertEquals(rect(4f, 0f, 1f), rect(4f, -1f, 3f))
        assertNull(rect(0f, .5f, .5f))
        assertNull(rect(Float.NaN, .5f, .5f))
        assertNull(rect(4f, Float.POSITIVE_INFINITY, .5f))
        assertNull(rect(4f, .5f, Float.NaN))
        assertNull(comparisonWindow(source, 0, cell, 4f, 0f, 0f))
        assertNull(comparisonWindow(frame, 500, IntSize.Zero, 4f, 0f, 0f))
    }

    @Test fun bothSidesCoverTheSameFractionAtEdgesAndMidAnimation() {
        for (zoom in listOf(2f, 2.35f, 3.5f, 4f)) {
            for (i in 0..40) for (j in 0..40) {
                val x = i / 40f
                val y = j / 40f
                fun window(size: IntSize) = comparisonWindow(size, 377, IntSize(163, 93), zoom, x, y)!!
                val full = window(frame)
                val half = window(IntSize(540, 360))
                assertTrue(abs(full.left - half.left * 2) <= 2)
                assertTrue(abs(full.top - half.top * 2) <= 2)
                assertTrue(abs(full.right - half.right * 2) <= 2)
                assertTrue(abs(full.bottom - half.bottom * 2) <= 2)
                assertTrue(full.left >= 0 && full.top >= 0)
                assertTrue(full.right <= frame.width && full.bottom <= frame.height)
                assertTrue(x * frame.width in full.left.toFloat()..full.right.toFloat())
                assertTrue(y * frame.height in full.top.toFloat()..full.bottom.toFloat())
            }
        }
    }

    @Test fun invalidMotionDoesNotMoveAnExistingAnchor() {
        val focus = ComparisonFocus()
        assertFalse(focus.active)
        focus.available = true
        assertTrue(focus.active)
        assertTrue(focus.move(.7f))
        assertFalse(focus.move(Float.NaN))
        assertEquals(.7f, focus.y, 0f)
        assertTrue(focus.move(2f))
        assertEquals(1f, focus.y, 0f)
        assertFalse(focus.move(2f))
        focus.expanded = false
        assertFalse(focus.active)
    }
}
