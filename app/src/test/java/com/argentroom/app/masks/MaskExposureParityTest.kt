// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.masks

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

/** Lock the single-precision operation order used by already saved masks. */
class MaskExposureParityTest {
    private fun ramp(t: Float): Float {
        val a = t.coerceIn(0f, 1f)
        return a * a * (3f - 2f * a)
    }

    private fun radial(r: MaskComponent.Radial, x: Float, y: Float): Float {
        var dx = x - r.cx
        var dy = y - r.cy
        if (r.angleDeg != 0f) {
            val theta = -r.angleDeg * (Math.PI.toFloat() / 180f)
            val u = dx * cos(theta) - dy * sin(theta)
            dy = dx * sin(theta) + dy * cos(theta)
            dx = u
        }
        val a = if (r.rx > 1e-6f) dx / r.rx else 0f
        val b = if (r.ry > 1e-6f) dy / r.ry else 0f
        return ramp((1f - sqrt(a * a + b * b)) / r.feather.coerceIn(.001f, 1f))
    }

    private fun linear(l: MaskComponent.Linear, x: Float, y: Float): Float {
        val dx = l.x1 - l.x0
        val dy = l.y1 - l.y0
        val den = dx * dx + dy * dy
        return if (den < 1e-9f) 0f else ramp(((x - l.x0) * dx + (y - l.y0) * dy) / den)
    }

    @Test fun copyRebuildsAxesAndFeatherWithBitwiseRowAndWholeAgreement() {
        val w = 223
        val h = 137
        val src = MaskComponent.Radial(.49f, .46f, .1f, .38f, .25f, -173f)
        val line = MaskComponent.Linear(.35f, .26f, .58f, .74f)
        for (angle in listOf(0f, 17.3f, -61f, 90f, 180f, 362f, -1097.35f)) {
            for (feather in listOf(0f, .03f, .5f, 1f)) {
                val r = src.copy(angleDeg = angle, feather = feather)
                val g = line.copy(x1 = .9f, y0 = .16f)
                val mask = Mask(
                    components = listOf(
                        Mask.Component(BlendMode.ADD, r),
                        Mask.Component(BlendMode.SUBTRACT, g, invert = true, value = .78f),
                    ),
                    invert = true,
                    opacity = .91f,
                )
                val full = MaskRaster.rasterize(mask, w, h)
                val row = FloatArray(w + 2) { -1f }
                for (y in 0 until h) {
                    MaskRaster.rasterizeRow(mask, w, h, y, row)
                    assertEquals(-1f, row[w])
                    for (x in 0 until w) {
                        val nx = (x + .5f) * (1f / w)
                        val ny = (y + .5f) * (1f / h)
                        val a = radial(r, nx, ny)
                        val b = (1f - linear(g, nx, ny)) * .78f
                        val expected = ((1f - a * (1f - b)) * .91f).toRawBits()
                        if (row[x].toRawBits() != expected || full[y * w + x].toRawBits() != expected) {
                            fail("Changed coverage at ($x,$y), angle=$angle feather=$feather")
                        }
                    }
                }
            }
        }
    }

    @Test fun unresolvedSemanticInvalidatesAnEntireInvertedRowWithoutLeavingOldSamples() {
        val shapes = mutableListOf(Mask.Component(BlendMode.ADD, MaskComponent.Linear(.5f, .5f, .5f, .5f)))
        val mask = Mask(components = shapes, invert = true)
        val row = FloatArray(10) { -2f }
        MaskRaster.rasterizeRow(mask, 8, 2, 0, row)
        assertTrue(row.take(8).all { it == 1f })
        shapes.add(
            Mask.Component(
                BlendMode.ADD, MaskComponent.Semantic(setOf(SemanticClass.FACE_SKIN)),
                invert = true,
            ),
        )
        MaskRaster.rasterizeRow(mask, 8, 2, 1, row)
        assertEquals(0f, mask.alphaAt(.5f, .5f))
        assertTrue(row.take(8).all { it == 0f })
        assertTrue(row.drop(8).all { it == -2f })
        assertTrue(MaskRaster.rasterize(mask, 8, 2).all { it == 0f })
    }
}
