// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.masks

import com.argentroom.app.masks.MaskGesture.Handle
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class MaskGripTest {
    @Test fun theGripsSitOnTheActualEllipseAndOnlyMotionAlongTheAxisResizesIt() {
        for (degrees in listOf(-108f, -37f, 0f, 41f, 90f, 169f)) {
            val angle = Math.toRadians(degrees.toDouble())
            val a = cos(angle).toFloat()
            val b = sin(angle).toFloat()
            val oval = MaskComponent.Radial(.5f, .5f, .34f, .13f, angleDeg = degrees)
            for ((w, h) in listOf(1280 to 736, 840 to 1760, 759 to 759)) {
                val x = .5f + a * oval.rx
                val y = .5f + b * oval.rx
                assertEquals(Handle.RX, MaskGesture.pick(oval, x * w, y * h, w, h))
                assertEquals(0f, oval.alphaAt(x, y), .000001f)
                val px = .5f - b * oval.ry
                val py = .5f + a * oval.ry
                assertEquals(Handle.RY, MaskGesture.pick(oval, px * w, py * h, w, h))
                assertEquals(0f, oval.alphaAt(px, py), .000001f)
                val outside = MaskGesture.applyDrag(oval, Handle.RX, a * .06f, b * .06f) as MaskComponent.Radial
                assertEquals(.40f, outside.rx, .000001f)
                assertEquals(oval.ry, outside.ry, 0f)
                val cross = MaskGesture.applyDrag(oval, Handle.RY, a * .09f, b * .09f) as MaskComponent.Radial
                assertEquals(oval.ry, cross.ry, .000001f)
            }
        }
    }

    @Test fun inaccessiblePositiveGripsHaveAnInFrameOppositeAndSmallCentersStayMovable() {
        val edge = MaskComponent.Radial(.9f, .9f, .27f, .26f)
        assertEquals(Handle.RX_NEGATIVE, MaskGesture.pick(edge, 630f, 450f, 1000, 500))
        assertEquals(Handle.RY_NEGATIVE, MaskGesture.pick(edge, 900f, 320f, 1000, 500))
        val left = MaskGesture.applyDrag(edge, Handle.RX_NEGATIVE, -.07f, .04f) as MaskComponent.Radial
        assertEquals(.34f, left.rx, 1e-6f)
        val top = MaskGesture.applyDrag(edge, Handle.RY_NEGATIVE, .02f, -.15f) as MaskComponent.Radial
        assertEquals(.41f, top.ry, 1e-6f)
        val tiny = edge.copy(cx = .50f, cy = .5f, rx = .02f, ry = .02f)
        assertEquals(Handle.MOVE, MaskGesture.pick(tiny, 500f, 250f, 1000, 500))
        assertEquals(Handle.RY, MaskGesture.pick(tiny, 500f, 260f, 1000, 500))
        assertEquals(Handle.RX, MaskGesture.pick(tiny, 520f, 250f, 1000, 500))
    }

    @Test fun movingGradientToEdgeCannotShortenTheRampOrCollapseItsDirection() {
        for (line in listOf(
            MaskComponent.Linear(.14f, .77f, .48f, .91f),
            MaskComponent.Linear(.93f, .66f, .51f, .17f),
        )) {
            for (dx in listOf(-1f, .34f, 1f)) for (dy in listOf(-1f, .24f, 1f)) {
                val shifted = MaskGesture.applyDrag(line, Handle.MOVE, dx, dy) as MaskComponent.Linear
                assertEquals(line.x1 - line.x0, shifted.x1 - shifted.x0, 1e-6f)
                assertEquals(line.y1 - line.y0, shifted.y1 - shifted.y0, 1e-6f)
                assertTrue(listOf(shifted.x0, shifted.y0, shifted.x1, shifted.y1).all { it in 0f..1f })
            }
        }
        val close = MaskComponent.Linear(.5f, .5f, .52f, .52f)
        assertEquals(Handle.P1, MaskGesture.pick(close, 52f, 52f, 100, 100))
        assertSame(close, MaskGesture.applyDrag(close, Handle.MOVE, Float.NaN, .5f))
    }
}
