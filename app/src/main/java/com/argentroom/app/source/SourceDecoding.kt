/*
 * Argentroom for Android — source decoding. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Activity-free source decoder (RAW via LibRaw with the bounded platform fallback, photos via
 * the platform codec, the synthetic demo) behind the on-disk proxy cache. Used by previews and
 * the process-owned export runtime. Moved out of MainActivity.kt (#273).
 */
package com.argentroom.app.source

import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.ExportSourceChangedException
import com.argentroom.app.export.SourceDigests
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import android.content.Context
import android.net.Uri
import com.argentroom.engine.LinearImage
import com.argentroom.libraw.RawDecodeException
import com.argentroom.libraw.RawPrecisionDescriptor
import com.argentroom.libraw.DecodeStatus
import com.argentroom.libraw.WhiteBalance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal enum class SourceKind { DEMO, PHOTO, RAW }

internal fun Throwable.isSourceAuthorizationFailure(): Boolean =
    generateSequence(this) { it.cause }
        .any { it is SecurityException || it is java.io.FileNotFoundException }

internal data class SourceDecodeRequest(
    val context: Context,
    val uri: Uri?,
    val kind: SourceKind,
    val authorizationRequired: Boolean,
    val rawWhiteBalance: WhiteBalance,
    val rawTemperature: Float,
    val rawTint: Float,
    val rotation: SourceRotation,
    val creativeTemp: Float,
    val creativeTint: Float,
    val balanceToFilmStock: Boolean,
    val filmProfile: String,
    /** Opt-in RAW hot-pixel correction on the Bayer mosaic (#259); ignored for non-RAW. */
    val rawHotPixels: Boolean = false,
    /** Opt-in RAW chroma noise reduction strength 0..100 (#259); ignored for non-RAW. */
    val rawChromaNoise: Float = 0f,
    /** Free-angle straighten, degrees clockwise, applied after [rotation]; see Straighten.kt. */
    val straightenDegrees: Float = 0f,
    val jpegBaseOnly: Boolean = false,
    val cameraJpegPixelLimit: Long? = null,
    val cameraJpegSquare: Boolean = false,
    val cameraJpegGateRatio: Double? = null,
    val rawAreaPreview: Boolean = false,
    val rawCropFit: Boolean = false,
    /** Optional camera receipt evidence; never a decode or cache identity. */
    val onRawPrecision:((RawPrecisionDescriptor)->Unit)?=null,
)

internal data class SourceDecodeResult(
    val image: LinearImage,
    val usedPlatformFallback: Boolean,
    /** The RAW OOM ladder returned a smaller decode than requested (#288: never persist it). */
    val memoryDegraded: Boolean = false,
    val jpegHdrEvidence:JpegHdrInputEvidence=JpegHdrInputEvidence.UNKNOWN,
    /** Diagnostics only: an actual validated disk hit, not a decoder invocation. */
    val persistentProxyHit:Boolean=false,
)

/**
 * An export-sized RAW decode that could not read the RAW data at full size: the platform
 * decoder returned the file's embedded preview ([previewOnly]), or a memory refusal made the
 * native decoder fall back to a half-size decode. An export fails with this instead of saving
 * a smaller image than the RAW holds.
 */
internal class ExportSourceDegradedException(val previewOnly: Boolean, val width: Int, val height: Int) :
    IllegalStateException(
        if (previewOnly) {
            "RAW could only be read as its embedded preview (${width}x$height)"
        } else {
            "RAW decode fell back to a reduced size (${width}x$height) for lack of memory"
        },
    )

/** True for an export decode request; previews and the editor may use reduced decodes. */
internal fun isExportDecodeEdge(maxEdge: Int): Boolean = maxEdge >= EXPORT_MAX_EDGE_PX

/** Match the render's enlarged crop bucket. Plain fit, crop tool, GPU feed,
 * zoom, explicit area sampling and export retain their existing contracts. */
internal fun rawCropFitAllowed(
    kind: SourceKind, area: Boolean, crop: Boolean, size: Pair<Float, Float>,
    previewEdge: Int, sourceEdge: Int,
): Boolean = kind == SourceKind.RAW && !area && crop &&
    size.first > 0f && size.second > 0f && sourceEdge > previewEdge &&
    sourceEdge == cropAwarePreviewSourceEdge(previewEdge, crop, size)

/** Independent strict preview-only gate; spatial chroma cleanup preserves its old geometry.
 * Match the bounded native path even for a deep crop preview, never the export. */
internal fun rawAreaPreviewAllowed(kind: SourceKind, requested: Boolean, chromaNoise: Float, maxEdge: Int): Boolean =
    requested && kind == SourceKind.RAW && chromaNoise == 0f &&
        maxEdge in 1..8192 && !isExportDecodeEdge(maxEdge)

/**
 * Whether a finished decode must be refused because it is an export of a RAW that was not read
 * at full size: the platform decoder (the embedded preview) or a memory half-size fallback.
 */
internal fun exportRefusesDecode(
    kind: SourceKind,
    maxEdge: Int,
    usedPlatformFallback: Boolean,
    memoryDegraded: Boolean,
): Boolean = kind == SourceKind.RAW && isExportDecodeEdge(maxEdge) && (usedPlatformFallback || memoryDegraded)

internal data class CachedSourceDecodeRequest(
    val decode: SourceDecodeRequest,
    val ticket: DecodedSourceCache.Ticket,
    val neutralBase: NeutralProxyRequest? = null,
    val neutralReferenceCrop:NeutralReferenceCrop?=null,
    val revision:EditorSourceRevisionGate.Binding?=null,
)
internal data class NeutralProxyRequest(val decode:SourceDecodeRequest,val ticket:DecodedSourceCache.Ticket)

/**
 * The decode half of the #179 cache identity. Spelled out rather than taken from the request's
 * own toString, which embeds a Context whose toString differs between two identical exports.
 * Shared by the export and the idle pre-render: if these two ever disagreed, the pre-render
 * would key its payload under a name the export never looks up, and would silently do nothing.
 */
internal fun decodeIdentityOf(request: SourceDecodeRequest): String = with(request) {
    "kind=$kind;rot=$rotation;rawWb=$rawWhiteBalance;" +
        "rawTemp=$rawTemperature;rawTint=$rawTint;" +
        "temp=$creativeTemp;tint=$creativeTint;" +
        "balance=$balanceToFilmStock;film=$filmProfile" +
        // Appended only when on, so every identity minted before #259 is unchanged.
        (if (rawHotPixels) ";hot=1" else "") +
        (if (rawChromaNoise > 0f) ";cnr=${rawChromaNoise.toRawBits()}" else "") +
        // Likewise appended only when non-zero, so unstraightened identities are unchanged.
        (if (straightenDegrees != 0f) ";str=${straightenDegrees.toRawBits()}" else "") +
        (if (jpegBaseOnly) ";jpegBase=1" else "") +
        (if (kind == SourceKind.PHOTO) ";photoIcc=$ORDINARY_PHOTO_ICC_CONTRACT" else "")
}

/**
 * Whether a refused RAW decode should be retried through the bounded platform decoder
 * instead of failing the open outright.
 *
 * The qualified LibRaw route deliberately refuses inputs it cannot carry EXACTLY: a float
 * DNG, a lossy or JPEG-XL codec it will not quantize behind your back, and metadata whose
 * precision it cannot model. (A fractional RATIONAL BlackLevel such as GCam's 6406/100 used
 * to be refused here too, and the platform decoder then handed back the DNG's ~1 MP embedded
 * preview instead of the raw (#271). The native route now rounds it to the nearest integer
 * code and decodes the real raw.) Refusing the ROUTE is
 * right. Refusing the PHOTO is not: decodeViaPlatform does not use the LibRaw route at all,
 * so the reason the route stood down does not apply to it. PRECISION_METADATA therefore lands
 * here alongside the codecs that already did.
 *
 * Before this, that status had no fallback and no message either: the exception unwound
 * through the single-flight into the editor's shared scope and the preview simply never
 * arrived. See SingleFlight for the other half of that failure.
 *
 * FILE_UNSUPPORTED used to be gated on the path ending in ".dng". That proxy never fired for
 * the URIs this app actually gets: a SAF document id is "image%3A220439", with no suffix at
 * all, so the arm was dead for every picked file and a DNG that LibRaw merely fails to
 * recognise lost its second route. The guard is deleted rather than replaced with another
 * proxy: we only reach here from the RAW branch, so the user has already said this is a RAW
 * file, and the cost of being wrong is one bounded platform decode on a path that has
 * already failed.
 */
internal fun rawFallbackSupported(status: DecodeStatus): Boolean =
    when (status) {
        DecodeStatus.DEFLATE_DNG,
        DecodeStatus.LOSSY_JPEG_DNG,
        DecodeStatus.JPEGXL_DNG,
        DecodeStatus.PRECISION_METADATA,
        DecodeStatus.FILE_UNSUPPORTED,
        -> true
        else -> false
    }

/**
 * Whether a RAW the native route refused for MEMORY may still open through the platform
 * decoder. Only at preview scale: a 50 MP LinearRaw DNG is over the decode budget of a phone
 * with less headroom, and refusing to open it at all is worse than showing it. At export
 * scale the platform decoder has produced a corrupt full-resolution image from such a DNG,
 * so an export fails honestly instead of publishing that.
 */
internal fun rawMemoryFallbackSupported(status: DecodeStatus, maxEdge: Int): Boolean =
    status == DecodeStatus.NO_MEMORY && maxEdge <= HALF_DECODE_EDGE_THRESHOLD

internal suspend fun decodeSourceRequest(
    request: SourceDecodeRequest,
    maxEdge: Int,
    io: CoroutineDispatcher,
): SourceDecodeResult = withOwnedContext(
    context = io,
    dispose = { decoded -> decoded.image.close() },
) {
    val decodeJob = currentCoroutineContext()[Job]
    val isCancelled = { decodeJob?.isActive == false }
    if (isCancelled()) throw CancellationException("source decode cancelled")
    check(!request.authorizationRequired || request.kind == SourceKind.DEMO) {
        "Source authorization required"
    }
    val uri = request.uri
    val exif = if (uri != null && request.kind != SourceKind.DEMO) {
        readExifOrientation(request.context, uri)
    } else {
        ExifOrientation.NONE
    }
    var applyExifBaseline = request.kind != SourceKind.RAW
    var usedPlatformFallback = false
    val rawMemoryDegraded = java.util.concurrent.atomic.AtomicBoolean(false)
    val bitmapTimings = if (request.kind == SourceKind.PHOTO) DecodeTimings() else null
    val image = when (request.kind) {
        SourceKind.RAW -> try {
            val export = isExportDecodeEdge(maxEdge)
            suspend fun decodeRaw(admittedBytes: Long): LinearImage =
                runCancellableRawDecode(onLateResult = { late -> late.close() }) { cancellation ->
                    decodeRawToLinear(
                        request.context,
                        requireNotNull(uri),
                        request.rawWhiteBalance,
                        request.rawTemperature.toDouble(),
                        request.rawTint.toDouble(),
                        maxEdge,
                        cancellation,
                        rawMemoryDegraded,
                        hotPixels = request.rawHotPixels,
                        chromaNoise = request.rawChromaNoise,
                        admittedBytes = admittedBytes,
                        // An export refuses a reduced decode, so it never takes that ladder.
                        allowReducedFallback = !export,
                        preferFullResolutionPreview = !export && maxEdge > MAX_EDGE_PX,
                        areaPreview = rawAreaPreviewAllowed(request.kind,request.rawAreaPreview,request.rawChromaNoise,maxEdge),
                        cropFitPreview = !export && request.rawCropFit,
                        onPrecision=request.onRawPrecision,
                    )
                }
            if (!export) {
                decodeRaw(0L)
            } else {
                // A full-size export decode is admitted against free memory and the process
                // budget; a refusal releases the editor's idle GPU caches and retries once.
                suspend fun admitted(): LinearImage =
                    admitRawExportDecode(request.context).use { decodeRaw(it.bytes) }
                try {
                    admitted()
                } catch (refused: RawDecodeException) {
                    if (refused.status != DecodeStatus.NO_MEMORY) throw refused
                    Diag.w("raw export decode refused for memory (${refused.message}); reclaiming and retrying once")
                    releaseGpuAfterFullResRender("raw export decode", hard = true)
                    Runtime.getRuntime().gc()
                    admitted()
                }
            }
        } catch (failure: RawDecodeException) {
            if (failure.status == DecodeStatus.CANCELLED) {
                throw CancellationException("RAW decode cancelled").also {
                    it.initCause(failure)
                }
            }
            val memoryFallback = rawMemoryFallbackSupported(failure.status, maxEdge)
            val fallbackSupported = rawFallbackSupported(failure.status) || memoryFallback
            if (!fallbackSupported) throw failure
            // A memory refusal depends on free RAM at this moment, which the disk-cache key
            // does not carry: mark it degraded so the platform image is never cached.
            if (memoryFallback) rawMemoryDegraded.set(true)
            usedPlatformFallback = true
            applyExifBaseline = true
            decodeViaPlatform(
                request.context,
                requireNotNull(uri),
                maxEdge,
                isCancelled,
            )
        }
        SourceKind.PHOTO -> decodeToLinearProPhoto(
            request.context,
            requireNotNull(uri),
            maxEdge,
            isCancelled,
            timings = bitmapTimings,
            jpegBaseOnly = request.jpegBaseOnly,
            cameraPixelLimit = request.cameraJpegPixelLimit,
            cameraSquare = request.cameraJpegSquare,
            cameraGateRatio = request.cameraJpegGateRatio,
            exif = exif,manual = request.rotation,
        )
        SourceKind.DEMO -> syntheticLinearImage(256)
    }
    var ownedImage: LinearImage? = image
    try {
        // A successful LibRaw decode is already upright. Only photos and the bounded
        // platform fallback need their EXIF transform; straighten is still applied last.
        val baseline = if (applyExifBaseline) exif else ExifOrientation.NONE
        val rotW = image.width
        val rotH = image.height
        val rotT0 = if (request.rotation == SourceRotation.NONE) 0L else System.currentTimeMillis()
        // PHOTO decode consumes the same EXIF + manual integer geometry
        // internally, fused when eligible and otherwise on the old path.
        // RAW and the honest platform RAW fallback still enter here.
        val turned = if (request.kind == SourceKind.PHOTO) image else
            image.orientedForDecode(baseline, request.rotation, isCancelled = isCancelled)
        ownedImage = turned
        if (request.rotation != SourceRotation.NONE && request.kind != SourceKind.PHOTO) {
            val workers = if (turned === image) 0 else defaultRotWorkers(rotW.toLong() * rotH)
            val operation = if (baseline.isIdentity) "rotate" else "orient"
            Diag.i(
                "$operation ms=${System.currentTimeMillis() - rotT0} angle=${request.rotation.degrees} " +
                    "${rotW}x$rotH workers=$workers " +
                    "exifTurn=${baseline.rotation.degrees} mirror=${baseline.flipH}",
            )
        }
        val straighten = clampStraighten(request.straightenDegrees)
        val strT0 = System.currentTimeMillis()
        val turnedW = turned.width
        val turnedH = turned.height
        val rotated = turned.straightened(straighten, isCancelled)
        ownedImage = rotated
        if (straighten != 0f) {
            Diag.i(
                "straighten ms=${System.currentTimeMillis() - strT0} deg=$straighten " +
                    "${turnedW}x$turnedH -> ${rotated.width}x${rotated.height}",
            )
        }
        applySourceArtisticBalance(rotated,request,isCancelled)
        if (isCancelled()) throw CancellationException("source decode cancelled")
        val ingress = bitmapTimings?.let { " ${it.diagnostics()}" }.orEmpty()
        Diag.i("decode kind=${request.kind.name} ${rotated.width}x${rotated.height} maxEdge=$maxEdge$ingress")
        if (exportRefusesDecode(request.kind, maxEdge, usedPlatformFallback, rawMemoryDegraded.get())) {
            Diag.w(
                "export decode refused: RAW read " +
                    (if (usedPlatformFallback) "as its embedded preview" else "at reduced size for memory") +
                    " ${rotated.width}x${rotated.height}",
            )
            throw ExportSourceDegradedException(usedPlatformFallback, rotated.width, rotated.height)
        }
        val decoded = SourceDecodeResult(rotated, usedPlatformFallback, rawMemoryDegraded.get(),
            bitmapTimings?.jpegHdrEvidence?:JpegHdrInputEvidence.UNKNOWN)
        ownedImage = null
        decoded
    } catch (failure: Throwable) {
        ownedImage?.close()
        throw failure
    }
}

/** Artistic input correction, separate from sensor WB/geometry. Export
 * and the interactive disposable copy use this same exact order and math.
 */
internal fun applySourceArtisticBalance(image:LinearImage,request:SourceDecodeRequest,isCancelled:()->Boolean) {
    val pixelCount = try {
        Math.multiplyExact(image.width, image.height)
    } catch (failure: ArithmeticException) {
        throw IllegalArgumentException(
            "decoded image dimensions overflow: ${image.width}x${image.height}",failure,
        )
    }
    image.acquireDataLease().use { lease ->
        val data = lease.data
        if (!CreativeWhiteBalance.isNeutral(request.creativeTemp, request.creativeTint)) {
            CreativeWhiteBalance.applyInPlace(
                data,pixelCount,CreativeWhiteBalance.matrix(request.creativeTemp,request.creativeTint),isCancelled,
            )
        }
        if (request.balanceToFilmStock && FilmStockBalance.isMeaningful(request.context, request.filmProfile)) {
            CreativeWhiteBalance.applyInPlace(
                data,pixelCount,FilmStockBalance.matrix(request.context,request.filmProfile),isCancelled,
            )
        }
    }
}

/**
 * [decodeSourceRequest] behind the on-disk proxy cache (#288): a hit returns the stored decode
 * without touching LibRaw or the platform codec; a miss decodes and stores the result. Only the
 * preview and zoom proxies come through here; export decodes stay uncached.
 */
internal suspend fun decodeSourceRequestDiskCached(
    request: SourceDecodeRequest,
    cacheRequest: DecodedSourceCache.Request,
    maxEdge: Int,
    io: CoroutineDispatcher,
    revision:EditorSourceRevisionGate.Binding?=null,
): SourceDecodeResult {
    val uri = request.uri
    if (uri == null || request.kind == SourceKind.DEMO) return decodeSourceRequest(request, maxEdge, io)
    val ctx = request.context.applicationContext
    // One owned context: whatever image the block produces is closed if the caller is
    // cancelled before taking it, hit or fresh decode alike.
    return withOwnedContext(
        context = io,
        dispose = { result: SourceDecodeResult -> result.image.close() },
    ) {
        val job=currentCoroutineContext()[Job]
        val isCancelled={job?.isActive==false}
        val probe=revision!=null||ProxyDiskCache.eligible(cacheRequest)
        fun identity()=if(probe)SourceDigests.of(ctx,uri,isCancelled)else null
        val source=identity()
        revision?.checkBefore(source)
        val key=ProxyDiskCache.keyForConfirmed(ctx,cacheRequest,source)
        fun confirm(){
            if(source!=null&&identity()!=source)throw ExportSourceChangedException()
            revision?.confirm(source)
        }
        val startNs = System.nanoTime()
        val hit = key?.let { ProxyDiskCache.read(ctx, it) }
        if (hit != null) {
            // A source replaced while a proxy is read must not publish the
            // old photo. Cancellation or failure disposes the owned buffer.
            disposeOnFailure(hit,{it.image.close()}){
                confirm()
                Diag.i(
                    "proxy disk cache hit ${hit.image.width}x${hit.image.height} " +
                        "ms=${(System.nanoTime() - startNs) / 1_000_000L}",
                )
                SourceDecodeResult(hit.image, hit.usedPlatformFallback,jpegHdrEvidence=hit.jpegHdrEvidence,
                    persistentProxyHit=true)
            }
        } else {
            val decoded = decodeSourceRequest(request, maxEdge, io)
            disposeOnFailure(decoded,{it.image.close()}){
                // A provider with an unconfirmable identity is decoded
                // normally but never persisted. A previously confirmed source
                // that changes or disappears during decode must not publish
                // under either the old URI recipe or its content hash.
                confirm()
                // Never persist memory-degraded RAW or a transient refusal
                // of a genuine gain plane under the requested full key.
                if (key != null && !decoded.memoryDegraded &&
                    decoded.jpegHdrEvidence != JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP) {
                    ProxyDiskCache.write(ctx, key, decoded.image, decoded.usedPlatformFallback,decoded.jpegHdrEvidence)
                }
                decoded
            }
        }
    }
}

/** Top-level navigation destinations. */
