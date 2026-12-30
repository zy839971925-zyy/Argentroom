/* Argentroom for Android — concurrency and real sampled-image regression tests. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.argentroom.app.library.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryPreviewCacheTest {
    private fun pixel(size: Int = 8) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    private val frame = BrowseFrame("content://Example.Provider/A.jpg", false, 66L, LibraryRevision(42L))
    private val key = LibraryPreviewKey(frame, 320)
    private val media = key.copy(frame = frame.copy(revision = LibraryRevision(42L, 1L, "v", "external_primary")))

    @Test fun onlyIdenticalRevisionSizeTypeAndEdgeSharePixels() = runBlocking {
        val cache = LibraryPreviewCache(4096)
        val bitmap = pixel()
        assertSame(bitmap, cache.load(key, Dispatchers.IO) { bitmap })
        assertSame(bitmap, cache.load(key, Dispatchers.IO) { error("unexpected decode") })
        assertNull(cache.cached(key.copy(frame = frame.copy(raw = true))))
        assertNull(cache.cached(key.copy(frame = frame.copy(sizeBytes = 65L))))
        assertNull(cache.cached(key.copy(frame = frame.copy(revision = LibraryRevision(43L)))))
        assertNull(cache.cached(key.copy(frame = frame.copy(uri = frame.uri.lowercase()))))
        assertNull(cache.cached(key.copy(edge = 1080)))
        val unknown = key.copy(frame = frame.copy(revision = null))
        assertSame(bitmap, cache.load(unknown, Dispatchers.IO) { bitmap })
        assertNull(cache.cached(unknown))
    }

    @Test fun reuseCountsTheBackingAllocationAndEvictionDoesNotRecycleVisibleImages() = runBlocking {
        val cache = LibraryPreviewCache(256)
        val huge = pixel(128).apply { reconfigure(4, 4, Bitmap.Config.ARGB_8888) }
        assertTrue(huge.byteCount <= 256)
        assertTrue(huge.allocationByteCount > 256)
        cache.load(key, Dispatchers.IO) { huge }
        assertNull(cache.cached(key))
        val first = pixel()
        cache.load(key, Dispatchers.IO) { first }
        assertSame(first, cache.cached(key))
        cache.load(media, Dispatchers.IO) { pixel() }
        assertNull(cache.cached(key))
        assertFalse(first.isRecycled)
    }

    @Test fun firstReaderCancellingDoesNotCancelAVisibleSecondReader() = runBlocking {
        val cache = LibraryPreviewCache(4096)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val calls = AtomicInteger()
        val expected = pixel()
        val one = async(start = CoroutineStart.UNDISPATCHED) {
            cache.load(key, Dispatchers.IO) { signal ->
                calls.incrementAndGet()
                started.countDown()
                check(resume.await(8, TimeUnit.SECONDS))
                signal.throwIfCanceled()
                expected
            }
        }
        try {
            check(started.await(8, TimeUnit.SECONDS))
            val two = async(start = CoroutineStart.UNDISPATCHED) {
                cache.load(key, Dispatchers.IO) { error("a second decode was started") }
            }
            one.cancelAndJoin()
            resume.countDown()
            assertSame(expected, two.await())
            assertSame(expected, cache.cached(key))
            assertEquals(1, calls.get())
        } finally {
            resume.countDown()
        }
    }

    @Test fun cancellingTheLastReaderReleasesABlockedProviderAndDoesNotPublish() = runBlocking {
        val cache = LibraryPreviewCache(4096)
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val done = CountDownLatch(1)
        val late = pixel()
        val request = async(start = CoroutineStart.UNDISPATCHED) {
            cache.load(key, Dispatchers.IO) { signal ->
                signal.setOnCancelListener { cancelled.countDown() }
                started.countDown()
                try {
                    check(cancelled.await(8, TimeUnit.SECONDS))
                    late
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(started.await(8, TimeUnit.SECONDS))
        request.cancelAndJoin()
        assertTrue(done.await(8, TimeUnit.SECONDS))
        assertNull(cache.cached(key))
        val replacement = pixel()
        assertSame(replacement, cache.load(key, Dispatchers.IO) { replacement })
        assertSame(replacement, cache.cached(key))
    }

    @Test fun revocationForgetsOnlyMediaStoreAndRejectsAnInFlightResult() = runBlocking {
        val cache = LibraryPreviewCache(4096)
        val safe = pixel()
        cache.load(key, Dispatchers.IO) { safe }
        cache.load(media, Dispatchers.IO) { pixel() }
        val other = media.copy(edge = 1200)
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val request = async(start = CoroutineStart.UNDISPATCHED) {
            cache.load(other, Dispatchers.IO) { signal ->
                signal.setOnCancelListener { cancelled.countDown() }
                started.countDown()
                check(cancelled.await(8, TimeUnit.SECONDS))
                pixel()
            }
        }
        assertTrue(started.await(8, TimeUnit.SECONDS))
        cache.forgetMediaStore()
        request.join()
        assertTrue(request.isCancelled)
        assertTrue(cancelled.await(8, TimeUnit.SECONDS))
        assertSame(safe, cache.cached(key))
        assertNull(cache.cached(media))
        assertNull(cache.cached(other))
    }

    @Test fun unpublishedLateProviderPixelsAreReleasedAfterLastReaderCancels() = runBlocking {
        val cache = LibraryPreviewCache(16 * 1024 * 1024)
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        try {
            var cancelledBytes = 0L
            repeat(8) { n ->
                val started = CountDownLatch(1)
                val cancelled = CountDownLatch(1)
                val late = pixel(960)
                val k = key.copy(edge = 1000 + n)
                cancelledBytes += late.allocationByteCount
                val request = async(start = CoroutineStart.UNDISPATCHED) {
                    cache.load(k, io) { signal ->
                        signal.setOnCancelListener { cancelled.countDown() }
                        started.countDown()
                        check(cancelled.await(8, TimeUnit.SECONDS))
                        late  // Simulates a native/provider decode that completed during cancellation.
                    }
                }
                assertTrue(started.await(8, TimeUnit.SECONDS))
                request.cancelAndJoin()
                withContext(io) {} // same executor barrier: the actual decode and delivery are over
                assertNull(cache.cached(k))
                assertTrue("Unpublished native bitmap $n has no readers", late.isRecycled)
            }
            println("Unpublished private decode bytes deterministically retired: $cancelledBytes")
        } finally { io.close() }
    }

    @Test fun cancellationAfterDecodeBeforeFirstDeliveryRetiresOnlyUnpublishedPixels() = runBlocking {
        val cache = LibraryPreviewCache(16 * 1024 * 1024)
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val finishedDecode = CountDownLatch(1)
        val late = pixel(512)
        try {
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                cache.load(key, io) {
                    // Worker has a value, but this runBlocking thread will stay inside the
                    // latch until an executor barrier says there is no further decode work.
                    executor.submit { finishedDecode.countDown() }
                    late
                }
            }
            assertTrue(finishedDecode.await(8, TimeUnit.SECONDS))
            request.cancelAndJoin()
            withContext(io) {}
            assertTrue(late.isRecycled)
            assertNull(cache.cached(key))
            val visible = pixel()
            assertSame(visible, cache.load(key, io) { visible })
            assertFalse(visible.isRecycled)
        } finally { io.close() }
    }

    @Test fun revokedFlightReleasesNeverExposedPixelsButNotPreviouslyDisplayedMedia() = runBlocking {
        val cache = LibraryPreviewCache(16 * 1024 * 1024)
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val oldVisible = pixel()
        val savedSaf = pixel()
        val late = pixel(512)
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val other = media.copy(edge = 1024)
        try {
            assertSame(oldVisible, cache.load(media, io) { oldVisible })
            assertSame(savedSaf, cache.load(key, io) { savedSaf })
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                cache.load(other, io) { signal ->
                    signal.setOnCancelListener { cancelled.countDown() }
                    started.countDown()
                    check(cancelled.await(8, TimeUnit.SECONDS))
                    late
                }
            }
            assertTrue(started.await(8, TimeUnit.SECONDS))
            cache.forgetMediaStore()
            request.join()
            withContext(io) {}
            assertTrue(late.isRecycled)
            assertFalse(oldVisible.isRecycled)
            assertNull(cache.cached(media))
            assertNull(cache.cached(other))
            assertSame(savedSaf, cache.cached(key))
            assertFalse(savedSaf.isRecycled)
        } finally { io.close() }
    }

    @Test fun galleryRevocationDoesNotForgetASafFolder() {
        val old = PhotoBrowse.frames
        try {
            PhotoBrowse.frames = listOf(frame)
            PhotoBrowse.forgetMediaStore()
            assertEquals(listOf(frame), PhotoBrowse.frames)
            PhotoBrowse.frames = listOf(media.frame)
            PhotoBrowse.forgetMediaStore()
            assertTrue(PhotoBrowse.frames.isEmpty())
        } finally {
            PhotoBrowse.frames = old
        }
    }

    @Test fun replacingTheFileAtAnExistingUriReplacesTheDisplayedPixels() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val file = File.createTempFile("library", ".png", app.cacheDir)
        val uri = Uri.fromFile(file).toString()
        fun write(color: Int) {
            val bitmap = pixel(128).apply { eraseColor(color) }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
        fun slide(revision: Long, edge: Int) = LibraryPreviewKey(
            BrowseFrame(uri, false, 500, LibraryRevision(revision)), edge,
        )
        try {
            write(Color.RED)
            val first = checkNotNull(SlideshowFrames.load(app, slide(1, 64)))
            assertEquals(64, first.width)
            assertEquals(Color.RED, first.getPixel(2, 2))
            write(Color.BLUE)
            val second = checkNotNull(SlideshowFrames.load(app, slide(2, 64)))
            assertNotSame(first, second)
            assertEquals(Color.BLUE, second.getPixel(2, 2))
            assertEquals(Color.RED, first.getPixel(2, 2))
            val large = checkNotNull(SlideshowFrames.load(app, slide(2, 128)))
            assertEquals(128, large.width)
        } finally {
            file.delete()
        }
    }
}
