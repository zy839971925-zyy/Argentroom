/* Argentroom — test the actual Android RGB spaces and the native table contract. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import com.argentroom.app.render.BitmapInputProfile
import com.argentroom.app.render.DecodeTimings
import com.argentroom.app.render.bitmapToLinearProPhoto
import com.argentroom.app.render.tryOpaqueWideBands
import com.argentroom.app.render.convertOpaqueWideSdrBands
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Robolectric's native Android graphics; the JNI reader still needs a device run. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitmapInputProfileTest {
    private fun evaluate(t: FloatArray, r: Int, g: Int, b: Int) = FloatArray(3) { i ->
        t[r * 3 + i] + t[(256 + g) * 3 + i] + t[(512 + b) * 3 + i]
    }

    private val p3 get() = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    private val pro get() = ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB) as ColorSpace.Rgb

    @Test fun sdrTablesMatchThePlatformColourConnectorWithoutPassingThroughSrgb() {
        val samples = listOf(
            intArrayOf(0, 255, 0), intArrayOf(128, 203, 30), intArrayOf(126, 126, 126),
            intArrayOf(255, 255, 255), intArrayOf(8, 24, 49), intArrayOf(183, 104, 77),
        )
        for (name in listOf(
            ColorSpace.Named.DISPLAY_P3, ColorSpace.Named.ADOBE_RGB, ColorSpace.Named.PRO_PHOTO_RGB,
            ColorSpace.Named.DCI_P3, ColorSpace.Named.BT2020,
        )) {
            val input = ColorSpace.get(name)
            val table = requireNotNull(BitmapInputProfile.table(input)) { name.toString() }
            assertEquals(3 * 256 * 3, table.size)
            val connector = ColorSpace.connect(input, pro, ColorSpace.RenderIntent.RELATIVE)
            for (rgb in samples) {
                val actual = evaluate(table, rgb[0], rgb[1], rgb[2])
                val expected = connector.transform(rgb[0] / 255f, rgb[1] / 255f, rgb[2] / 255f)
                for (i in 0..2) {
                    // Android's connector clips *at the destination*, the native
                    // table does not. No intermediate sRGB gamut restriction.
                    assertEquals(
                        "$name channel $i", pro.eotf.applyAsDouble(expected[i].toDouble()).toFloat(),
                        actual[i].coerceIn(0f, 1f), .0008f,
                    )
                }
            }
        }
        // Independent colour-science Bradford D65→D50 matrices, rounded.
        val green = evaluate(requireNotNull(BitmapInputProfile.table(p3)), 0, 255, 0)
        assertArrayEquals(floatArrayOf(.2139734f, .8858399f, .050769f), green, .0007f)
        assertTrue(kotlin.math.abs(green[0] - .3303437f) > .10f)
    }

    @Test fun opaqueDisplayP3PngKeepsItsProfileThroughBothDecodePasses() {
        val source = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888, false, p3)
        // Set raw storage instead of setPixels(), which interprets Ints as sRGB.
        val data = ByteBuffer.allocate(source.byteCount).order(ByteOrder.nativeOrder())
        repeat(12) { data.putInt(0xff00ff00.toInt()) }
        data.rewind()
        source.copyPixelsFromBuffer(data)
        val bytes = ByteArrayOutputStream().use {
            assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        BitmapInputProfile.request(bounds, options)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        assertTrue(decoded.colorSpace?.isWideGamut == true)
        var visits = 0
        assertTrue(tryOpaqueWideBands(decoded, 2, { false }) { y, rows, table ->
            assertEquals(2 * visits++, y)
            assertEquals(if (y == 0) 2 else 1, rows)
            assertArrayEquals(floatArrayOf(.2139734f, .8858399f, .050769f),
                evaluate(table, 0, 255, 0), .0007f)
            true
        })
        assertEquals(2, visits)
        // No JNI in this test process. The approved wide-RGB software
        // fallback must still preserve the bitmap's own P3 primaries,
        // and all actual output pixels must agree with the independent
        // connector/table reference, not just be finite.
        val timing = DecodeTimings().apply { preservedWideGamut = true }
        bitmapToLinearProPhoto(decoded, timings = timing).use { image ->
            image.acquireDataLease().use { lease ->
                val floats = lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                assertEquals(36, floats.remaining())
                val actual = FloatArray(36).also { floats.get(it) }
                assertTrue(actual.all { it.isFinite() })
                repeat(12) { i ->
                    assertArrayEquals(floatArrayOf(.2139734f,.8858399f,.050769f),
                        actual.copyOfRange(i*3,i*3+3),.0007f)
                }
            }
        }
        assertTrue(timing.preservedWideGamut)
        assertFalse(timing.usedNativeIngress)
        assertTrue(timing.diagnostics().contains("bitmapProfile=${p3.id} ingress=profile-rgb8"))
        assertFalse(timing.diagnostics().contains(p3.name))
        timing.usedNativeIngress = true
        timing.preservedWideGamut = true
        assertTrue(timing.diagnostics().contains("ingress=profile-rgb8"))
    }


    @Test fun theSameOrdinaryCameraJpegAndAlbumJpegHaveIdenticalLinearColour() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val file = java.io.File.createTempFile("capture-icc-", ".jpg", ctx.cacheDir)
        val source = Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888,false,
            ColorSpace.get(ColorSpace.Named.SRGB))
        try {
            val colours = IntArray(32*24) { i ->
                android.graphics.Color.rgb((i*7) and 255,(i*13) and 255,(i*23) and 255)
            }
            source.setPixels(colours,0,32,0,0,32,24)
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.JPEG,98,it)) }
            val originalBytes = file.readBytes()
            val uri = android.net.Uri.fromFile(file)
            fun decode(baseOnly: Boolean): IntArray {
                val timing = DecodeTimings()
                return com.argentroom.app.render.decodeToLinearProPhoto(ctx,uri,128,
                    timings = timing,jpegBaseOnly = baseOnly,cameraPixelLimit = if(baseOnly) 12_000_000L else null
                ).use { frame ->
                    assertEquals(32,frame.width); assertEquals(24,frame.height)
                    assertFalse(timing.reconstructedHdrGainMap)
                    frame.acquireDataLease().use { lease ->
                        val f = lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                        IntArray(32*24*3) { f.get().toRawBits() }
                    }
                }
            }
            assertArrayEquals(decode(false),decode(true))
            assertArrayEquals(originalBytes,file.readBytes())
        } finally {
            source.recycle()
            file.delete()
        }
    }

    // Generated by tools/quality/ingress_chart.py, B with 8-pixel tiles. This is a
    // second ICC producer, not a file encoded by the same Android implementation.
    @Test fun independentP3ChartKeepsDistinctGreensThatAnSrgbReadbackCollapses() {
        val fixture =
            "iVBORw0KGgoAAAANSUhEUgAAADAAAAAgCAIAAADbtmxLAAABXmlDQ1BBcmdlbnRyb29tAAB42pWRPUvDUBRAj6lS0Aq" +
            "Kjg5ZBIdWxA66CLUKheJQagWrU5p+WGjTkKSIs39A8Bfo4uykxaGODg6C4CS6OyqIoOV50wzpUsEb7rsnJ3n3Je+BVk" +
            "BiNAVNy3PymbS+W9zTo2/EmKIfhunaDI8R+HzyR3hM8P8YL1dcU+qPZMG0HU9a5oSrh57t87XwrHlglIXvheOOfKDwl" +
            "++dQn4DtJiwXut7Le772oAvBT7l+9KAbzbaZvgPxCrWzrbUVck51nGoUcHCE2rJ1UQXruDKqHMluUld7mwaGBzJfY7k" +
            "kJ7ZP3qaUgNTp0RbqCXsEpdnGem5RYIkiyxJ9d9syFr4ZxQsE+69W00uByvH0jD2otTHPERPoXei1PeZUr1ziDzDrRX" +
            "OP36Fta5S6sY2HKOvIpJatQrvFzBZhJkHOab9cE62C5cr4jqhW5B9m56Au84vzr5m4qHIZN8AAACbSURBVHicY1DAAQ" +
            "JwgDIcYAEOcAYHeI0DMIw6aNRBow4acQ6yynDEilJmhWJFU1b5YkW39gVjRVsa0rCiqhBvrGjUQaMOGnXQyHPQBSddr" +
            "Cjlkg9WZNV4ECsKsr6MFe3wmoYVRR/aiBWNOmjUQaMOGnkO4vnLhxVl/pXGiiT/WWBF7v90sCKd3w5YkfsfUaxo1EGj" +
            "Dhp10IhzEADEIsx5Lx9okgAAAABJRU5ErkJggg=="
        val bytes = android.util.Base64.decode(fixture, android.util.Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        BitmapInputProfile.request(bounds, options)
        val decoded = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        try {
            assertEquals(48, decoded.width)
            assertEquals(32, decoded.height)
            assertFalse(decoded.hasAlpha())
            val table = requireNotNull(BitmapInputProfile.table(decoded.colorSpace))
            val rgb = listOf(
                intArrayOf(12, 253, 14),
                intArrayOf(105, 253, 27),
                intArrayOf(25, 254, 56),
                intArrayOf(71, 254, 44),
                intArrayOf(44, 251, 64),
                intArrayOf(71, 252, 21),
            )
            // D65 -> Bradford PCS D50 -> linear ProPhoto, evaluated from
            // chromaticities independently of Android's transfer functions.
            val expected = listOf(
                floatArrayOf(0.2131084f, 0.8705832f, 0.0540370f),
                floatArrayOf(0.3010403f, 0.8822334f, 0.0601053f),
                floatArrayOf(0.2242471f, 0.8800149f, 0.0878935f),
                floatArrayOf(0.2556947f, 0.8840042f, 0.0741770f),
                floatArrayOf(0.2301764f, 0.8582634f, 0.0976757f),
                floatArrayOf(0.2491875f, 0.8678155f, 0.0564682f),
            )
            // copyPixelsToBuffer() returns the host Skia memory layout,
            // not an Android NDK format identifier. Determine the order from
            // independent opaque primaries, never from the six expected tiles.
            // The JNI path separately gates ANDROID_BITMAP_FORMAT_RGBA_8888.
            assertEquals(Bitmap.Config.ARGB_8888, decoded.config)
            val control = Bitmap.createBitmap(3, 1, Bitmap.Config.ARGB_8888)
            val order = try {
                val colors = intArrayOf(android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.BLUE)
                control.setPixels(colors, 0, 3, 0, 0, 3, 1)
                val bytes = ByteBuffer.allocate(control.byteCount)
                control.copyPixelsToBuffer(bytes)
                val positions = colors.indices.map { i ->
                    assertEquals(255, bytes.get(i * 4 + 3).toInt() and 255)
                    (0..2).single { offset -> (bytes.get(i * 4 + offset).toInt() and 255) == 255 }
                }
                assertTrue(positions == listOf(0, 1, 2) || positions == listOf(2, 1, 0))
                positions
            } finally {
                control.recycle()
            }
            val data = ByteBuffer.allocate(decoded.byteCount)
            decoded.copyPixelsToBuffer(data)
            val samples = rgb.indices.map { i ->
                val x = i * 8 + 4
                val start = decoded.rowBytes * 28 + 4 * x
                val code = IntArray(3) { data.get(start + order[it]).toInt() and 255 }
                assertArrayEquals(rgb[i], code)
                val sample = evaluate(table, code[0], code[1], code[2])
                assertArrayEquals(expected[i], sample, .001f)
                sample.toList()
            }
            assertEquals(6, samples.distinct().size)
        } finally {
            decoded.recycle()
        }
    }

    @Test fun unsupportedAndCancelledPathsDoNotPublishAProfiledBand() {
        assertNull(BitmapInputProfile.table(null))
        for (name in listOf(
            ColorSpace.Named.SRGB, ColorSpace.Named.LINEAR_SRGB, ColorSpace.Named.EXTENDED_SRGB,
            ColorSpace.Named.BT2020_HLG, ColorSpace.Named.BT2020_PQ, ColorSpace.Named.CIE_XYZ,
        )) assertNull(name.toString(), BitmapInputProfile.table(ColorSpace.get(name)))
        val source = Bitmap.createBitmap(9, 13, Bitmap.Config.ARGB_8888, false, p3)
        var calls = 0
        assertFalse(tryOpaqueWideBands(source, 4, { false }) { y, _, _ -> calls++; y == 0 })
        assertEquals(2, calls)
        assertThrows(CancellationException::class.java) {
            tryOpaqueWideBands(source, 4, { true }) { _, _, _ -> error("cancelled") }
        }
        source.setHasAlpha(true)
        assertFalse(tryOpaqueWideBands(source, 4, { false }) { _, _, _ -> error("alpha") })
    }
    @Test fun softwareStripCancellationLeavesSourceAndProfileUntouched() {
        val source = Bitmap.createBitmap(1025, 513, Bitmap.Config.ARGB_8888, false, p3)
        try {
            source.eraseColor(android.graphics.Color.GREEN)
            source.setPixel(0, 0, android.graphics.Color.RED)
            source.setPixel(source.width - 1, source.height - 1, android.graphics.Color.BLUE)
            fun encoded() = ByteBuffer.allocate(source.byteCount).also {
                source.copyPixelsToBuffer(it)
            }.array()
            val original = encoded()
            val terms = requireNotNull(BitmapInputProfile.table(source.colorSpace))
            val target = java.nio.FloatBuffer.allocate(source.width * source.height * 3)
            var rowsRead = 0
            assertThrows(CancellationException::class.java) {
                convertOpaqueWideSdrBands(source, target, terms, { rowsRead == 1 }) { rowsRead++ }
            }
            assertEquals(1, rowsRead)
            assertEquals(0, target.position())
            assertArrayEquals(original, encoded())
            assertEquals(p3, source.colorSpace)
            assertTrue(convertOpaqueWideSdrBands(source, target, terms, { false }))
            // A successfully retried strip sequence rewrites every value including
            // the last short strip. Compare to the existing per-pixel reference.
            bitmapToLinearProPhoto(source, preferProfiledSoftwareBands = false).use { image ->
                image.acquireDataLease().use { lease ->
                    val expected = lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                    assertEquals(expected.remaining(), target.remaining())
                    for(i in 0 until expected.remaining()) {
                        assertEquals(expected.get(i).toRawBits(), target.get(i).toRawBits())
                    }
                }
            }
            assertArrayEquals(original, encoded())
            source.setHasAlpha(true)
            assertFalse(convertOpaqueWideSdrBands(source, target, terms, { false }))
        } finally { source.recycle() }
    }

}
