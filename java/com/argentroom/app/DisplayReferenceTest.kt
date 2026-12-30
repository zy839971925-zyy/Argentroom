/* Argentroom for Android — exact display references and cropped compare. GPLv3. */
package com.argentroom.app

import com.argentroom.app.render.*
import com.argentroom.engine.IoParams
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class DisplayReferenceTest {
    // Keep the old Float arithmetic independent of the table implementation.
    private fun reference(v: Float): Int {
        val x = v.coerceIn(0f, 1f)
        val c = if (x <= .0031308f) x * 12.92f
            else 1.055f * Math.pow(x.toDouble(), 1.0 / 2.4).toFloat() - .055f
        return (c * 255f + .5f).toInt().coerceIn(0, 255)
    }

    private fun near(v: Float) {
        for (step in -3..3) {
            val x = Float.fromBits(v.toRawBits() + step)
            assertEquals(reference(x), DisplaySrgbByte.encodeClamped(x))
        }
    }

    @Test fun everyByteTransitionMatchesTheOriginalAtItsNearestFloatNeighbours() {
        for (value in 1..255) {
            var a = 0
            var b = 1f.toRawBits()
            while (a + 1 < b) {
                val mid = a + (b - a) / 2
                if (reference(Float.fromBits(mid)) >= value) b = mid else a = mid
            }
            assertEquals(value, reference(Float.fromBits(b)))
            near(Float.fromBits(b))
        }
        for (i in 0..4096) near(i / 4096f)
        near(.0031308f)
    }

    @Test fun unusualFloatCodesAndClippedChannelsMatch() {
        for (x in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1e-35f, -1f, 4f, -0f, .18f)) {
            assertEquals(reference(x), DisplaySrgbByte.encodeClamped(x))
        }
        val rand = Random(634)
        repeat(100_000) {
            val x = if (it % 2 == 0) rand.nextFloat() else Float.fromBits(rand.nextInt())
            assertEquals(reference(x), DisplaySrgbByte.encodeClamped(x))
        }
    }

    private fun source(width: Int, height: Int, closes: AtomicInteger = AtomicInteger()): LinearImage {
        val data = ByteBuffer.allocateDirect(24 + width * height * 12).order(ByteOrder.nativeOrder())
        data.position(12)
        val pixels = data.asFloatBuffer()
        val rng = Random(314)
        repeat(width * height * 3) { pixels.put(rng.nextFloat() * 1.8f - .35f) }
        val result = LinearImage.fromDataLease(
            data = data, width = width, height = height, lease = AutoCloseable { closes.incrementAndGet() },
        )
        data.clear() // Must not change the logical window captured by the image.
        return result
    }

    @Test fun oddCropsRespectTheLogicalBufferAndMatchOldMatrixAndCrop() {
        source(19, 13).use { img ->
            val rgb = img.acquireDataLease().use { it.data.asFloatBuffer().let { f -> FloatArray(19 * 13 * 3).also(f::get) } }
            for (box in listOf(CropBox(0, 0, 19, 13), CropBox(3, 2, 15, 8), CropBox(18, 12, 1, 1))) {
                val old = IntArray(box.width * box.height) { p ->
                    val start = ((p / box.width + box.y0) * 19 + p % box.width + box.x0) * 3
                    val a = rgb[start]; val b = rgb[start + 1]; val c = rgb[start + 2]
                    val r = reference(2.0340429f * a - .7275221f * b - .3065211f * c)
                    val g = reference(-.2289921f * a + 1.2317125f * b - .0027205f * c)
                    val blue = reference(-.0085287f * a - .1532223f * b + 1.1617509f * c)
                    0xFF000000.toInt() or (r shl 16) or (g shl 8) or blue
                }
                assertArrayEquals(old, displayRegionArgb(img, box))
                cropLinearImageBox(img, box).use { assertArrayEquals(old, linearToDisplayArgb(it)) }
            }
            val empty = SpektraParams(
                filmProfile = "cinestill_800t", printProfile = "kodak_2383",
                io = IoParams(crop = true, cropSize = 0f to 0f),
            )
            assertEquals(CropBox(0, 0, 19, 13), beforeFrameBox(img, empty))
        }
    }

    @Test fun cancellationBetweenBandsReleasesTheSourceLease() {
        val closed = AtomicInteger()
        val img = source(16, 65, closed)
        var calls = 0
        try {
            displayRegionArgb(img, CropBox(0, 0, 16, 65)) {
                if (++calls == 3) throw CancellationException("replaced")
            }
            fail("conversion ignored cancellation")
        } catch (_: CancellationException) {
            assertEquals(3, calls)
        } finally {
            img.close()
        }
        assertEquals(1, closed.get())
    }

    @Test fun invalidGeometryAndTruncatedSourcesFailBeforeAllocation() {
        source(7, 3).use { image ->
            for (bad in listOf(CropBox(-1, 0, 1, 1), CropBox(Int.MAX_VALUE, 0, 1, 1),
                    CropBox(6, 0, Int.MAX_VALUE, 1), CropBox(0, 1, 7, 3))) {
                assertThrows(IllegalArgumentException::class.java) { displayRegionArgb(image, bad) }
            }
        }
        LinearImage(ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()), 7, 3).use { image ->
            assertThrows(IllegalArgumentException::class.java) { linearToDisplayArgb(image) }
        }
    }
}
