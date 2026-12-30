// SPDX-License-Identifier: MIT
// Independent Android oracle from filmic @ 219e30356cc80ae90e98d78be2af5da149d49116
// Styles.kt and LutProcessor.kt, Copyright (c) 2026 Ying Wang. See NOTICE.md.
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.argentroom.app.look.FilmicLcStandard
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmicLcAndroidTest {
    /** Keep the upstream Canvas and 8-bit lookup here, independently of the
     * production matrix fusion. No application UI or asset package is needed. */
    private fun source(src: IntArray, w: Int, h: Int): IntArray {
        val bitmap = Bitmap.createBitmap(src, w, h, Bitmap.Config.ARGB_8888)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val matrix = ColorMatrix(floatArrayOf(
                1.02f, 0f, 0f, 0f, 4f,
                0f, 1f, 0f, 0f, 1f,
                0f, 0f, .96f, 0f, -3f,
                0f, 0f, 0f, 1f, 0f,
            ))
            matrix.postConcat(ColorMatrix().apply { setSaturation(1.02f) })
            val c = 1.08f
            val t = 128f * (1f - c)
            matrix.postConcat(ColorMatrix(floatArrayOf(
                c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f,
            )))
            val paint = Paint().apply {
                colorFilter = ColorMatrixColorFilter(matrix)
                isAntiAlias = false
                isFilterBitmap = true
            }
            Canvas(out).drawBitmap(bitmap, 0f, 0f, paint)
            val lookup = IntArray(256) { i ->
                var y = (i / 255f).pow(1f - .01f)
                if (y > .7f) {
                    val over = (y - .7f) / .3f
                    y = .7f + (.3f - .05f) * (1f - (1f - over).pow(2f))
                }
                (y.coerceIn(0f, 1f) * 255f).toInt()
            }
            val argb = IntArray(w * h)
            out.getPixels(argb, 0, w, 0, 0, w, h)
            return IntArray(w * h * 3) { i -> lookup[(argb[i / 3] ushr (16 - i % 3 * 8)) and 255] }
        } finally {
            bitmap.recycle()
            out.recycle()
        }
    }

    @Test fun fusedBandMatchesTheCommunityPresetOnCanvas() {
        val w = 256
        val h = 257
        val rgb = IntArray(w * h) { i ->
            // A grey ramp and a chromatic slice through all three channels.
            val r = i and 255
            val g = if (i < w) r else (i / w - 1)
            val b = if (i < w) r else (i * 237 + g * 73) and 255
            (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
        val want = source(rgb, w, h)
        val got = FloatArray(w * h * 3) { i -> ((rgb[i / 3] ushr (16 - i % 3 * 8)) and 255) / 255f }
        FilmicLcStandard.apply(got, got.size)
        var different = 0
        var peak = 0
        for (i in got.indices) {
            val d = abs((got[i] * 255f).roundToInt() - want[i])
            if (d > 0) different++
            peak = maxOf(peak, d)
        }
        println("filmic.lc_standard · channels=${got.size} different=$different peak=$peak")
        // Rounding a half-code differently in Skia vs JVM can gain one
        // further code through the source's shoulder. No broad tolerance.
        assertTrue("peak=$peak", peak <= 2)
        assertTrue("different=$different", different <= got.size / 1000)
    }
}
