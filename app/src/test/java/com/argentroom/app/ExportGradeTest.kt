/*
 * Argentroom for Android — private export grades, masks and lease boundaries. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.export.withExportGrade
import com.argentroom.app.look.ColorGrade
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.MaskCompositor
import com.argentroom.app.masks.TierADelta
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ReadOnlyBufferException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.Assert.*
import org.junit.Test

class ExportGradeTest {
    private val native = ByteOrder.nativeOrder()
    private val other = if (native == ByteOrder.LITTLE_ENDIAN) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN

    private fun input(n: Int, direct: Boolean, edges: Boolean = false): ByteBuffer {
        val length = 12 * n + 20
        val pixels = if (direct) ByteBuffer.allocateDirect(length) else ByteBuffer.allocate(length)
        for (i in 0 until length) pixels.put(i, 0x65)
        pixels.position(8)
        pixels.limit(length - 12)
        val f = pixels.order(native).asFloatBuffer()
        val boundaries = floatArrayOf(
            -0f, 0f, -2f, Float.MIN_VALUE, .0031308f, .04045f, .081f, 1f, 1.3f, 8f,
            Float.NEGATIVE_INFINITY, Float.NaN, Float.POSITIVE_INFINITY,
        )
        for (i in 0 until n * 3) {
            f.put(if (edges && i % 47 < boundaries.size) boundaries[i % 47] else ((i * 11939 + 3) and 1023) / 1023f)
        }
        return pixels.order(other)
    }

    private fun bytes(pixels: ByteBuffer): ByteArray =
        ByteArray(pixels.capacity()).also { pixels.duplicate().apply { clear(); get(it) } }

    @Test fun smallAndLowCoreEditsStaySerial() {
        for (cores in listOf(0, 1, 2, 3, 5, 6, 8, 16)) {
            assertEquals(1, ColorGrade.exportLanes(1_999_999, cores))
            val expected = if (cores >= 6) 3 else if (cores >= 3) 2 else 1
            assertEquals(expected, ColorGrade.exportLanes(2_000_000, cores))
            assertEquals(expected, ColorGrade.exportLanes(24_000_000, cores))
        }
    }

    @Test fun splitAndSerialMatchForAllTagsAndBothTransferModes() = runBlocking {
        val w = 257
        val h = 263
        for ((index, tag) in ColorSpace.entries.withIndex()) for (encoded in listOf(false, true)) {
            val direct = index % 2 == 0
            val sat = if (index == 1) 0f else -17f
            val vib = if (index == 1) 0f else 37f
            val gamut = if (index == 2) 0f else 58f
            val reference = input(w * h, direct, edges = true)
            ColorGrade.applyInPlace(reference, w, h, tag, encoded, sat, vib, gamut)
            for (workers in 1..3) {
                val target = input(w * h, direct, edges = true)
                ColorGrade.applyForExport(
                    target, w, h, tag, encoded, sat, vib, gamut, ProcessDispatchers.default, workers,
                )
                assertArrayEquals("$tag encoded=$encoded workers=$workers", bytes(reference), bytes(target))
                assertEquals(8, target.position())
                assertEquals(8 + 12 * w * h, target.limit())
                assertSame(other, target.order())
            }
        }
    }

    @Test fun maskUsesTheFullyGradedImageAndTheConsumerRunsLast() = runBlocking {
        val w = 269
        val h = 251
        val tag = ColorSpace.SRGB
        val original = input(w * h, true)
        val expected = input(w * h, true)
        val reversed = input(w * h, true)
        val adjustments = listOf(
            LocalAdjustment(Mask(invert = true), TierADelta(clarity = 19f, exposureEv = .4f)),
            LocalAdjustment(Mask(invert = true), TierADelta(highlights = -31f, texture = 61f)),
        )
        fun local(b: ByteBuffer) = MaskCompositor.applyInPlace(b, w, h, tag, true, adjustments)
        fun global(b: ByteBuffer) = ColorGrade.applyInPlace(b, w, h, tag, true, 42f, -16f, 21f)
        global(expected); local(expected)
        local(reversed); global(reversed)
        assertFalse(bytes(expected).contentEquals(bytes(reversed)))
        var releases = 0
        var uses = 0
        SimResult.fromExternalBuffer(original, w, h, tag) { releases++ }.use { owner ->
            owner.withExportGrade(true, 42f, -16f, 21f, adjustments, ProcessDispatchers.default, lanes = 3) {
                assertEquals(0, releases)
                assertArrayEquals(bytes(expected), bytes(it))
                uses++
            }
        }
        assertEquals(1, releases)
        assertEquals(1, uses)
    }

    /** Deterministic schedule: workers cannot run until the test explicitly drains them. */
    private class Pending : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        val size get() = tasks.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        fun next() = tasks.removeFirst().run()
        fun drain() { while (tasks.isNotEmpty()) next() }
    }

    @Test fun noEditLaunchesNoChildrenAndDoesNotWriteEvenOnAReadOnlyBuffer() = runBlocking {
        val queue = Pending()
        val data = input(65537, true, edges = true).asReadOnlyBuffer()
        val before = bytes(data)
        ColorGrade.applyForExport(data, 65537, 1, ColorSpace.SRGB, true, 0f, -0f, 0f, queue, 3)
        assertEquals(0, queue.size)
        assertArrayEquals(before, bytes(data))
    }

    @Test fun invalidWindowFailsBeforeAnyBandStarts() = runBlocking {
        val queue = Pending()
        val data = input(103, false)
        val before = bytes(data)
        for (w in listOf(0, -1, 104, Int.MAX_VALUE)) {
            val error = runCatching {
                ColorGrade.applyForExport(
                    data, w, 1, ColorSpace.SRGB, true, 1f, 0f, 0f, queue, 3,
                )
            }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
        }
        assertEquals(0, queue.size)
        assertArrayEquals(before, bytes(data))
    }

    @Test fun cancellationWithWaitingLanesCannotClosePixelsEarlyOrPublishAPartialImage() = runBlocking {
        val queue = Pending()
        val data = input(9001, true)
        val original = bytes(data)
        var releases = 0
        var uses = 0
        val owner = SimResult.fromExternalBuffer(data, 9001, 1, ColorSpace.SRGB) { releases++ }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            owner.use {
                it.withExportGrade(true, 34f, 25f, 21f, emptyList(), queue, lanes = 3) { uses++ }
            }
        }
        val partial: ByteArray
        try {
            assertEquals(3, queue.size)
            queue.next()
            partial = bytes(data)
            assertFalse(original.contentEquals(partial))
            job.cancel()
            owner.close()
            assertEquals(0, releases)
        } finally {
            job.cancel()
            queue.drain()
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, releases)
        assertEquals(0, uses)
        assertArrayEquals(partial, bytes(data))
    }

    @Test fun failedChildStillJoinsTheOthersBeforeReturningTheLease() = runBlocking {
        supervisorScope {
            val queue = Pending()
            val data = input(12007, true).asReadOnlyBuffer()
            var releases = 0
            var uses = 0
            val owner = SimResult.fromExternalBuffer(data, 12007, 1, ColorSpace.SRGB) { releases++ }
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                owner.use {
                    it.withExportGrade(false, 25f, 0f, 0f, emptyList(), queue, lanes = 3) { uses++ }
                }
            }
            try {
                assertEquals(3, queue.size)
                queue.next()
                owner.close()
                assertEquals(0, releases)
            } finally {
                queue.drain()
            }
            val error = runCatching { result.await() }.exceptionOrNull()
            assertTrue(error is ReadOnlyBufferException)
            assertEquals(0, uses)
            assertEquals(1, releases)
        }
    }
}
