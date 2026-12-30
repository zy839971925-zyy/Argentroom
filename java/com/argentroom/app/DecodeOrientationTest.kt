/* Argentroom for Android — integer EXIF + user turns, no interpolation. GPLv3. */
package com.argentroom.app

import com.argentroom.app.editor.ExifOrientation
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.editor.orientedForDecode
import com.argentroom.engine.LinearImage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class DecodeOrientationTest {
    // TIFF tags directly, not a second call to the production mapping or composition.
    private fun reference(src: IntArray, w: Int, h: Int, tag: Int, manual: SourceRotation): IntArray {
        val out = IntArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            val a = w - 1 - x
            val b = h - 1 - y
            var u = when (tag) { 1, 4 -> x; 2, 3 -> a; 5, 8 -> y; 6, 7 -> b; else -> error("tag") }
            var v = when (tag) { 1, 2 -> y; 3, 4 -> b; 5, 6 -> x; 7, 8 -> a; else -> error("tag") }
            var dx = if (tag >= 5) h else w
            var dy = if (tag >= 5) w else h
            repeat(manual.degrees / 90) {
                val next = dy - 1 - v
                v = u
                u = next
                val swap = dx
                dx = dy
                dy = swap
            }
            for (c in 0..2) out[(v * dx + u) * 3 + c] = src[(y * w + x) * 3 + c]
        }
        return out
    }

    // RGB32F only. Include signed zero, scene values above white, infinities, a
    // subnormal and distinct NaN payloads. Every other word identifies its location.
    private val specials = intArrayOf(0, Int.MIN_VALUE, 24.5f.toRawBits(), (-.5f).toRawBits(),
        0x7f800000, -0x800000, 1, 0x7fc00123, 0x7f80000a)

    private fun check(w: Int, h: Int, tag: Int, manual: SourceRotation, workers: Int) {
        val src = IntArray(3 * w * h) { i -> if (i < specials.size) specials[i] else i * 0x1234567 }
        val pad = 12
        val size = src.size * 4
        val buf = ByteBuffer.allocateDirect(size + 2 * pad).order(ByteOrder.nativeOrder())
        buf.putInt(0, 8123)
        buf.putInt(pad + size, 4312)
        buf.position(pad)
        buf.asIntBuffer().put(src)
        val closed = AtomicInteger()
        val original = LinearImage.fromDataLease(buf, w, h, "Display P3", AutoCloseable { closed.incrementAndGet() })
        buf.clear() // Mutating this view must not move the decoder's frozen window.
        val result = original.orientedForDecode(ExifOrientation.fromExif(tag), manual, workers)
        try {
            val swap = (tag >= 5) != (manual.degrees % 180 == 90)
            assertEquals(if (swap) h else w, result.width)
            assertEquals(if (swap) w else h, result.height)
            assertEquals("Display P3", result.colorSpace)
            assertEquals(if (tag == 1 && manual == SourceRotation.NONE) 0 else 1, closed.get())
            val actual = IntArray(src.size)
            result.acquireDataLease().use {
                assertFalse(it.data.isReadOnly)
                if (original !== result) assertEquals(size, it.data.remaining())
                it.data.asIntBuffer().get(actual)
            }
            assertArrayEquals("tag=$tag $manual ${w}x$h / $workers", reference(src, w, h, tag, manual), actual)
            assertEquals(8123, buf.getInt(0))
            assertEquals(4312, buf.getInt(pad + size))
        } finally {
            result.close()
            original.close()
        }
        assertEquals(1, closed.get())
    }

    @Test fun allEightOrientationsAndUserStepsMatchIndependentCoordinates() {
        for (tag in 1..8) for (turn in SourceRotation.entries) {
            for ((w, h) in listOf(1 to 1, 1 to 17, 18 to 1, 7 to 4, 63 to 65, 64 to 64, 65 to 129)) {
                check(w, h, tag, turn, 1)
            }
            check(133, 67, tag, turn, 8)
        }
    }

    @Test fun panoramaReversalsCrossTheBoundedScratchWindow() {
        for (w in listOf(8191, 8192, 8193, 16397)) {
            for (tag in 2..4) check(w, 3, tag, SourceRotation.NONE, 2)
        }
    }

    @Test fun opposingTurnsReuseOnlyACompleteWritableOwnedDecode() {
        for (tag in listOf(3, 6, 8)) for (readonly in listOf(false, true)) {
            val closed = AtomicInteger()
            val buffer = ByteBuffer.allocateDirect(72).order(ByteOrder.nativeOrder())
            buffer.putInt(16, 0x7f80000a)
            val view = if (readonly) buffer.asReadOnlyBuffer().order(ByteOrder.nativeOrder()) else buffer
            val image = LinearImage.fromDataLease(view, 3, 2, lease = AutoCloseable { closed.incrementAndGet() })
            val exif = ExifOrientation.fromExif(tag)
            val undo = SourceRotation.fromDegrees(-exif.rotation.degrees)
            val output = image.orientedForDecode(exif, undo)
            try {
                if (readonly) assertNotSame(image, output) else assertSame(image, output)
                assertEquals(if (readonly) 1 else 0, closed.get())
                output.acquireDataLease().use {
                    assertFalse(it.data.isReadOnly)
                    assertEquals(0x7f80000a, it.data.getInt(16))
                }
            } finally {
                output.close()
                image.close()
            }
            assertEquals(1, closed.get())
        }
    }

    @Test fun cancellingTurnsStillCheckWindowAndCancellationAndReleaseExactlyOnce() {
        val exif = ExifOrientation.fromExif(6)
        for (size in listOf(8, 12)) {
            val closed = AtomicInteger()
            val bytes = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
            val image = LinearImage.fromDataLease(bytes, 1, 1, lease = AutoCloseable { closed.incrementAndGet() })
            var calls = 0
            val failure = runCatching {
                image.orientedForDecode(exif, SourceRotation.CW270, workers = 1) { ++calls > 1 }
            }.exceptionOrNull()
            if (size == 8) assertTrue(failure is IllegalArgumentException)
            else assertTrue(failure is CancellationException)
            assertEquals(1, closed.get())
            image.close()
            assertEquals(1, closed.get())
        }
    }

    @Test fun mirroredWorkerFailureNeverPublishesAndAnExistingLeaseSurvivesTheJoin() {
        val caller = Thread.currentThread()
        for (tag in listOf(2, 4, 5, 7)) {
            val closed = AtomicInteger()
            val buf = ByteBuffer.allocateDirect(513 * 95 * 12).order(ByteOrder.nativeOrder())
            val image = LinearImage.fromDataLease(buf, 513, 95, lease = AutoCloseable { closed.incrementAndGet() })
            val hold = image.acquireDataLease()
            try {
                assertThrows(CancellationException::class.java) {
                    image.orientedForDecode(ExifOrientation.fromExif(tag), SourceRotation.CW180, 3) {
                        Thread.currentThread() !== caller
                    }
                }
                assertThrows(IllegalStateException::class.java) { image.acquireDataLease() }
                assertEquals(0, closed.get())
            } finally {
                hold.close()
                image.close()
            }
            assertEquals(1, closed.get())
        }
    }
}
