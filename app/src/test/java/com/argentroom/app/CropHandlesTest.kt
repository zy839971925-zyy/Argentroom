// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.argentroom.app.editor.*
import org.junit.Assert.*
import org.junit.Test

class CropHandlesTest {
    private fun frame(w: Float = 1200f, h: Float = 800f) =
        CropDraft(w, h, false, .5f to .5f, .1f to .1f, 0f)

    private fun near(expected: Float, value: Float) = assertEquals(expected, value, 1e-5f)

    @Test fun lockedTopAndBottomFollowTheFingerKeepingTheOppositeMidpoint() {
        for (side in listOf(Handle.T, Handle.B)) {
            val draft = frame()
            draft.pickAspect(CropAspect.SQUARE)
            draft.drag(side, .5f, -.25f * side.ySign)
            val r = draft.rect
            near(.75f, r.height)
            near(.5f, r.width)
            near(.5f, r.center.x)
            if (side == Handle.B) near(0f, r.top) else near(1f, r.bottom)
        }
        for (side in listOf(Handle.L, Handle.R)) {
            val draft = frame(800f, 1200f)
            draft.pickAspect(CropAspect.SQUARE)
            draft.drag(side, -.25f * side.xSign, .5f)
            val r = draft.rect
            near(.75f, r.width)
            near(.5f, r.height)
            near(.5f, r.center.y)
            if (side == Handle.R) near(0f, r.left) else near(1f, r.right)
        }
    }

    @Test fun aCornerRespondsToEitherAxisInPhotoPixels() {
        val draft = frame()
        draft.pickAspect(CropAspect.SQUARE)
        val fixed = draft.rect.bottomRight
        draft.drag(Handle.TL, 0f, .30f)
        // 240 px on the Y axis projects to 120 px along each axis.
        assertEquals(680f, draft.rect.width * draft.imgW, .0002f)
        assertEquals(680f, draft.rect.height * draft.imgH, .0002f)
        near(fixed.x, draft.rect.right)
        near(fixed.y, draft.rect.bottom)
        draft.drag(Handle.TL, .20f, 0f)
        assertEquals(560f, draft.rect.width * draft.imgW, .0002f)
        assertEquals(560f, draft.rect.height * draft.imgH, .0002f)
    }

    @Test fun aNormalMinimumCropCanBeReopenedAndDraggedAfterRotation() {
        // No malformed data: 5% of the short side is <5% of the long side.
        for (axis in 0..1) for (opposite in listOf(false, true)) {
            val portrait = axis == 0
            val a = if (portrait) frame(800f, 1200f) else frame()
            val side = when {
                portrait -> if (opposite) Handle.L else Handle.R
                else -> if (opposite) Handle.T else Handle.B
            }
            a.drag(side, -side.xSign.toFloat(), -side.ySign.toFloat())
            val commit = a.commit()
            val b = CropDraft(a.imgH, a.imgW, commit.crop, commit.center, commit.size, 0f)
            val seed = b.rect
            assertFalse(b.touched)
            val edge = Handle.entries.single { it.xSign == -side.xSign && it.ySign == -side.ySign }
            b.drag(edge, edge.xSign * .005f, edge.ySign * .005f)
            assertTrue(b.touched)
            near(seed.width + if (portrait) .005f else 0f, b.rect.width)
            near(seed.height + if (portrait) 0f else .005f, b.rect.height)
        }
    }

    @Test fun closeEdgesResolveBothSidesAndLeaveTheCentreForMovement() {
        val r = Rect(.40f, .40f, .45f, .45f)
        fun hit(x: Int, y: Int) = pickHandle(r, Offset(x.toFloat(), y.toFloat()), IntSize(320, 320), 24f)
        assertEquals(Handle.TL, hit(128, 128))
        assertEquals(Handle.TR, hit(144, 128))
        assertEquals(Handle.BL, hit(128, 144))
        assertEquals(Handle.BR, hit(144, 144))
        assertEquals(Handle.MOVE, hit(136, 136))
        assertEquals(Handle.T, hit(136, 128))
        assertEquals(Handle.R, hit(151, 136))
        assertEquals(Handle.MOVE, hit(144, 205))
    }

    @Test fun lockedDragsStayOnRatioAtBothLimitsIncludingPanoramaSources() {
        val frames = listOf(1200f to 800f, 800f to 1200f, 200f to 2400f, 2400f to 200f)
        for ((w, h) in frames) for (a in CropAspect.entries.filter { it.isFixed }) {
            for (portrait in listOf(false, true)) for (handle in Handle.entries.drop(2)) {
                val d = frame(w, h)
                d.pickAspect(a, portrait)
                val ratio = requireNotNull(d.lockedAspect)
                val start = d.rect
                fun verify(r: Rect) {
                    assertTrue("invalid $r", !r.isEmpty && r.isFinite)
                    assertTrue("out of frame $r", r.left >= 0f && r.top >= 0f && r.right <= 1f && r.bottom <= 1f)
                    assertEquals("$a $handle $r", ratio, r.width * w / (r.height * h), 1e-4f)
                    when (handle.xSign) {
                        -1 -> near(start.right, r.right)
                        0 -> near(start.center.x, r.center.x)
                        else -> near(start.left, r.left)
                    }
                    when (handle.ySign) {
                        -1 -> near(start.bottom, r.bottom)
                        0 -> near(start.center.y, r.center.y)
                        else -> near(start.top, r.top)
                    }
                }
                verify(start)
                for (step in floatArrayOf(-.01f, -.11f, -2f, .02f, .5f, 2f)) {
                    d.drag(handle, step * handle.xSign, step * handle.ySign)
                    verify(d.rect)
                }
            }
        }
    }

    @Test fun ignoredCoordinatesAndClampedTouchesNeverCreateHistory() {
        val d = frame()
        d.pickAspect(CropAspect.ORIGINAL)
        d.drag(Handle.B, 0f, .2f)
        d.drag(Handle.TL, -.2f, -.2f)
        d.drag(Handle.T, Float.NaN, -.1f)
        d.drag(Handle.T, .3f, 0f)
        assertEquals(CropDraft.FULL_FRAME, d.rect)
        assertFalse(d.touched)
    }
}
