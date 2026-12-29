/*
 * Argentroom for Android — bounded, revision-aware thumbnail work. GPLv3.
 * URI spelling is part of a document identity. Never normalize it here.
 */
package com.argentroom.app.library

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import android.util.LruCache
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * DATE_TAKEN is a sorting hint, not a version. MediaStore generations are relative to
 * one volume and database version. If that pair is unavailable (or access is partial),
 * only reuse a decode within the same listing. A scope holds no cursor, URI or photo.
 */
internal data class LibraryRevision(
    val modifiedMs: Long,
    val generation: Long? = null,
    val volumeVersion: String? = null,
    val mediaVolume: String? = null,
    val listing: ListingScope? = null,
) {
    class ListingScope
    val known get() = listing != null || modifiedMs > 0L || (generation != null && volumeVersion != null)
}

internal data class LibraryPreviewKey(val frame: BrowseFrame, val edge: Int)

/** Window/raster size is not a different photograph. Only a known
 * source revision may carry pixels across that size change. */
internal fun sameLibraryPreviewSource(old:LibraryPreviewKey,next:LibraryPreviewKey):Boolean =
    old.frame==next.frame&&old.frame.revision?.known==true

/** Keep the cancellation hook installed while a provider is blocked in query/open. */
internal suspend fun <T> readFromProvider(io: CoroutineDispatcher, read: (CancellationSignal) -> T): T =
    withContext(io) {
        suspendCancellableCoroutine { waiter ->
            val signal = CancellationSignal()
            waiter.invokeOnCancellation { signal.cancel() }
            if (waiter.isActive) waiter.resumeWith(runCatching { read(signal) })
        }
    }

internal fun <T> ContentResolver.readPreviewStream(
    uri: Uri,
    signal: CancellationSignal,
    read: (InputStream) -> T,
): T? {
    signal.throwIfCanceled()
    return openAssetFileDescriptor(uri, "r", signal)?.use { file -> file.createInputStream().use(read) }
}

/**
 * The filmstrip, grid and swipe neighbours can all ask for the same pixels. Lease a
 * single decode until its last reader goes away. The first reader is not the owner:
 * cancelling that tile must not cancel a second visible tile. A native decode
 * finishing after cancellation may still return a private bitmap. Retire only
 * that never-published value, including the prompt cancellation interval before
 * its first reader receives it. Eviction/revocation never recycles a bitmap
 * which the UI could already be drawing.
 */
internal class LibraryPreviewCache(private val maxBytes: Int) {
    private class Flight {
        lateinit var image: Deferred<Bitmap?>
        var readers = 0
        // All fields are guarded by flights. Decoders hand us new private
        // bitmaps, not values borrowed from a UI/cache.
        var privatePixels: Bitmap? = null
        var exposed = false
        var closed = false
    }

    private val workers = CoroutineScope(SupervisorJob())
    private val permits = Semaphore(3)
    private val flights = HashMap<LibraryPreviewKey, Flight>()
    private val cache = object : LruCache<LibraryPreviewKey, Bitmap>(maxBytes) {
        override fun sizeOf(key: LibraryPreviewKey, value: Bitmap): Int = value.allocationByteCount
    }

    fun cached(key: LibraryPreviewKey): Bitmap? = cache.get(key)?.takeUnless { it.isRecycled }

    /** A lost decode may return even after the provider's cancel signal. */
    private fun completed(flight: Flight, pixels: Bitmap?): Bitmap? {
        if (pixels == null) return null
        val discard = synchronized(flights) {
            if (flight.closed) true
            else {
                flight.privatePixels = pixels
                false
            }
        }
        if (discard) {
            if (!pixels.isRecycled) pixels.recycle()
            return null
        }
        return pixels
    }

    /** Caller holds flights. Drop only a decode that was never exposed to any
     * reader, including an independent caller of cached(). Recycle outside
     * this monitor; closing a flight also rejects future native completions. */
    private fun closeFlight(flight: Flight): Bitmap? {
        flight.closed = true
        val orphan = if (flight.exposed) null else flight.privatePixels
        flight.privatePixels = null
        return orphan
    }

    /** [decode] transfers ownership of a fresh private result (or null).
     * All production decoder paths produce new embedded/provider/sampled
     * bitmaps. The attempt to decode must not return an existing UI value. */
    suspend fun load(
        key: LibraryPreviewKey,
        io: CoroutineDispatcher,
        decode: (CancellationSignal) -> Bitmap?,
    ): Bitmap? {
        currentCoroutineContext().ensureActive()
        val flight = synchronized(flights) {
            cached(key)?.let { return it }
            flights.getOrPut(key) {
                val next = Flight()
                next.image = workers.async(io, start = CoroutineStart.LAZY) {
                    permits.withPermit {
                        readFromProvider(io) { signal ->
                            // Record ownership before suspendCancellableCoroutine
                            // can discard a late successful provider result.
                            completed(next, decode(signal))
                        }
                    }
                }
                next
            }.also { it.readers++ }
        }
        try {
            val image = flight.image.await() ?: return null
            currentCoroutineContext().ensureActive()
            return synchronized(flights) {
                // A late callback from an earlier access grant cannot repopulate the cache.
                if (flights[key] !== flight || flight.closed) return@synchronized null
                // Mark exposure BEFORE cache publication or a read return.
                // After this point retirement must not assume sole ownership.
                flight.exposed = true
                flight.privatePixels = null
                if (key.frame.revision?.known == true && image.allocationByteCount in 1..maxBytes &&
                    cached(key) == null
                ) {
                    cache.put(key, image)
                }
                image
            }
        } finally {
            var orphan: Bitmap? = null
            val last = synchronized(flights) {
                flight.readers--
                val remove = flight.readers == 0 && flights[key] === flight
                if (remove) {
                    flights.remove(key)
                    orphan = closeFlight(flight)
                }
                remove
            }
            orphan?.let { if (!it.isRecycled) it.recycle() }
            if (last) flight.image.cancel()
        }
    }

    fun forgetMediaStore() {
        val pending = synchronized(flights) {
            fun media(key: LibraryPreviewKey) = key.frame.revision?.mediaVolume != null
            cache.snapshot().keys.filter(::media).forEach(cache::remove)
            flights.keys.filter(::media).mapNotNull { key ->
                flights.remove(key)?.let { it.image to closeFlight(it) }
            }
        }
        // A provider's cancellation listener can block; never run it under
        // the cache lock. Previously exposed pixels remain valid for UI readers.
        pending.forEach { (image, orphan) ->
            orphan?.let { if (!it.isRecycled) it.recycle() }
            image.cancel()
        }
    }
}

internal fun forgetGalleryPreviews() {
    LibraryThumbnails.forgetMediaStore()
    SlideshowFrames.forgetMediaStore()
    PhotoBrowse.forgetMediaStore()
}
