/*
 * Argentroom for Android — encoded output pixel contract. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.ColorSpace as AndroidColorSpace
import com.argentroom.app.editor.HistogramSamples
import com.argentroom.app.editor.classifyClipping
import com.argentroom.app.editor.computeClipMask
import com.argentroom.app.editor.computeHistogram
import com.argentroom.app.export.ColorManagement
import com.argentroom.app.export.OutputSharpen
import com.argentroom.app.export.computeProofStats
import com.argentroom.app.export.countClipped
import com.argentroom.app.export.sharpenBitmapInPlace
import com.argentroom.app.export.sharpenRow
import com.argentroom.app.export.sharpenRows
import com.argentroom.app.render.packToArgb
import com.argentroom.app.render.simResultToBitmap
import com.argentroom.app.render.withEncodedBitmapBands
import com.argentroom.app.render.withEncodedBitmapRows
import com.argentroom.engine.ColorSpace
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Native graphics, not a fake that stores the sRGB arguments passed to setPixels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EncodedBitmapRowsTest {
    private val spaces = listOf(
        ColorSpace.SRGB, ColorSpace.ADOBE_RGB, ColorSpace.PROPHOTO,
        ColorSpace.REC2020, ColorSpace.LINEAR_SRGB,
    )

    private fun tag(space: ColorSpace) = AndroidColorSpace.get(
        AndroidColorSpace.Named.valueOf(requireNotNull(ColorManagement.displayColorSpaceName(space))),
    )

    private fun samples(width: Int, height: Int) = FloatArray(width * height * 3) { i ->
        when (i % 281) {
            0 -> 1.5f
            1 -> -0.5f
            2 -> Float.NaN
            3 -> Float.POSITIVE_INFINITY
            4 -> Float.NEGATIVE_INFINITY
            else -> ((i * 5743 + 7) and 255) / 255f
        }
    }

    // Heap buffer forces the Kotlin packer even in a process with JNI available.
    private fun buffer(rgb: FloatArray): ByteBuffer =
        ByteBuffer.allocate(12 + rgb.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).apply {
            position(12)
            asFloatBuffer().put(rgb)
        }

    private fun raw(bitmap: Bitmap): ByteArray {
        val bytes = ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(bytes)
        // Padding has no pixel meaning. Native graphics hosts may even have a
        // different byte order than a device; compare to a like-config bitmap.
        val row = bitmap.width * 4
        return ByteArray(row * bitmap.height).also { packed ->
            for (y in 0 until bitmap.height) {
                val start = y * bitmap.rowBytes
                bytes.array().copyInto(packed, y * row, start, start + row)
            }
        }
    }

    @Test fun alreadyEncodedSamplesAndSharpeningNeverRoundTripThroughSrgb() {
        val w = 29
        val h = 31
        val floats = samples(w, h)
        val colors = IntArray(w * h)
        packToArgb(floats, colors, colors.size)
        val ref = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            ref.setPixels(colors, 0, w, 0, 0, w, h)
            val before = raw(ref)
            sharpenBitmapInPlace(ref, OutputSharpen.HIGH)
            val sharpened = raw(ref)
            for (space in spaces) {
                val data = buffer(floats)
                val bitmap = simResultToBitmap(data, w, h, space)
                try {
                    assertEquals(12, data.position())
                    assertEquals(tag(space).id, bitmap.colorSpace?.id)
                    assertArrayEquals("encoded $space", before, raw(bitmap))
                    sharpenBitmapInPlace(bitmap, OutputSharpen.HIGH)
                    assertArrayEquals("sharpened $space", sharpened, raw(bitmap))
                    assertEquals(tag(space).id, bitmap.colorSpace?.id)
                    // Exercise API 26–28's no-retag implementation on the same samples.
                    withEncodedBitmapBands(bitmap, writable = true) { rows ->
                        rows.writeBand(0, colors, h)
                        assertArrayEquals("legacy $space", before, raw(bitmap))
                        sharpenRows(w, h, OutputSharpen.HIGH.amount, rows::read, rows::write)
                    }
                    assertArrayEquals("legacy sharpened $space", sharpened, raw(bitmap))
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            ref.recycle()
        }
    }

    @Test fun largeSharpenKeepsBothTheScalarBytesAndTheActualColorTag() {
        val w = 1024
        val h = 257
        val floats = samples(w, h)
        val colors = IntArray(w * h)
        packToArgb(floats, colors, colors.size)
        val ref = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            ref.setPixels(colors, 0, w, 0, 0, w, h)
            val before = raw(ref)
            val rows = Array(h) { y -> colors.copyOfRange(y * w, (y + 1) * w) }
            val out = IntArray(w)
            for (y in rows.indices) {
                sharpenRow(rows[maxOf(y - 1, 0)], rows[y], rows[minOf(y + 1, h - 1)],
                    out, w, OutputSharpen.HIGH.amount)
                ref.setPixels(out, 0, w, 0, y, w, 1)
            }
            val expected = raw(ref)
            for (space in spaces) {
                val image = simResultToBitmap(buffer(floats), w, h, space)
                try {
                    sharpenBitmapInPlace(image, OutputSharpen.NONE)
                    assertArrayEquals("unchanged $space", before, raw(image))
                    sharpenBitmapInPlace(image, OutputSharpen.HIGH)
                    assertArrayEquals("scalar $space", expected, raw(image))
                    assertEquals(tag(space).id, image.colorSpace?.id)
                } finally {
                    image.recycle()
                }
            }
        } finally {
            ref.recycle()
        }
    }

    @Test fun clippingProofAndHistogramReadTheFileChannelsAcrossAShortLastStrip() {
        val w = 127
        val h = 1033
        val floats = samples(w, h)
        val colors = IntArray(w * h)
        packToArgb(floats, colors, colors.size)
        val reference = computeHistogram(HistogramSamples(colors))
        val clipped = countClipped(colors)
        val bitmap = simResultToBitmap(buffer(floats), w, h, ColorSpace.PROPHOTO)
        try {
            val unmodified = raw(bitmap)
            withEncodedBitmapRows(bitmap) { rows ->
                val tail = IntArray((h - 1) * w)
                rows.readBand(1, tail, h - 1)
                assertArrayEquals(colors.copyOfRange(w, colors.size), tail)
                assertThrows(IllegalArgumentException::class.java) { rows.readBand(0, tail, h) }
                assertThrows(IllegalArgumentException::class.java) { rows.readBand(h - 1, tail, 2) }
            }
            runBlocking {
                val hist = checkNotNull(computeHistogram(bitmap, Dispatchers.Unconfined))
                assertArrayEquals(reference.r, hist.r)
                assertArrayEquals(reference.g, hist.g)
                assertArrayEquals(reference.b, hist.b)
                val proof = checkNotNull(computeProofStats(bitmap, Dispatchers.Unconfined))
                assertEquals(clipped, proof.clipped)
                assertEquals(w * h, proof.total)
                val mask = checkNotNull(computeClipMask(bitmap, Dispatchers.Unconfined))
                try {
                    val pixels = IntArray(w * h)
                    mask.getPixels(pixels, 0, w, 0, 0, w, h)
                    assertEquals(clipped, pixels.count { it ushr 24 != 0 })
                    val expected = IntArray(colors.size)
                    classifyClipping(colors, expected)
                    assertTrue(pixels.indices.all { (pixels[it] ushr 24) == (expected[it] ushr 24) })
                } finally {
                    mask.recycle()
                }
            }
            assertArrayEquals(unmodified, raw(bitmap))
            assertEquals(tag(ColorSpace.PROPHOTO).id, bitmap.colorSpace?.id)
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun restrictedWindowAndFailureCannotPublishAShortOrMistaggedFrame() {
        val w = 13
        val h = 17
        val data = buffer(samples(w, h))
        val direct = ByteBuffer.allocateDirect(data.capacity()).apply {
            position(data.position())
            limit(data.limit() - 1)
        }
        assertThrows(IllegalArgumentException::class.java) { simResultToBitmap(direct, w, h) }
        val bitmap = simResultToBitmap(data, w, h, ColorSpace.REC2020)
        try {
            val unmodified = raw(bitmap)
            assertThrows(IllegalStateException::class.java) {
                withEncodedBitmapRows(bitmap, writable = true) { error("cancelled") }
            }
            assertThrows(IllegalStateException::class.java) {
                withEncodedBitmapRows(bitmap) { it.write(0, IntArray(w)) }
            }
            assertArrayEquals(unmodified, raw(bitmap))
            assertEquals(tag(ColorSpace.REC2020).id, bitmap.colorSpace?.id)
        } finally {
            bitmap.recycle()
        }
    }
}
