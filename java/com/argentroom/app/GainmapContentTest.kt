/* Argentroom · actual bitmap channels and row padding for the Ultra HDR map. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import com.argentroom.app.export.HdrGainMap
import com.argentroom.app.export.gainmapContent
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GainmapContentTest {
    private fun data(w: Int, h: Int, channels: Int): HdrGainMap.Result {
        val bytes = ByteArray(w * h * channels) { (it * 137 + it / 7).toByte() }
        return HdrGainMap.Result(bytes, w, h, 2f, 4f, 37, channels = channels)
    }

    @Test fun fullAndPartialBandsKeepEveryOpaqueRgbSampleInOrder() {
        for ((w, h) in listOf(1 to 1, 1024 to 256, 1501 to 189)) {
            val map = data(w, h, 3)
            val a = map.alpha.copyOf()
            val image = gainmapContent(map)
            try {
                assertEquals(Bitmap.Config.ARGB_8888, image.config)
                val row = IntArray(w)
                for (y in 0 until h) {
                    image.getPixels(row, 0, w, 0, y, w, 1)
                    for (x in 0 until w) {
                        val i = (y * w + x) * 3
                        val expected = android.graphics.Color.rgb(
                            a[i].toInt() and 255, a[i + 1].toInt() and 255, a[i + 2].toInt() and 255,
                        )
                        assertEquals(expected, row[x])
                    }
                }
                assertArrayEquals(a, map.alpha)
            } finally {
                image.recycle()
            }
        }
    }

    @Test fun alphaOnlyMapsNeverReadStridePaddingAsTheNextRow() {
        for (w in listOf(1, 3, 4, 5, 63, 128, 151)) {
            val h = 37
            val map = data(w, h, 1)
            val a = map.alpha.copyOf()
            val image = gainmapContent(map)
            try {
                assertEquals(Bitmap.Config.ALPHA_8, image.config)
                val store = ByteBuffer.allocate(image.byteCount)
                image.copyPixelsToBuffer(store)
                for (y in 0 until h) for (x in 0 until w) {
                    assertEquals(a[y * w + x], store.get(y * image.rowBytes + x))
                }
                assertArrayEquals(a, map.alpha)
            } finally {
                image.recycle()
            }
        }
    }
}
