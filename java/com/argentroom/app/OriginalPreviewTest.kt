/* Argentroom for Android — compare identity, supersession and ownership. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import com.argentroom.app.render.*
import com.argentroom.engine.IoParams
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import com.argentroom.libraw.WhiteBalance
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OriginalPreviewTest {
    private val cache = DecodedSourceCache()
    private val ticket = cache.beginRequest(
        DecodedSourceCache.Request(
            uri = "content://item/One", kind = "RAW", authorizationRequired = false,
            whiteBalance = WhiteBalance.AS_SHOT, temperature = 5500f, tint = 0f,
            creativeTemp = 0f, creativeTint = 0f, filmBalance = "", rotationDegrees = 0, maxEdge = 640,
        ),
    )
    private val key = GradeCache.Key(
        engineParams = SpektraParams(filmProfile = "cinestill_800t", printProfile = "kodak_2383"),
        decode = GradeCache.DecodeKey(
            uri = "content://item/One", kind = "RAW", whiteBalance = WhiteBalance.AS_SHOT,
            temperature = 5500f, tint = 0f, creativeTemp = 0f, creativeTint = 0f,
            filmBalance = "", rotationDegrees = 0, maxEdge = 640,
        ),
    )
    private val differentLook = key.copy(engineParams = key.engineParams.copy(filmProfile = "kodak_vision3_500t"))
    private val closes = AtomicInteger()
    private val allocated = mutableListOf<Bitmap>()

    private fun frame(value: Float): LinearImage {
        val data = ByteBuffer.allocateDirect(8 * 6 * 12).order(ByteOrder.nativeOrder())
        val buffer = data.asFloatBuffer()
        repeat(8 * 6 * 3) { buffer.put(value) }
        return LinearImage.fromDataLease(data, 8, 6, lease = AutoCloseable { closes.incrementAndGet() })
    }

    private fun crop(center: Float) = key.copy(engineParams = key.engineParams.copy(
        io = IoParams(crop = true, cropCenter = center to .5f, cropSize = .5f to .5f),
    ))

    private fun prepare(next: GradeCache.Key, visible: OriginalPreview? = null, check: () -> Unit = {}) =
        checkNotNull(cache.acquire(ticket)).use { source ->
            OriginalPreview.prepare(source, next, visible, check).also { allocated += it.bitmap }
        }

    private fun bitmap() = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).also { allocated += it }

    @Before fun start() { assertTrue(cache.publish(ticket, frame(.2f))) }
    @After fun finish() {
        cache.invalidate()
        allocated.forEach { if (!it.isRecycled) it.recycle() }
    }

    @Test fun proofCanPinOnlyTheActuallyDisplayedFrameEvenWhenTheUriIsReused() {
        val visible = prepare(key)
        val uri = checkNotNull(key.decode.uri)
        assertNull(visible.proofFrame(uri, 1L))
        visible.markSettled(1L)
        assertNull(visible.proofFrame(uri, 2L)) // mid-debounce
        val identity = checkNotNull(visible.proofFrame(uri, 1L))
        assertNull(visible.proofFrame(uri.lowercase(), 1L))
        val reader = checkNotNull(cache.acquire(identity))
        try {
            assertTrue(cache.isCurrent(ticket))
            assertTrue(cache.publish(ticket, frame(.4f)))
            assertNull(visible.proofFrame(uri, 1L))
            assertNull(cache.acquire(identity))
            assertEquals(0, closes.get())
            val next = prepare(key, visible)
            next.markSettled(2L)
            assertNull(next.proofFrame(uri, 1L))
            assertNotSame(identity, checkNotNull(next.proofFrame(uri, 2L)))
            next.bitmap.recycle()
            assertNull(next.proofFrame(uri, 2L))
        } finally {
            reader.close()
        }
        assertEquals(1, closes.get())
    }

    @Test fun filmChangeBorrowsPixelsButRebindsTheGradeKey() {
        val visible = prepare(key)
        var checkpoints = 0
        val next = prepare(differentLook, visible) { ++checkpoints }
        assertSame(visible.bitmap, next.bitmap)
        assertEquals(1, checkpoints) // no second conversion
        assertFalse(visible.canRegrade(differentLook))
        assertTrue(next.canRegrade(differentLook))
        assertFalse(next.canRegrade(key))
    }

    @Test fun cropsAreMatchedByActualPixelBoxNotApproximateFloatCenter() {
        val visible = prepare(crop(.5f))
        assertEquals(4, visible.bitmap.width)
        assertEquals(4, visible.bitmap.height)
        val sameRectangle = prepare(crop(.5001f), visible)
        assertSame(visible.bitmap, sameRectangle.bitmap)
        assertNotSame(visible.bitmap, prepare(crop(.75f), visible).bitmap)
        val full = prepare(key, visible)
        assertEquals(8, full.bitmap.width)
        assertEquals(6, full.bitmap.height)
        assertNotSame(visible.bitmap, full.bitmap)
    }

    @Test fun aReplacedSourceOrDifferentDecodeCannotBorrow() {
        val visible = prepare(key)
        for (other in listOf(
            key.decode.copy(uri = "content://item/one"),
            key.decode.copy(maxEdge = 2048),
            key.decode.copy(creativeTemp = 50f),
            key.decode.copy(rotationDegrees = 90),
        )) {
            val changed = key.copy(decode = other)
            assertFalse(visible.canRegrade(changed))
            assertNotSame(visible.bitmap, prepare(changed, visible).bitmap)
        }
        val old = visible.bitmap.getPixel(0, 0)
        assertTrue(cache.publish(ticket, frame(.9f))) // same ticket and URI; new bytes
        assertEquals(1, closes.get()) // the displayed frame must not pin a decoded allocation
        assertFalse(visible.canRegrade(key))
        val next = prepare(key, visible)
        assertNotSame(visible.bitmap, next.bitmap)
        assertNotEquals(old, next.bitmap.getPixel(0, 0))
        cache.invalidate()
        assertFalse(next.canRegrade(key))
        assertEquals(2, closes.get())
    }

    @Test fun rejectingAReusedSubmissionDoesNotRecycleTheVisibleBitmap() {
        val visible = prepare(key)
        val borrowed = prepare(differentLook, visible)
        val oldResult = SettledPreview(borrowed, bitmap(), visible)
        oldResult.discard()
        oldResult.discard()
        assertTrue(oldResult.after.isRecycled)
        assertFalse(visible.bitmap.isRecycled)
        val fresh = prepare(crop(.25f), visible)
        val staleResult = SettledPreview(fresh, bitmap(), visible)
        staleResult.discard()
        staleResult.discard()
        assertTrue(fresh.bitmap.isRecycled)
        assertTrue(staleResult.after.isRecycled)
        assertFalse(visible.bitmap.isRecycled)
        assertFalse(fresh.canRegrade(crop(.25f)))
        assertNotSame(fresh.bitmap, prepare(crop(.25f), fresh).bitmap)
    }

    @Test fun cancellingBeforeBorrowOrDuringConversionLeavesTheCurrentOriginalIntact() {
        val visible = prepare(key)
        assertThrows(CancellationException::class.java) {
            prepare(differentLook, visible) { throw CancellationException() }
        }
        var calls = 0
        assertThrows(CancellationException::class.java) {
            prepare(crop(.75f), visible) { if (++calls == 3) throw CancellationException() }
        }
        assertTrue(visible.canRegrade(key))
        assertFalse(visible.bitmap.isRecycled)
        cache.invalidate()
        assertEquals(1, closes.get())
    }
}
