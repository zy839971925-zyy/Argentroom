/* Argentroom · source sampling and the low-resolution Ultra HDR halo. GPLv3. */
package com.argentroom.app

import com.argentroom.app.render.CropBox
import com.argentroom.app.render.SceneHighlightTap
import com.argentroom.app.render.SceneLuma
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class SceneTapCoverageTest {
    @Test fun oddCropsAndTinyAxesPreserveSubpixelSamplingAndBufferState() {
        val w = 39
        val h = 21
        val src = ByteBuffer.allocateDirect(w * h * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until src.capacity()) {
            src.put(i, when {
                i % 71 == 0 -> Float.NaN
                i % 59 == 0 -> Float.POSITIVE_INFINITY
                else -> (i - 100) * .003f
            })
        }
        src.position(5)
        val ro = src.asReadOnlyBuffer()
        for (crop in listOf(CropBox(0, 0, w, h), CropBox(5, 7, 29, 13), CropBox(38, 20, 1, 1))) {
            for ((mw, mh) in listOf(1 to 1, 2 to 3, 10 to 6, 43 to 27)) {
                val result = SceneHighlightTap.capture(ro, w, h, crop, mw, mh)
                for (my in 0 until mh) for (mx in 0 until mw) {
                    var sum = 0f
                    var n = 0
                    for (dy in listOf(.25f, .75f)) for (dx in listOf(.25f, .75f)) {
                        val x = crop.x0 + ((mx + dx) / mw * crop.width).toInt()
                        val y = crop.y0 + ((my + dy) / mh * crop.height).toInt()
                        val i = (y * w + x) * 3
                        val level = .2880402f * src[i] + .7118741f * src[i + 1] + .0000857f * src[i + 2]
                        if (level.isFinite()) {
                            sum += maxOf(0f, level)
                            n++
                        }
                    }
                    assertEquals(if (n == 0) 0f else sum / n, result.y[my * mw + mx], 0f)
                }
                assertEquals(5, ro.position())
                assertEquals(src.capacity(), ro.limit())
            }
        }
    }

    @Test fun zeroOneTwoOrThreeBoxPassesKeepTheFinalPlaneAndNeverChangeTheInput() {
        for ((width, height) in listOf(1 to 1, 7 to 1, 1 to 7, 9 to 6)) {
            val original = FloatArray(width * height) { if (it == 0) 3f else it / 57f }
            val tap = SceneLuma(width, height, original.copyOf())
            for ((sigma, passes) in listOf(.01f to 0, .6f to 1, 1.1f to 2, 1.35f to 3)) {
                val result = SceneHighlightTap.withHalationGlow(tap, 1f, sigma, 1, 1f, false)
                // Independent three-sample clamp convolution for these four sigma values.
                var layer = original
                for (axis in 0..1) repeat(passes) {
                    val input = layer
                    layer = FloatArray(input.size) { i ->
                        val x = i % width
                        val y = i / width
                        fun at(d: Int): Float = if (axis == 0) {
                            input[y * width + (x + d).coerceIn(0, width - 1)]
                        } else {
                            input[(y + d).coerceIn(0, height - 1) * width + x]
                        }
                        (at(-1) + at(0) + at(1)) / 3f
                    }
                }
                val expected = FloatArray(original.size) { original[it] + layer[it] }
                assertNotSame(tap.y, result.y)
                assertArrayEquals(expected, result.y, 0.00001f)
                assertArrayEquals(original, tap.y, 0f)
            }
        }
    }
}
