/* Argentroom for Android — opaque sRGB decoding boundaries. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.ColorSpace
import com.argentroom.app.render.DecodeTimings
import com.argentroom.app.render.bitmapToLinearProPhoto
import com.argentroom.app.render.tryOpaqueSrgbBands
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real Android graphics on the host, but no libspektra or NDK bitmap provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeBitmapIngressTest {
    private fun opaque(
        config: Bitmap.Config = Bitmap.Config.ARGB_8888,
        space: ColorSpace.Named = ColorSpace.Named.SRGB,
    ) = Bitmap.createBitmap(17, 13, config, false, ColorSpace.get(space))

    @Test fun visitsTheShortTailAndStopsAtTheFirstRejectedBand() {
        val src = opaque()
        val visited = mutableListOf<Pair<Int, Int>>()
        assertTrue(tryOpaqueSrgbBands(src, 5, { false }) { y, rows ->
            visited.add(y to rows)
        })
        assertEquals(listOf(0 to 5, 5 to 5, 10 to 3), visited)
        visited.clear()
        assertFalse(tryOpaqueSrgbBands(src, 5, { false }) { y, rows ->
            visited.add(y to rows)
            y == 0
        })
        assertEquals(listOf(0 to 5, 5 to 5), visited)
    }

    @Test fun checksCancellationBeforeEveryBandAndBeforePublication() {
        val src = opaque()
        for (stop in 0..3) {
            var visits = 0
            assertThrows(CancellationException::class.java) {
                tryOpaqueSrgbBands(src, 5, { visits >= stop }) { _, _ ->
                    visits++
                    true
                }
            }
            assertEquals(stop, visits)
        }
    }

    private fun reject(src: Bitmap, rows: Int = 5) {
        assertFalse(tryOpaqueSrgbBands(src, rows, { false }) { _, _ ->
            error("unsupported bitmap reached the native reader")
        })
    }

    @Test fun uncertainStorageAlphaAndTransferCurvesStayOnAndroidsSrgbConversion() {
        reject(opaque().apply { setHasAlpha(true) })
        reject(opaque(Bitmap.Config.RGB_565))
        reject(opaque(Bitmap.Config.RGBA_F16))
        reject(opaque(space = ColorSpace.Named.DISPLAY_P3))
        reject(opaque(space = ColorSpace.Named.ADOBE_RGB))
        reject(opaque(space = ColorSpace.Named.LINEAR_SRGB))
        reject(opaque(space = ColorSpace.Named.PRO_PHOTO_RGB))
        reject(opaque(), rows = 0)
        reject(opaque().apply { recycle() })
    }

    @Test
    @Config(sdk = [24])
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun preFlagsDevicesNeverTryToReadNativeBitmapStorage() {
        reject(Bitmap.createBitmap(17, 13, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) })
    }

    @Test fun missingJniKeepsTheActualDisplayP3Primaries() {
        val src = opaque(space = ColorSpace.Named.DISPLAY_P3)
        // Paint a saturated P3 green in its own component space. The fallback
        // must give the same linear result as the profile table, not clipped sRGB.
        android.graphics.Canvas(src).drawColor(android.graphics.Color.pack(0f, 1f, 0f, 1f, src.colorSpace!!))
        val terms = requireNotNull(com.argentroom.app.render.BitmapInputProfile.table(src.colorSpace))
        val timings = DecodeTimings()
        bitmapToLinearProPhoto(src, timings = timings).use { image ->
            image.acquireDataLease().use { lease ->
                val actual = FloatArray(3)
                lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer().get(actual)
                val expected = FloatArray(3) { c -> terms[c] + terms[(256 + 255) * 3 + c] + terms[512 * 3 + c] }
                assertArrayEquals(expected, actual, 0.0001f)
            }
        }
        assertTrue(timings.preservedWideGamut)
        assertFalse(timings.usedNativeIngress)
    }

    @Test fun missingJniFallsBackToTheOriginalSrgbPrimaryMatrix() {
        val src = Bitmap.createBitmap(3, 1, Bitmap.Config.ARGB_8888).apply {
            setHasAlpha(false)
            setPixels(intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt(), 0xff0000ff.toInt()), 0, 3, 0, 0, 3, 1)
        }
        val timings = DecodeTimings().apply { usedNativeIngress = true }
        bitmapToLinearProPhoto(src, timings = timings).use { image ->
            image.acquireDataLease().use { lease ->
                val pixels = lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                val actual = FloatArray(9)
                pixels.get(actual)
                assertArrayEquals(
                    floatArrayOf(
                        0.5290825f, 0.0982640f, 0.0167029f,
                        0.3303437f, 0.8734031f, 0.1176946f,
                        0.1405738f, 0.0283329f, 0.8656026f,
                    ),
                    actual,
                    0f,
                )
            }
        }
        assertFalse(timings.usedNativeIngress)
    }
}
