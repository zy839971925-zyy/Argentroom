/*
 * Argentroom for Android — the open placeholder in the photo's film look. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.look

import com.argentroom.app.diagnostics.*
import com.argentroom.app.library.*
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.LinearImage
import com.argentroom.engine.RenderKind
import com.argentroom.engine.RenderCancellation
import com.argentroom.engine.SimResult
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * The open placeholder ([OpenPlaceholder]) is the file's own embedded thumbnail, so it showed
 * the photo unedited and the film look popped in when the first real render landed. This runs
 * that small thumbnail once through the engine with the photo's current settings, so the
 * stand-in already wears the stock, paper and exposure, and only detail changes when the real
 * render replaces it.
 *
 * Display only, like the placeholder itself: never reaches an export or a cache. Grain and
 * halation are skipped (they are invisible at this size, and the real render brings them).
 */
internal object PlaceholderLook {
    /** Long edge the look is rendered at: enough for a soft stand-in, cheap to render. */
    const val RENDER_EDGE_PX = 640

    /** The edge to render a [width]x[height] thumbnail at: never upscaled past itself. */
    fun renderEdge(width: Int, height: Int, maxEdge: Int = RENDER_EDGE_PX): Int =
        min(maxEdge, max(width, height)).coerceAtLeast(1)

    /** A fresh output bitmap is private until a real UI/cache owner receives it. */
    class Look(val bitmap: Bitmap, val renderId: Long) {
        private val reported = AtomicBoolean(false)
        internal fun finish(published: Boolean, cancelled: Boolean) {
            if (!reported.compareAndSet(false, true)) return
            try {
                if (!published && !bitmap.isRecycled) bitmap.recycle()
            } finally {
                SimResult.reportOutcome(renderId, when {
                    published -> AppRenderOutcome.CONSUMED
                    cancelled -> AppRenderOutcome.CANCELLED
                    else -> AppRenderOutcome.SUPERSEDED
                })
            }
        }
    }

    /** Native cancellation and dispatcher-return cancellation are different
     * ownership races. Both have to retire exactly the unpublished output.
     * This uses the same proven handoff as the active editor and camera. */
    internal suspend fun produce(
        worker: CoroutineDispatcher, block: (RenderCancellation) -> Look,
    ): Look = withOwnedContext(worker, dispose = { look: Look ->
        look.finish(published = false, cancelled = true)
    }) {
        runCancellableNative(onLateResult = { look: Look ->
            look.finish(published = false, cancelled = true)
        }, block = block)
    }

    /**
     * Render [thumbnail] in the look of [state]'s current settings. Returns null
     * on a real optional-look failure; the plain thumbnail stays up. Cancellation
     * cooperatively stops native work, retires any late result, and propagates.
     * A successful delivery is still private until the caller reports publication.
     */
    suspend fun render(
        ctx: Context,
        engine: SpektraEngine,
        thumbnail: Bitmap,
        state: ParamsState,
        default: CoroutineDispatcher,
        maxEdge: Int = RENDER_EDGE_PX,
    ): Look? {
        // Read the Compose-backed settings on the caller's (main) thread.
        val params = state.toParams(
            previewMaxSizeOverride = renderEdge(thumbnail.width, thumbnail.height, maxEdge),
            skipGrainHalation = true,
        )
        val cctf = state.savingCctfEncoding
        val saturation = state.saturation
        val vibrance = state.vibrance
        val filmicLc = state.filmicLc
        val gamutCompress = state.gamutCompress
        // The pre-engine colour steps the real decode applies (decodeSourceRequest), so the
        // stand-in carries the same creative white balance and film-stock balance.
        val creativeTemp = state.creativeWbTemp
        val creativeTint = state.creativeWbTint
        val balanceToFilmStock = state.balanceToFilmStock
        val filmProfile = state.filmProfile
        return try {
            produce(default) { cancellation ->
                val source = if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    thumbnail.config == Bitmap.Config.HARDWARE
                ) {
                    thumbnail.copy(Bitmap.Config.ARGB_8888, false)
                        ?: error("hardware placeholder copy unavailable")
                } else thumbnail
                try {
                    val startNs = System.nanoTime()
                    bitmapToLinearProPhoto(source, isCancelled = { cancellation.isCancellationRequested }).use { linear ->
                        if (cancellation.isCancellationRequested) throw CancellationException("Placeholder superseded")
                        applyPreEngineColour(
                            ctx, linear, creativeTemp, creativeTint, balanceToFilmStock, filmProfile,
                        )
                        if (cancellation.isCancellationRequested) throw CancellationException("Placeholder superseded")
                        engine.simulatePreview(linear, params, RenderKind.PREVIEW, cancellation).use { res ->
                            try {
                                val out = simResultToBitmapGraded(res, cctf, saturation, vibrance,
                                    gamutCompress, cancellation = cancellation, filmicLc = filmicLc)
                                try {
                                    Diag.i("open placeholder look ${out.width}x${out.height} " +
                                        "ms=${(System.nanoTime() - startNs) / 1_000_000L}")
                                    Look(out, res.renderId)
                                } catch (failure: Throwable) {
                                    out.recycle()
                                    throw failure
                                }
                            } catch (failure: Throwable) {
                                res.reportOutcome(if (cancellation.isCancellationRequested)
                                    AppRenderOutcome.CANCELLED else AppRenderOutcome.FAILED)
                                throw failure
                            }
                        }
                    }
                } finally {
                    // The source thumbnail is borrowed. Only the private
                    // software copy made here is eligible for disposal.
                    if (source !== thumbnail && !source.isRecycled) source.recycle()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Diag.w("open placeholder look failed: ${failure.message}")
            null
        }
    }

    /** Publish a newly produced look only while its request is current. A
     * successful cache owner counts even if its UI consumer disappears. A
     * displayed/borrowed bitmap is never reclaimed by this function. */
    internal fun publishIfCurrent(
        look: Look,
        active: () -> Boolean,
        cache: ((Bitmap) -> Unit)? = null,
        publish: (Bitmap) -> Boolean,
    ) {
        var retained = false
        try {
            if (!active()) return
            if (cache != null) {
                cache(look.bitmap)
                retained = true
            }
            if (active() && publish(look.bitmap)) retained = true
        } finally {
            look.finish(published = retained, cancelled = !active())
        }
    }

    /** Report ownership: shown/cached values stay valid; unpublished values are released. */
    fun report(look: Look, published: Boolean, cancelled: Boolean) =
        look.finish(published, cancelled)

    /** The creative WB and film-stock balance matrices, as [decodeSourceRequest] applies them. */
    private fun applyPreEngineColour(
        ctx: Context,
        linear: LinearImage,
        creativeTemp: Float,
        creativeTint: Float,
        balanceToFilmStock: Boolean,
        filmProfile: String,
    ) {
        val wb = !CreativeWhiteBalance.isNeutral(creativeTemp, creativeTint)
        val stock = balanceToFilmStock && FilmStockBalance.isMeaningful(ctx, filmProfile)
        if (!wb && !stock) return
        val pixelCount = linear.width * linear.height
        linear.acquireDataLease().use { lease ->
            if (wb) {
                CreativeWhiteBalance.applyInPlace(
                    lease.data,
                    pixelCount,
                    CreativeWhiteBalance.matrix(creativeTemp, creativeTint),
                )
            }
            if (stock) {
                CreativeWhiteBalance.applyInPlace(
                    lease.data,
                    pixelCount,
                    FilmStockBalance.matrix(ctx, filmProfile),
                )
            }
        }
    }
}
