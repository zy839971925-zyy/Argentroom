/*
 * Argentroom for Android — image import/export helpers. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Converts a display-referred (sRGB) Bitmap into the scene-linear ProPhoto-RGB
 * float buffer the engine expects. The gallery writers (JPEG, Ultra HDR, PNG, 16-bit TIFF)
 * live in GalleryExport.kt and the EXIF copy in ExportExif.kt (#273).
 */
package com.argentroom.app.render

import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.app.source.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.argentroom.engine.LinearImage
import com.argentroom.engine.NativeBufferOwner
import com.argentroom.engine.SpektraEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CancellationException
import kotlin.math.max

/**
 * sRGB (D65) -> ProPhoto RGB (D50) linear 3x3 matrix, row-major.
 *
 * Baked constant. Derivation:
 *   M = [ProPhoto XYZ->RGB (D50)] · [Bradford CAT D65->D50] · [sRGB RGB->XYZ (D65)]
 * i.e. take linear sRGB primaries to CIE XYZ under D65, chromatically adapt the
 * white point from D65 to D50 (Bradford), then convert XYZ to linear ProPhoto RGB.
 * Values match the colour-science reference matrix for sRGB->ProPhoto (linear).
 */
private val SRGB_TO_PROPHOTO = floatArrayOf(
    0.5290825f, 0.3303437f, 0.1405738f,
    0.0982640f, 0.8734031f, 0.0283329f,
    0.0167029f, 0.1176946f, 0.8656026f,
)

/** Shared with the display-referred camera LUT; callers cannot modify the decoder matrix. */
internal fun linearProPhotoFromSrgbMatrixCopy():FloatArray = SRGB_TO_PROPHOTO.copyOf()

/** Cap the longest edge for interactive (preview/magnifier) renders so on-device memory stays bounded. */
const val MAX_EDGE_PX = 2048

/**
 * Longest-edge cap for the FINAL export render. Export must be full-resolution (the
 * "proxy preview vs full-res export" model), so this is set high enough to be effectively
 * native for any phone camera (16384 ≈ 200 MP at 4:3) while still bounding a pathological
 * input. The engine's per-stage buffers are native (off-Java-heap) allocations, so a
 * full-res render of a typical 12–50 MP frame fits in device RAM; the RAW decode path also
 * has an OOM-retry ladder, and the export is wrapped in runCatching, so an over-large source
 * degrades/fails gracefully rather than crashing. (Was previously capped at MAX_EDGE_PX,
 * which silently downscaled e.g. a 12 MP export to ~3 MP.)
 */
const val EXPORT_MAX_EDGE_PX = 16384

/** Inverse sRGB CCTF: display sRGB (0..1) -> scene-linear (0..1). */
private fun srgbToLinear(c: Float): Float =
    if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055) / 1.055), 2.4).toFloat()

/**
 * [srgbToLinear] over the 256 values an 8-bit channel can take, built by that same function
 * so the table is bit-identical to calling it per pixel; a decoded 12.5 MP photo is otherwise
 * 37.5 M `Math.pow` calls (#198 measured the conversion, not the codec, as the decode cost).
 */
private val SRGB_TO_LINEAR_8BIT: FloatArray = FloatArray(256) { srgbToLinear(it / 255f) }

// The exact Float products from the legacy per-pixel matrix, not a new CCTF
// approximation. The native loop only has to gather three triples and add them
// in the same (red + green) + blue order. Kept private and immutable after init.
private val SRGB_PROPHOTO_TERMS: FloatArray by lazy {
    FloatArray(3 * 256 * 3) { i ->
        val sample = i / 3
        SRGB_TO_PROPHOTO[(i % 3) * 3 + sample / 256] * SRGB_TO_LINEAR_8BIT[sample % 256]
    }
}

/** Optional wall-clock breakdown of [decodeToLinearProPhoto], for the #177 bench (#198). */
class DecodeTimings {
    /** Platform codec into a Bitmap ([decodeDownscaled]). */
    var bitmapDecodeMs: Long = 0
    /** `Bitmap.getPixels` staging copies inside the conversion. */
    var getPixelsMs: Long = 0
    /** The whole conversion ([bitmapToLinearProPhoto]), staging included. */
    var convertMs: Long = 0
    /** True only if every source band completed through the direct NDK bitmap path. */
    var usedNativeIngress: Boolean = false
    /** True only when an accepted wide-gamut bitmap reached linear ProPhoto without the sRGB bridge. */
    var preservedWideGamut: Boolean = false
    /** True only when the exact colour-managed software strip path finished. */
    var usedProfiledSoftwareBands: Boolean = false
    /** True when an API 34+ Ultra HDR gainmap was reconstructed into scene-linear ProPhoto RGB. */
    var reconstructedHdrGainMap: Boolean = false
    /** True for the exact repeated-gain specialization, never a quality switch. */
    internal var usedRepeatedGainMapKernel: Boolean = false
    var cameraBaseOnly: Boolean = false
    internal var jpegHdrEvidence=JpegHdrInputEvidence.UNKNOWN
    internal var advertisedJpegGainMap=false
    internal var recoveredJpegGainMap=false
    /** True only if actual NDK ingress emitted the final geometry directly. */
    var fusedOrientation: Boolean = false
    var orientationDegrees: Int = 0
    var orientationMirrored: Boolean = false
    var separateGeometryMs: Long = 0
    /** Framework numeric ID only. Never log user-provided ICC names or source paths. */
    internal var bitmapProfileId: Int? = null

    internal fun diagnostics(): String {
        val route = when {
            cameraBaseOnly -> "camera-jpeg-base"
            reconstructedHdrGainMap -> "ultrahdr-gainmap"
            preservedWideGamut -> "profile-rgb8"
            usedNativeIngress -> "srgb-rgb8"
            else -> "platform-srgb"
        }
        return "bitmapProfile=${bitmapProfileId ?: "unknown"} ingress=$route " +
            "gainMapAdvertised=$advertisedJpegGainMap gainMapRecovered=$recoveredJpegGainMap " +
            "gainMapRepeatedKernel=$usedRepeatedGainMapKernel " +
            "codecMs=$bitmapDecodeMs ingressMs=$convertMs orientDeg=$orientationDegrees " +
            "orientMirror=$orientationMirrored orientFused=$fusedOrientation geomMs=$separateGeometryMs " +
            "profileSoftwareBands=$usedProfiledSoftwareBands"
    }
}

/**
 * Exact RGB8 encoding for a linear channel, including the original Float arithmetic.
 *
 * A 1/4096 interval spans at most one byte transition: 12.92 × 255 / 4096 < 1
 * at the steepest point of the sRGB curve. Locate each transition once on the
 * Float bit lattice instead of approximating the curve or calling pow per pixel.
 * 20 KiB, initialized only when a compare or skin reference first needs it.
 */
internal object DisplaySrgbByte {
    private const val BUCKETS = 4096
    private val base = ByteArray(BUCKETS)
    private val crossover = FloatArray(BUCKETS)

    private fun encode(v: Float): Int {
        val transfer = if (v <= .0031308f) v * 12.92f
            else 1.055f * Math.pow(v.toDouble(), 1.0 / 2.4).toFloat() - .055f
        return (transfer * 255f + .5f).toInt().coerceIn(0, 255)
    }

    init {
        var value = 0
        for (i in 0 until BUCKETS) {
            val next = (i + 1).toFloat() / BUCKETS
            val high = encode(next)
            base[i] = value.toByte()
            var hi = next.toRawBits()
            if (high > value) {
                var lo = (i.toFloat() / BUCKETS).toRawBits()
                while (lo + 1 < hi) {
                    val mid = (lo + hi) ushr 1
                    if (encode(Float.fromBits(mid)) > value) hi = mid else lo = mid
                }
            }
            crossover[i] = Float.fromBits(hi)
            value = high
        }
    }

    fun encodeClamped(v: Float): Int {
        if (!(v > 0f)) return 0 // Includes NaN, matching the old Float.toInt() conversion.
        if (v >= 1f) return 255
        val i = (v * BUCKETS).toInt()
        return (base[i].toInt() and 255) + if (v >= crossover[i]) 1 else 0
    }
}

/** ProPhoto RGB (D50) linear -> sRGB (D65) linear 3x3, row-major (inverse of [SRGB_TO_PROPHOTO]). */
private val PROPHOTO_TO_SRGB = floatArrayOf(
    2.0340429f, -0.7275221f, -0.3065211f,
    -0.2289921f, 1.2317125f, -0.0027205f,
    -0.0085287f, -0.1532223f, 1.1617509f,
)

/**
 * Convert a scene-linear wide-gamut [LinearImage] to a display-referred sRGB Bitmap for the
 * "before" reference in the compare viewer. ProPhoto-RGB sources are matrixed to sRGB; other
 * spaces (e.g. ACES2065-1 RAW) are tone-mapped through the same matrix as a reasonable
 * approximation, then sRGB-encoded. This is only a viewing reference, not a render path.
 */
fun linearToDisplayBitmap(img: LinearImage): Bitmap =
    displayRegionBitmap(img, CropBox(0, 0, img.width, img.height))

/** [img] as display-sRGB packed ARGB (`width*height`, row-major), the pixels [linearToDisplayBitmap] shows. */
fun linearToDisplayArgb(img: LinearImage): IntArray =
    displayRegionArgb(img, CropBox(0, 0, img.width, img.height))

/** The displayed source uses this same ProPhoto-to-display transform.
 * An eyedropper on a clipped swatch is not a reliable calibration target.
 * This is a conservative display-domain test, not a sensor saturation claim. */
internal fun grayPointDisplayClipped(r:Double,g:Double,b:Double):Boolean{
    val m=PROPHOTO_TO_SRGB
    val rgb=doubleArrayOf(m[0]*r+m[1]*g+m[2]*b,
        m[3]*r+m[4]*g+m[5]*b,m[6]*r+m[7]*g+m[8]*b)
    return rgb.any{!it.isFinite()||it<=.0001||it>=.995}
}

/** Read only the visible rectangle. No duplicate RGB32F image is needed for a crop. */
internal fun displayRegionArgb(img: LinearImage, box: CropBox, checkpoint: () -> Unit = {}): IntArray {
    require(box.x0 >= 0 && box.y0 >= 0 && box.width >= 1 && box.height >= 1 &&
        box.width <= img.width - box.x0 && box.height <= img.height - box.y0) {
        "compare box $box outside ${img.width}x${img.height}"
    }
    checkpoint()
    return img.acquireDataLease().use { lease ->
        val f = checkedRgbFloatWindow(lease.data, img.width, img.height, "compare")
        val m = PROPHOTO_TO_SRGB
        val pixels = IntArray(box.width * box.height)
        var out = 0
        for (y in 0 until box.height) {
            if (y > 0 && y % 16 == 0) checkpoint()
            var i = ((y + box.y0) * img.width + box.x0) * 3
            repeat(box.width) {
                val pr = f.get(i); val pg = f.get(i + 1); val pb = f.get(i + 2)
                i += 3
                val r = DisplaySrgbByte.encodeClamped(m[0] * pr + m[1] * pg + m[2] * pb)
                val g = DisplaySrgbByte.encodeClamped(m[3] * pr + m[4] * pg + m[5] * pb)
                val b = DisplaySrgbByte.encodeClamped(m[6] * pr + m[7] * pg + m[8] * pb)
                pixels[out++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        checkpoint()
        pixels
    }
}

internal fun displayRegionBitmap(img: LinearImage, box: CropBox, checkpoint: () -> Unit = {}): Bitmap =
    Bitmap.createBitmap(
        displayRegionArgb(img, box, checkpoint), box.width, box.height, Bitmap.Config.ARGB_8888,
    )

/** A bounded, genuine source proof. Average each exact source ROI cell in
 * linear light before viewing sRGB; no full-resolution crop or RGB copy.
 * The output never enlarges the original. */
internal fun sampledDisplayRegionBitmap(src: LinearImage, box: CropBox, maxEdge: Int,
    checkpoint: () -> Unit = {},
): Bitmap {
    require(maxEdge in 1..1600 && box.width > 0 && box.height > 0 &&
        box.x0 >= 0 && box.y0 >= 0 && box.width <= src.width - box.x0 &&
        box.height <= src.height - box.y0)
    checkpoint()
    val (w,h) = cameraProofDimensions(box.width, box.height, maxEdge)
    if (w == box.width && h == box.height) return displayRegionBitmap(src, box, checkpoint)
    val pixels = IntArray(w*h)
    src.acquireDataLease().use { lease ->
        val f = checkedRgbFloatWindow(lease.data, src.width, src.height, "sampled proof")
        val m = PROPHOTO_TO_SRGB
        // Each cell retains its exact previous boundaries and numerical
        // accumulation order. Only the optional operation's lifetime changes.
        for (y in 0 until h) {
            checkpoint()
            val y0 = box.y0 + (y.toLong()*box.height/h).toInt()
            val y1 = box.y0 + ((y+1L)*box.height/h).toInt()
            for (x in 0 until w) {
                val x0 = box.x0 + (x.toLong()*box.width/w).toInt()
                val x1 = box.x0 + ((x+1L)*box.width/w).toInt()
                var pr=0.0; var pg=0.0; var pb=0.0
                for (sy in y0 until y1) {
                    var i = (sy*src.width+x0)*3
                    for (sx in x0 until x1) {
                        pr+=f.get(i); pg+=f.get(i+1); pb+=f.get(i+2); i+=3
                    }
                }
                val inv = 1.0 / ((y1-y0).toLong()*(x1-x0))
                val r = (pr*inv).toFloat(); val g = (pg*inv).toFloat(); val b = (pb*inv).toFloat()
                pixels[y*w+x] = (0xFF shl 24) or
                    (DisplaySrgbByte.encodeClamped(m[0]*r+m[1]*g+m[2]*b) shl 16) or
                    (DisplaySrgbByte.encodeClamped(m[3]*r+m[4]*g+m[5]*b) shl 8) or
                    DisplaySrgbByte.encodeClamped(m[6]*r+m[7]*g+m[8]*b)
            }
        }
    }
    checkpoint()
    return Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
}
internal fun cameraProofDimensions(w: Int,h: Int,maxEdge: Int): Pair<Int,Int> {
    require(w>0 && h>0 && maxEdge>0)
    val long=maxOf(w,h)
    if (long<=maxEdge) return w to h
    return (w.toLong()*maxEdge/long).toInt().coerceAtLeast(1) to
        (h.toLong()*maxEdge/long).toInt().coerceAtLeast(1)
}

/**
 * The BEFORE frame of the compare viewer and the press-and-hold peek: the decoded source cut to
 * the pixel box the engine's crop stage renders, so before and after show one frame. Rotation is
 * already in [src] (a decode-time input). Without the cut, the whole uncropped source was drawn
 * into the cropped after frame's aspect box, letterboxed and at the wrong size (#254).
 */
fun beforeFrameBitmap(src: LinearImage, params: com.argentroom.engine.SpektraParams): Bitmap =
    displayRegionBitmap(src, beforeFrameBox(src, params))

internal fun beforeFrameBox(src: LinearImage, params: com.argentroom.engine.SpektraParams): CropBox {
    val io = params.io
    if (io.crop) {
        val box = engineCropBox(src.width, src.height, io.cropCenter, io.cropSize)
        if (box.width > 0 && box.height > 0) return box
    }
    return CropBox(0, 0, src.width, src.height)
}

/**
 * Decode [uri] and bound the longest edge, then convert to linear
 * ProPhoto-RGB. For ordinary SDR photographs this is display-referred:
 * undoing an ICC transfer function does not undo the camera's ISP.
 * Preserve supported opaque wide RGB8 bitmaps using the *actual* decoded
 * transfer curve and a Bradford-adapted matrix. API 30+ prefers the NDK
 * reader; the verified API28+ bounded software strip reader is colour-managed too.
 * Unqualified sources use the platform's sRGB Ints, never profile-coded
 * bytes masquerading as sRGB.
 */
fun decodeToLinearProPhoto(
    ctx: Context,
    uri: Uri,
    maxEdge: Int = MAX_EDGE_PX,
    isCancelled: () -> Boolean = { false },
    timings: DecodeTimings? = null,
    jpegBaseOnly: Boolean = false,
    cameraPixelLimit: Long? = null,
    cameraSquare: Boolean = false,
    cameraGateRatio: Double? = null,
    exif: ExifOrientation = ExifOrientation.NONE,
    manual: SourceRotation = SourceRotation.NONE,
): LinearImage {
    val decodeStart = System.nanoTime()
    val decoded=decodeDownscaled(ctx,uri,maxEdge,cameraPixelLimit,cameraSquare,cameraGateRatio,
        attemptHdr=!jpegBaseOnly||maxEdge<EXPORT_MAX_EDGE_PX,timings=timings,isCancelled=isCancelled,
        allowEciSdr=true)
    val src=decoded.bitmap
    // This Bitmap is our temporary decode, never the stored original. Camera
    // JPEG base is color-managed exactly like an SDR photo; do not amplify
    // the vendor's already processed image by an unwanted HDR gain map.
    if (Build.VERSION.SDK_INT >= 34) {
        if(!src.hasGainmap())timings?.jpegHdrEvidence=if(decoded.advertised)
            JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP else JpegHdrInputEvidence.NO_GAIN_MAP
        else if(jpegBaseOnly){
            // Actual gain bytes must be readable, not merely advertised.
            // This bounded proof is only needed for interactive source UI,
            // not for full-size output of the deliberately selected base.
            if(timings!=null&&maxEdge<EXPORT_MAX_EDGE_PX){
                timings.jpegHdrEvidence=if(tryExtractGainMap(src,24L*1024*1024)!=null)
                    JpegHdrInputEvidence.VERIFIED_SDR_BASE else JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP
            }
            src.gainmap=null
            timings?.cameraBaseOnly=true
        }
    }
    timings?.bitmapDecodeMs = (System.nanoTime() - decodeStart) / 1_000_000L
    try {
        // Export-scale (anything above the preview cap) decodes a full-res photo whose linear
        // float buffer (w*h*3*4) is large — 144 MB at 12 MP — so keep it OFF the managed heap.
        return bitmapToOrientedLinearProPhoto(
            src, exif, manual,
            offHeap = maxEdge > MAX_EDGE_PX,
            isCancelled = isCancelled,
            timings = timings,ownsSourceBitmap = true,allowEciEquivalent=decoded.eciSdrAllowed,
        )
    } finally {
        decoded.close()
    }
}

/** Exact, bounded fused RGB8 colour + integer geometry. All selected
 * orientation operations have the same meaning as [orientedForDecode]:
 * source-horizontal mirror FIRST, then EXIF turn and manual turn.
 * HDR, transparent, unrecognized profiles, unsupported SDK/native ABI and
 * rejected bands use the unchanged colour-managed decode + geometry path.
 */
internal fun bitmapToOrientedLinearProPhoto(
    src: Bitmap, exif: ExifOrientation, manual: SourceRotation,
    offHeap: Boolean = false, isCancelled: () -> Boolean = { false },
    timings: DecodeTimings? = null, allowFused: Boolean = true,
    ownsSourceBitmap: Boolean = false,
    allowEciEquivalent: Boolean = false,
): LinearImage {
    val rotation = exif.rotation.then(manual)
    val geometry = ExifOrientation(rotation, exif.flipH)
    timings?.let {
        it.orientationDegrees = rotation.degrees
        it.orientationMirrored = exif.flipH
        it.fusedOrientation = false
        it.separateGeometryMs = 0
    }
    val ordinary = try {
        if (allowFused && !geometry.isIdentity) {
            val fused = try {
                tryBitmapToLinearWithOrientation(src, geometry, isCancelled, timings, allowEciEquivalent)
            } catch (_: LinkageError) {
                null // host or older native ABI: keep exact fallback
            } catch (_: OutOfMemoryError) {
                null // release any private failed allocation before the old path
            }
            if (fused != null) return fused
        }
        bitmapToLinearProPhoto(src, offHeap, isCancelled, timings, allowEciEquivalent = allowEciEquivalent)
    } finally {
        // Preserve the old fallback peak: the decoded Bitmap must be freed
        // BEFORE allocating a second full LinearImage for legacy orientation.
        // The product decoder owns its Bitmap; tests may retain their fixtures.
        if (ownsSourceBitmap && !src.isRecycled) src.recycle()
    }
    val start = System.nanoTime()
    // This function consumes its exclusively owned input on all paths.
    return ordinary.orientedForDecode(exif, manual, isCancelled = isCancelled).also {
        timings?.separateGeometryMs = (System.nanoTime() - start) / 1_000_000L
    }
}

private fun tryBitmapToLinearWithOrientation(
    src: Bitmap, geometry: ExifOrientation, isCancelled: () -> Boolean,
    timings: DecodeTimings?, allowEciEquivalent: Boolean,
): LinearImage? {
    if (Build.VERSION.SDK_INT < 30 || src.isRecycled ||
        src.config != Bitmap.Config.ARGB_8888 || src.hasAlpha() ||
        (Build.VERSION.SDK_INT >= 34 && src.hasGainmap())) return null
    val srgb = src.colorSpace == android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
    val terms = if (srgb) SRGB_PROPHOTO_TERMS else BitmapInputProfile.table(src.colorSpace, allowEciEquivalent = allowEciEquivalent) ?: return null
    val start = System.nanoTime()
    val w = src.width; val h = src.height
    val swapped = geometry.rotation == SourceRotation.CW90 || geometry.rotation == SourceRotation.CW270
    val nw = if (swapped) h else w
    val nh = if (swapped) w else h
    val bytes = checkedRgbFloatByteCount(w,h,"oriented bitmap conversion")
    if (isCancelled()) throw CancellationException("bitmap geometry conversion cancelled")
    // Native ownership releases a rejected destination immediately, including
    // successful earlier bands. Never leave a full direct heap buffer pending
    // GC before the fallback. Caller cannot publish until ALL bands succeed.
    val lease = NativeBufferOwner.allocate(bytes.toLong()).use { it.acquireDataLease() }
    val buf = lease.data.order(ByteOrder.nativeOrder())
    val image = LinearImage.fromDataLease(buf,nw,nh,"ProPhoto RGB",lease)
    var accepted = false
    try {
        val rows = (512 * 1024 / w).coerceIn(1,h)
        if (!tryOpaqueRows(src,rows,isCancelled) { y,count ->
                SpektraEngine.unpackOrientedSrgbBand(
                    src,buf,w,h,y,count,terms,geometry.rotation.degrees,geometry.flipH,
                )
            }) return null
        if (isCancelled()) throw CancellationException("bitmap geometry conversion cancelled")
        timings?.let {
            it.bitmapProfileId = src.colorSpace?.id
            it.usedNativeIngress = true
            it.preservedWideGamut = !srgb
            it.reconstructedHdrGainMap = false
            it.getPixelsMs = 0L
            it.convertMs = (System.nanoTime() - start) / 1_000_000L
            it.fusedOrientation = true
        }
        accepted = true
        return image
    } finally {
        if (!accepted) image.close()
    }
}

/**
 * Convert a decoded [src] Bitmap to a linear ProPhoto-RGB float
 * [LinearImage] as described in [decodeToLinearProPhoto]. Used by
 * both the photo-picker path and the lossy/JPEG-XL
 * DNG ImageDecoder fallback (display-referred). Does not recycle [src].
 *
 * When [offHeap] is true the linear float buffer is allocated NATIVELY (malloc +
 * NewDirectByteBuffer) instead of `ByteBuffer.allocateDirect` (which on Android is a
 * non-movable byte[] on the ~256 MB ART heap) — for a full-res photo (e.g. 12 MP -> 144 MB)
 * the managed allocation OOMs the export. The returned [LinearImage] frees it via onClose.
 * Pixels are read band-by-band so the transient int scratch is a few MB, not IntArray(w*h).
 */
internal fun checkedRgbFloatByteCount(width: Int, height: Int, label: String): Int {
    require(width > 0 && height > 0) { "$label has invalid dimensions ${width}x$height" }
    val bytes = try {
        Math.multiplyExact(
            Math.multiplyExact(width.toLong(), height.toLong()),
            3L * Float.SIZE_BYTES,
        )
    } catch (failure: ArithmeticException) {
        throw IllegalArgumentException("$label dimensions overflow: ${width}x$height", failure)
    }
    require(bytes <= Int.MAX_VALUE) { "$label buffer overflow: $bytes bytes" }
    return bytes.toInt()
}

internal fun checkedRgbFloatWindow(
    data: ByteBuffer,
    width: Int,
    height: Int,
    label: String,
): FloatBuffer = checkedRgbFloatByteWindow(data, width, height, label).asFloatBuffer()

internal fun checkedRgbFloatByteWindow(
    data: ByteBuffer,
    width: Int,
    height: Int,
    label: String,
): ByteBuffer {
    require(data.isDirect) { "$label requires a direct buffer" }
    val requiredBytes = checkedRgbFloatByteCount(width, height, label)
    val logical = data.duplicate().order(ByteOrder.nativeOrder())
    require(logical.remaining() >= requiredBytes) {
        "$label buffer is truncated: ${logical.remaining()} < $requiredBytes bytes"
    }
    logical.limit(logical.position() + requiredBytes)
    return logical.slice().order(ByteOrder.nativeOrder())
}

/**
 * AndroidBitmapInfo supplies alpha/hardware flags from API 30. Earlier platforms,
 * premultiplied/transparent pixels, gain maps, unsupported curves or unknown profiles
 * stay on Bitmap.getPixels, whose conversion to sRGB is part of the input contract.
 * A failing band never publishes a partial image; the caller overwrites from row zero.
 */
internal inline fun tryOpaqueSrgbBands(
    src: Bitmap,
    bandRows: Int,
    isCancelled: () -> Boolean,
    convert: (firstRow: Int, rows: Int) -> Boolean,
): Boolean {
    if (Build.VERSION.SDK_INT < 30 || src.isRecycled ||
        src.colorSpace != android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
    ) return false
    return tryOpaqueRows(src, bandRows, isCancelled, convert)
}

internal inline fun tryOpaqueRows(
    src: Bitmap,
    bandRows: Int,
    isCancelled: () -> Boolean,
    convert: (firstRow: Int, rows: Int) -> Boolean,
): Boolean {
    if (Build.VERSION.SDK_INT < 30 || src.isRecycled || bandRows <= 0 ||
        src.config != Bitmap.Config.ARGB_8888 || src.hasAlpha() ||
        (Build.VERSION.SDK_INT >= 34 && src.hasGainmap())
    ) return false
    val height = src.height
    var y = 0
    while (y < height) {
        if (isCancelled()) throw CancellationException("bitmap conversion cancelled")
        val rows = minOf(bandRows, height - y)
        if (!convert(y, rows)) return false
        y += rows
    }
    if (isCancelled()) throw CancellationException("bitmap conversion cancelled")
    return true
}

fun bitmapToLinearProPhoto(
    src: Bitmap,
    offHeap: Boolean = false,
    isCancelled: () -> Boolean = { false },
    timings: DecodeTimings? = null,
    // Test oracle can force the previous per-pixel fallback on modern Android.
    // Normal user decoding always permits the exact bounded strip reader.
    preferProfiledSoftwareBands: Boolean = true,
    // Only the ordinary photo JPEG entry can opt in to the narrow eciRGB v2 equivalent.
    // RAW platform fallback, live preview and gain-map admission keep their existing policy.
    allowEciEquivalent: Boolean = false,
): LinearImage {
    val convertStart = System.nanoTime()
    timings?.usedRepeatedGainMapKernel = false
    val w = src.width
    val h = src.height
    val byteCount = checkedRgbFloatByteCount(w, h, "bitmap conversion")
    if (isCancelled()) throw CancellationException("bitmap conversion cancelled")
    // The owner is closed even if constructing its first lease fails. The lease keeps
    // the buffer live until LinearImage.close(), including cancellation/fallback.
    val nativeLease = if (offHeap) {
        NativeBufferOwner.allocate(byteCount.toLong()).use { it.acquireDataLease() }
    } else null
    val buf = (nativeLease?.data ?: ByteBuffer.allocateDirect(byteCount)).order(ByteOrder.nativeOrder())
    val image = if (nativeLease != null) {
        LinearImage.fromDataLease(buf, w, h, "ProPhoto RGB", nativeLease)
    } else {
        LinearImage(buf, w, h, colorSpace = "ProPhoto RGB")
    }
    val m = SRGB_TO_PROPHOTO
    val lut = SRGB_TO_LINEAR_8BIT
    // Read pixels in horizontal strips: avoids a full IntArray(w*h) (4 B/px) managed spike.
    // Half a megapixel per band keeps the two scratch arrays at 2 MB + 6 MB.
    val bandRows = (512 * 1024 / w).coerceIn(1, h)
    var getPixelsNs = 0L
    try {
        val wide = Build.VERSION.SDK_INT >= 28 && !src.isRecycled &&
            src.colorSpace != android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        val direct = try {
            if (Build.VERSION.SDK_INT >= 30 && wide) {
                tryOpaqueWideBands(src, bandRows, isCancelled, allowEciEquivalent) { y, rows, terms ->
                    SpektraEngine.unpackSrgbBand(src, buf, w, h, y, rows, terms)
                }
            } else {
                tryOpaqueSrgbBands(src, bandRows, isCancelled) { y, rows ->
                    SpektraEngine.unpackSrgbBand(src, buf, w, h, y, rows, SRGB_PROPHOTO_TERMS)
                }
            }
        } catch (_: LinkageError) {
            false // Older/unavailable native library: keep the original software path.
        }
        timings?.bitmapProfileId = if (Build.VERSION.SDK_INT >= 26) src.colorSpace?.id else null
        timings?.usedNativeIngress = direct
        timings?.preservedWideGamut = wide && direct
        if (direct) {
            timings?.let {
                it.getPixelsMs = 0L
                it.convertMs = (System.nanoTime() - convertStart) / 1_000_000L
            }
            return image
        }
        // Start again at row zero. A rejected band may have written preceding pixels.
        val extractedGain = if (Build.VERSION.SDK_INT >= 34 && src.hasGainmap()) {
            tryExtractGainMap(src)
        } else null
        // Classify once per decoded image. High-entropy maps retain the
        // original converter, rather than pay speculative per-pixel work.
        val repeatedGainColumns = extractedGain?.takeIf { gain ->
            gainMapRepeatEvidence(gain.pixels, gain.width, gain.height,
                gain.singleChannel, gain.alphaPlane)
        }?.let { gain -> GainMapColumnPlan(w, gain.width) }
        timings?.reconstructedHdrGainMap = extractedGain != null
        timings?.usedRepeatedGainMapKernel = repeatedGainColumns != null
        if(timings!=null&&Build.VERSION.SDK_INT>=34&&src.hasGainmap()){
            timings.jpegHdrEvidence=if(extractedGain!=null)JpegHdrInputEvidence.RECONSTRUCTED
                else JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP
        }
        val f = buf.asFloatBuffer()
        // getPixels converts to sRGB. For an opaque wide RGB8 base, read the
        // native channels in their original primaries instead. Gain comes
        // before the matrix, especially for a three-channel gain map.
        val wideMatrix = if (Build.VERSION.SDK_INT >= 34 && extractedGain != null && wide &&
            src.config == Bitmap.Config.ARGB_8888 && !src.hasAlpha()
        ) BitmapInputProfile.table(src.colorSpace, allowAdobeEquivalent = false)?.let { terms ->
            FloatArray(9) { i -> terms[((i % 3) * 256 + 255) * 3 + i / 3] }
        } else null
        val linearTerms = if (Build.VERSION.SDK_INT >= 34 && wideMatrix != null) {
            val transfer = (src.colorSpace as android.graphics.ColorSpace.Rgb).eotf
            FloatArray(3 * 256 * 3) { i ->
                if (i / 768 == i % 3) transfer.applyAsDouble((i / 3 % 256) / 255.0).toFloat() else 0f
            }
        } else null
        // A failed native lock must not turn a known Display P3/Adobe RGB photo
        // into clipped sRGB. getColor returns the actual bitmap profile rather
        // than the sRGB Ints from getPixels. Only use this slower route for
        // recognised opaque SDR RGB8; the fast native path remains preferred.
        val approvedSoftwareProfile = if (Build.VERSION.SDK_INT >= 28 && extractedGain == null &&
            wide && src.config == Bitmap.Config.ARGB_8888 && !src.hasAlpha()
        ) BitmapInputProfile.table(
            src.colorSpace, allowAdobeEquivalent = !(Build.VERSION.SDK_INT >= 34 && src.hasGainmap()),
            allowEciEquivalent = allowEciEquivalent && !(Build.VERSION.SDK_INT >= 34 && src.hasGainmap()),
        ) else null
        var profileReadNanos = 0L
        if (Build.VERSION.SDK_INT >= 28 && preferProfiledSoftwareBands &&
            approvedSoftwareProfile != null &&
            !(Build.VERSION.SDK_INT >= 34 && src.hasGainmap()) &&
            convertOpaqueWideSdrBands(src, f, approvedSoftwareProfile, isCancelled) {
                profileReadNanos += it
            }
        ) {
            timings?.let {
                it.preservedWideGamut = true
                it.usedProfiledSoftwareBands = true
                it.getPixelsMs = profileReadNanos / 1_000_000L
                it.convertMs = (System.nanoTime() - convertStart) / 1_000_000L
            }
            return image
        }
        // A failed strip can have written preceding rows. The scalar/legacy
        // converter starts at zero and rewrites the entire destination.
        // getColor arrived in API 29; earlier platform failure retains the
        // original conservative sRGB readback instead of inventing codes.
        val softwareProfile = approvedSoftwareProfile.takeIf { Build.VERSION.SDK_INT >= 29 }
        if (linearTerms != null || softwareProfile != null) timings?.preservedWideGamut = true
        val rowPix = IntArray(if (linearTerms == null && softwareProfile == null) w * bandRows else 0)
        // Converted band, written with one bulk put: the per-sample indexed put on a direct
        // FloatBuffer was the other half of the old per-pixel cost. Same float expressions in
        // the same order, so the stored values are the ones the per-sample loop produced.
        val band = FloatArray(w * bandRows * 3)
        var y = 0
        while (y < h) {
            if (isCancelled()) throw CancellationException("bitmap conversion cancelled")
            val rows = minOf(bandRows, h - y)
            val t0 = System.nanoTime()
            val profileRead = if (linearTerms == null) false else try {
                SpektraEngine.unpackSrgbBand(src, buf, w, h, y, rows, linearTerms)
            } catch (_: LinkageError) {
                false
            }
            if (profileRead) {
                f.position(y * w * 3)
                f.get(band, 0, rows * w * 3)
            } else if (Build.VERSION.SDK_INT >= 34 && linearTerms != null) {
                // No working NDK lock. getColor preserves the original space.
                var i = 0
                for (row in y until y + rows) for (x in 0 until w) {
                    val color = src.getColor(x, row)
                    for (channel in 0..2) {
                        val code = (color.getComponent(channel) * 255f + .5f).toInt().coerceIn(0, 255)
                        band[i++] = linearTerms[(channel * 256 + code) * 3 + channel]
                    }
                }
            } else if (Build.VERSION.SDK_INT >= 29 && softwareProfile != null) {
                var i = 0
                for (row in y until y + rows) for (x in 0 until w) {
                    val color = src.getColor(x, row)
                    val r = (color.red() * 255f + .5f).toInt().coerceIn(0, 255)
                    val g = (color.green() * 255f + .5f).toInt().coerceIn(0, 255)
                    val b = (color.blue() * 255f + .5f).toInt().coerceIn(0, 255)
                    for (c in 0..2) band[i++] =
                        softwareProfile[3 * r + c] + softwareProfile[3 * (256 + g) + c] +
                            softwareProfile[3 * (512 + b) + c]
                }
            } else {
                src.getPixels(rowPix, 0, w, 0, y, w, rows)
            }
            getPixelsNs += System.nanoTime() - t0
            val n = w * rows
            if (extractedGain != null && repeatedGainColumns != null) {
                convertRepeatedGainMapBand(
                    rowPix = rowPix,
                    width = w,
                    rows = rows,
                    yStart = y,
                    totalHeight = h,
                    gainPixels = extractedGain.pixels,
                    gw = extractedGain.width,
                    gh = extractedGain.height,
                    singleChannel = extractedGain.singleChannel,
                    params = extractedGain.params,
                    srgbLut = lut,
                    srgbToProPhoto = wideMatrix ?: m,
                    linearBase = linearTerms != null,
                    outBand = band,
                    alphaPlane = extractedGain.alphaPlane,
                    columns = repeatedGainColumns,
                )
            } else if (extractedGain != null) {
                convertSdrBandWithGainMap(
                    rowPix = rowPix,
                    width = w,
                    rows = rows,
                    yStart = y,
                    totalHeight = h,
                    gainPixels = extractedGain.pixels,
                    gw = extractedGain.width,
                    gh = extractedGain.height,
                    singleChannel = extractedGain.singleChannel,
                    params = extractedGain.params,
                    srgbLut = lut,
                    srgbToProPhoto = wideMatrix ?: m,
                    linearBase = linearTerms != null,
                    outBand = band,
                    alphaPlane = extractedGain.alphaPlane,
                )
            } else if (softwareProfile == null) {
                var k = 0
                var o = 0
                while (k < n) {
                    val argb = rowPix[k++]
                    val rl = lut[(argb shr 16) and 0xFF]
                    val gl = lut[(argb shr 8) and 0xFF]
                    val bl = lut[argb and 0xFF]
                    band[o] = m[0] * rl + m[1] * gl + m[2] * bl
                    band[o + 1] = m[3] * rl + m[4] * gl + m[5] * bl
                    band[o + 2] = m[6] * rl + m[7] * gl + m[8] * bl
                    o += 3
                }
            }
            f.position(y * w * 3)
            f.put(band, 0, n * 3)
            y += rows
        }
        if (isCancelled()) throw CancellationException("bitmap conversion cancelled")
        timings?.let {
            it.getPixelsMs = getPixelsNs / 1_000_000L
            it.convertMs = (System.nanoTime() - convertStart) / 1_000_000L
        }
        return image
    } catch (failure: Throwable) {
        image.close()
        throw failure
    }
}

/**
 * Lossy / JPEG-XL DNG fallback: decode [uri] via the platform image decoder
 * ([BitmapFactory] on every API level) and convert
 * to a display-referred ProPhoto-RGB [LinearImage]. Used when LibRaw throws on a
 * compressed Samsung/Pixel Expert-RAW DNG. The result is display-referred (NOT linear
 * ACES scene data), so it bypasses the spectral scene-linear assumptions — preview/
 * import quality only. Downscaled to [maxEdge]; EXIF orientation is applied by the
 * caller (loadSource) just like any other source.
 *
 * Why not [android.graphics.ImageDecoder]: it applies the codec's encoded origin itself
 * (hwui ImageDecoder::getOrigin), and Skia's RAW codec hands a DNG with a JPEG preview to
 * the JPEG codec WITH the file's EXIF orientation as that origin (SkRawCodec::MakeFromStream).
 * The caller then applied the same orientation a second time, so a portrait DNG on API 28+
 * came out upside down (90 + 90) or back to sideways (180 + 180). BitmapFactory never applies
 * the origin, so the caller's single EXIF pass is the only one on every API level and for
 * both the preview-JPEG and the full dng_sdk routes inside Skia.
 */

/**
 * Subsample factor to ask the platform decoder for when targeting [maxEdge].
 *
 * The decoder only subsamples by integer (in practice power-of-two) factors, so the factor
 * alone cannot land on an arbitrary [maxEdge]; decodeViaPlatform pairs it with an exact
 * downscale afterwards. The factor's job is therefore to land at or ABOVE the target and let
 * the downscale finish, because anything below the target is resolution the downscale can no
 * longer recover.
 *
 * This used to stop at the first factor that was UNDER the target, which threw away up to
 * half the requested resolution: a 4080px DNG previewed at 640 was sampled 1/8 to 510px and
 * the exact downscale below then had nothing left to do, so every fallback preview shipped
 * softer than it was asked for. 1/4 gives 1020px, which downscales exactly onto 640.
 *
 * The intermediate bitmap is ARGB_8888 and is downscaled immediately, so the factor is still
 * the LARGEST one that clears the target — it never overshoots into a needless allocation.
 */
internal fun platformSampleSize(longest: Int, maxEdge: Int): Int {
    if (longest <= 0 || maxEdge <= 0) return 1
    var sample = 1
    while (longest / (sample * 2) >= maxEdge) sample *= 2
    return sample
}

fun decodeViaPlatform(
    ctx: Context,
    uri: Uri,
    maxEdge: Int = MAX_EDGE_PX,
    isCancelled: () -> Boolean = { false },
): LinearImage {
    // BitmapFactory, not ImageDecoder: see the KDoc. The EXIF baseline is applied exactly once,
    // by decodeSourceRequest.
    val decoded = decodeDownscaled(ctx, uri, maxEdge, attemptHdr=false,isCancelled=isCancelled)
    val bmp = decoded.bitmap
    // Hard cap to maxEdge BEFORE the linear conversion. ImageDecoder.setTargetSampleSize
    // (and BitmapFactory inSampleSize) are only hints and are IGNORED for some DNG/RAW
    // decoders, which then hand back a full-resolution bitmap. bitmapToLinearProPhoto would
    // then allocateDirect(w*h*3*4) — on Android a managed (non-movable) byte[] — and a
    // 4080x3060 DNG is a ~150 MB allocation that OOMs the ART heap ("Failed to allocate a
    // 149817619 byte allocation"). Downscale the bitmap (cheap native op) so the float
    // buffer is bounded by maxEdge regardless of whether the decoder honoured the hint.
    val argb = if (bmp.config == Bitmap.Config.ARGB_8888) bmp
    else bmp.copy(Bitmap.Config.ARGB_8888, false).also { bmp.recycle() }
    val longest = max(argb.width, argb.height)
    val safe = if (longest <= maxEdge) {
        argb
    } else {
        val scale = maxEdge.toFloat() / longest
        Bitmap.createScaledBitmap(
            argb,
            (argb.width * scale).toInt().coerceAtLeast(1),
            (argb.height * scale).toInt().coerceAtLeast(1),
            true,
        ).also { argb.recycle() }
    }
    try {
        return bitmapToLinearProPhoto(
            safe,
            offHeap = maxEdge > MAX_EDGE_PX,
            isCancelled = isCancelled,
        )
    } finally {
        safe.recycle()
        decoded.close()
    }
}

/**
 * Read the SOURCE image's EXIF orientation tag from [uri] and map it to an
 * [ExifOrientation] baseline (clockwise rotation + optional horizontal mirror).
 * Returns [ExifOrientation.NONE] if the stream has no EXIF, can't be read, or is
 * already upright. This is applied to the decoded [LinearImage] BEFORE the user's
 * manual rotate steps so JPEG/HEIC imports (and lossy-DNG ImageDecoder fallbacks)
 * appear upright in preview AND export.
 */
fun readExifOrientation(ctx: Context, uri: Uri): ExifOrientation {
    return runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val o = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )
            ExifOrientation.fromExif(o)
        } ?: ExifOrientation.NONE
    }.getOrDefault(ExifOrientation.NONE)
}

/**
 * Decode [uri] with inSampleSize so the longest edge is at most [maxEdge].
 *
 * The subsample factor lands at or ABOVE the target and the exact downscale below finishes
 * the job — see [platformSampleSize]. This used to run its own loop that stopped at the first
 * factor UNDER the target, which threw away up to half the requested resolution and left the
 * downscale nothing to do. [decodeViaPlatform] was fixed at the time; this path, which serves
 * the primary photo import, was not, so both now share the one helper.
 */
private class DecodedPhotoBitmap(val bitmap:Bitmap,val advertised:Boolean,
    private val ownedGainmap:Bitmap?=null,val eciSdrAllowed:Boolean=false):AutoCloseable{
    override fun close(){
        try{if(!bitmap.isRecycled)bitmap.recycle()}finally{
            if(ownedGainmap!=null&&!ownedGainmap.isRecycled)ownedGainmap.recycle()
        }
    }
}

private fun decodeDownscaled(ctx: Context, uri: Uri, maxEdge: Int = MAX_EDGE_PX,
    cameraPixelLimit: Long? = null, cameraSquare: Boolean = false, cameraGateRatio: Double? = null,
    attemptHdr:Boolean=true,timings:DecodeTimings?=null,isCancelled:()->Boolean={false},
    allowEciSdr:Boolean=false):DecodedPhotoBitmap {
    val resolver = ctx.contentResolver
    // Only bounded markers, using the normal bounds stream. Ordinary JPEG
    // and non-JPEG inputs do not get an extra full source copy or decoder.
    var header=JpegGainMapFallback.Header()
    var bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    resolver.openInputStream(uri)?.buffered()?.use{input->
        if(Build.VERSION.SDK_INT>=34){
            input.mark(JpegGainMapFallback.HEADER_LIMIT+1)
            header=JpegGainMapFallback.inspect(input)
            input.reset()
        }
        BitmapFactory.decodeStream(input,null,bounds)
    }
    if(isCancelled())throw CancellationException()
    // Both the primary and fallback gain JPEG must come from ONE immutable
    // compressed snapshot, never a second independently reopened provider
    // image. This exceptional copy is capped and only for recognized XMP/MPF.
    val snapshot=if(Build.VERSION.SDK_INT>=34&&attemptHdr&&
        (header.location!=null||Build.VERSION.SDK_INT<36&&header.advertised&&header.mpfAux!=null)){
        JpegGainMapFallback.snapshot(ctx,uri,isCancelled)
    }else null
    if(snapshot!=null){
        header=JpegGainMapFallback.inspect(snapshot.inputStream())
        bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(snapshot,0,snapshot.size,bounds)
    }
    timings?.advertisedJpegGainMap=header.advertised
    val longest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
    val targetEdge = com.argentroom.app.camera.cameraJpegDecodeEdge(bounds.outWidth, bounds.outHeight,
        maxEdge, cameraPixelLimit, cameraSquare, cameraGateRatio)
    val opts = BitmapFactory.Options().apply {
        inSampleSize = platformSampleSize(longest, targetEdge)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    // Only the normal JPEG entry enables the narrow eciRGB v2 recognition.
    // An advertised JPEG/R gain map keeps the existing base-gamut policy.
    val eciSdrAllowed = allowEciSdr && !header.advertised && bounds.outMimeType == "image/jpeg"
    if (Build.VERSION.SDK_INT >= 26) BitmapInputProfile.request(bounds, opts,
        allowAdobeEquivalent = !header.advertised, allowEciEquivalent = eciSdrAllowed)
    val decoded = (if(snapshot!=null) BitmapFactory.decodeByteArray(snapshot,0,snapshot.size,opts)
        else resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) })
        ?: error("Could not decode image")
    val ownedGain=try{
        if(isCancelled())throw CancellationException()
        if(Build.VERSION.SDK_INT>=34&&decoded.hasGainmap()&&Build.VERSION.SDK_INT<36&&
            (!attemptHdr||snapshot==null||!JpegGainMapFallback.nativeForwardBaseGamut(snapshot,header))){
            // Actual framework gain exists, but these API levels cannot tell
            // its direction/alternative gamut. Keep the colour-managed
            // primary and report the unsupported gain rather than pretending
            // to have reconstructed a correctly labelled HDR source.
            header=header.copy(advertised=true)
            decoded.gainmap=null
        }
        if(Build.VERSION.SDK_INT>=34&&attemptHdr&&snapshot!=null&&!decoded.hasGainmap()&&
            bounds.outColorSpace!=null&&bounds.outColorSpace==decoded.colorSpace&&
            JpegGainMapFallback.nativeForwardBaseGamut(snapshot,header))
            JpegGainMapFallback.attach(snapshot,header,decoded) else null
    }catch(failure:Throwable){decoded.recycle();throw failure}
    timings?.recoveredJpegGainMap=ownedGain!=null
    try{
        // Inspect the actual decoded bitmap before any later base-only detach.
        val actualEciSdrAllowed = eciSdrAllowed && !header.advertised &&
            !(Build.VERSION.SDK_INT >= 34 && decoded.hasGainmap())
        if(isCancelled())throw CancellationException()
        // inSampleSize is power-of-two; finish at the same exact previous
        // edge. Gain map coordinates remain normalized to the base.
        val long2=max(decoded.width,decoded.height)
        if(long2<=targetEdge)return DecodedPhotoBitmap(decoded,header.advertised,ownedGain,actualEciSdrAllowed)
        val scale=targetEdge.toFloat()/long2
        // Bitmap.createScaledBitmap normally attempts to create another
        // native Gainmap and resample it. That may fail in a decoder, and
        // we would overwrite that new plane with our original anyway. Hold
        // the exact map, detach it during base-only scaling, and reattach
        // the SAME normalized gain grid. No gain resampling or loss.
        val gain=if(Build.VERSION.SDK_INT>=34&&decoded.hasGainmap())decoded.gainmap else null
        if(Build.VERSION.SDK_INT>=34&&gain!=null)decoded.gainmap=null
        val scaled=Bitmap.createScaledBitmap(decoded,(decoded.width*scale).toInt().coerceAtLeast(1),
            (decoded.height*scale).toInt().coerceAtLeast(1),true)
        try{
            if(Build.VERSION.SDK_INT>=34&&gain!=null)scaled.gainmap=gain
        }catch(failure:Throwable){if(scaled!==decoded)scaled.recycle();throw failure}
        if(scaled!==decoded)decoded.recycle()
        return DecodedPhotoBitmap(scaled,header.advertised,ownedGain,actualEciSdrAllowed)
    }catch(failure:Throwable){
        if(!decoded.isRecycled)decoded.recycle()
        ownedGain?.recycle()
        throw failure
    }
}

/** Write baked `.cube` LUT [text] to a SAF [uri] (from CreateDocument). */
fun saveTextToUri(ctx: Context, uri: Uri, text: String) {
    writeVerifiedNewDocument(
        ctx,
        uri,
        text.toByteArray(Charsets.UTF_8),
        maxBytes = 64 * 1024 * 1024,
    )
}

/** Filesystem-safe `<film>_<print>_<size>.<cube|clf>` LUT filename from friendly stock names. */
fun lutFileName(film: String, print: String, size: Int, clf: Boolean): String {
    fun clean(s: String) = s.trim().ifEmpty { "lut" }.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
    return "${clean(film)}_${clean(print)}_$size.${if (clf) "clf" else "cube"}"
}

/**
 * Scene-linear luminance of the export [source] on the gain map grid of a [renderW]x[renderH]
 * render (see [SceneHighlightTap]), or null when the export carries no gain map. Must run while
 * the decoded source is still open, i.e. before the export closes it after simulate.
 */
internal fun captureSceneTapForGainmap(
    context: android.content.Context,
    source: LinearImage,
    params: com.argentroom.engine.SpektraParams,
    renderW: Int,
    renderH: Int,
    descriptor: OutputDescriptor,
): SceneLuma? {
    val contract = descriptor.metadata.hdrGainMap ?: return null
    if (Build.VERSION.SDK_INT < 34) return null
    val box = if (params.io.crop) {
        engineCropBox(source.width, source.height, params.io.cropCenter, params.io.cropSize)
            .takeIf { it.width >= 1 && it.height >= 1 }
    } else {
        null
    }
    val mapW = maxOf(1, (renderW + contract.downsample - 1) / contract.downsample)
    val mapH = maxOf(1, (renderH + contract.downsample - 1) / contract.downsample)
    val tap = source.acquireDataLease().use { lease ->
        SceneHighlightTap.capture(
            src = lease.data.duplicate().order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer(),
            srcW = source.width,
            srcH = source.height,
            box = box,
            mapW = mapW,
            mapH = mapH,
        )
    }
    return withFilmHalationGlow(
        tap, params, FilmHalationPreset.forProfile(context, params.filmProfile), maxOf(source.width, source.height), box?.width ?: source.width, renderW,
        contract.downsample,
    )
}
