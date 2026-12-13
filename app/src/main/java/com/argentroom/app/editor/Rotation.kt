/*
 * Argentroom for Android — source-image rotation.
 *
 * Rotation is applied to the decoded [LinearImage] BEFORE it is handed to the engine,
 * so both the live preview render and the full-resolution export reflect the same
 * orientation. A [LinearImage] lease exposes a direct, native-order ByteBuffer of
 * interleaved RGB float32 in row-major order: floatIndex = (y * width + x) * 3 + c.
 */
package com.argentroom.app.editor

import com.argentroom.app.library.*
import com.argentroom.app.render.*
import androidx.exifinterface.media.ExifInterface
import com.argentroom.engine.LinearImage
import com.argentroom.engine.NativeBufferOwner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference

// Allocate the backing buffer for a rotated/flipped LinearImage of [floats] float32 elements.
// Above ~64 MB the buffer is allocated OFF the managed heap (native malloc) so a full-res
// export rotation of a large image (e.g. a 12 MP photo = 144 MB) doesn't OOM the ~256 MB ART
// heap — exactly the managed-buffer trap that hit the decode path. Small (preview-scale)
// buffers stay managed (GC handles them). Returns the buffer + the matching LinearImage
// onClose (null for managed). Large-buffer coordinator denial fails closed; it is
// never reallocated on the ART heap outside the process budget.
private const val ROT_OFFHEAP_THRESHOLD_FLOATS = 16_000_000  // ~64 MB of float32

internal fun allocRotBuf(floats: Int): Pair<ByteBuffer, AutoCloseable?> {
    if (floats > ROT_OFFHEAP_THRESHOLD_FLOATS) {
        // Lease construction may itself fail after native admission. Always retire
        // the allocator; on success the acquired lease keeps the pixels alive.
        val lease = NativeBufferOwner.allocate(floats.toLong() * 4).use { it.acquireDataLease() }
        return handoffOrClose(lease) { retainedLease ->
            retainedLease.data.order(ByteOrder.nativeOrder()) to retainedLease
        }
    }
    // Long-widen the byte count (floats * 4 overflows Int above ~536M floats) and fail
    // loudly rather than allocate a wrong-sized buffer, mirroring the off-heap branch above.
    val bytes = floats.toLong() * 4
    if (bytes > Int.MAX_VALUE) throw OutOfMemoryError("rotation buffer too large: $bytes bytes")
    return ByteBuffer.allocateDirect(bytes.toInt()).order(ByteOrder.nativeOrder()) to null
}

internal fun checkedRotationBytes(width: Int, height: Int): Int {
    require(width > 0 && height > 0) { "invalid rotation dimensions ${width}x$height" }
    val bytes = try {
        Math.multiplyExact(
            Math.multiplyExact(width.toLong(), height.toLong()),
            3L * Float.SIZE_BYTES,
        )
    } catch (failure: ArithmeticException) {
        throw IllegalArgumentException("rotation dimensions overflow: ${width}x$height", failure)
    }
    require(bytes <= Int.MAX_VALUE) {
        "rotation buffer exceeds ByteBuffer limit: $bytes bytes"
    }
    return bytes.toInt()
}

internal fun LinearImage.checkedRotationSourceWindow(data: ByteBuffer): ByteBuffer {
    val requiredBytes = checkedRotationBytes(width, height)
    val logical = data.duplicate().order(ByteOrder.nativeOrder())
    require(logical.remaining() >= requiredBytes) {
        "rotation buffer is truncated: ${logical.remaining()} < $requiredBytes bytes"
    }
    logical.limit(logical.position() + requiredBytes)
    return logical.slice().order(ByteOrder.nativeOrder())
}

/** Clockwise rotation applied to the source before simulation. */
enum class SourceRotation(val degrees: Int) {
    NONE(0), CW90(90), CW180(180), CW270(270);

    /** Next 90-degree clockwise step. */
    fun next(): SourceRotation = when (this) {
        NONE -> CW90
        CW90 -> CW180
        CW180 -> CW270
        CW270 -> NONE
    }

    /** Compose two clockwise rotations (this THEN [other]); returns the net step. */
    fun then(other: SourceRotation): SourceRotation =
        fromDegrees(degrees + other.degrees)

    companion object {
        fun fromDegrees(deg: Int): SourceRotation = when (((deg % 360) + 360) % 360) {
            90 -> CW90
            180 -> CW180
            270 -> CW270
            else -> NONE
        }
    }
}

/**
 * The decoded-image geometry op derived from an EXIF Orientation tag: a clockwise
 * [rotation] plus an optional horizontal [flipH] mirror. Covers all 8 TIFF/EXIF
 * orientation values. EXIF is applied to the decoded [LinearImage] as a baseline,
 * BEFORE the user's manual [SourceRotation] steps, so imports appear upright.
 */
data class ExifOrientation(val rotation: SourceRotation, val flipH: Boolean) {
    val isIdentity: Boolean get() = rotation == SourceRotation.NONE && !flipH

    companion object {
        val NONE = ExifOrientation(SourceRotation.NONE, false)

        /** Map an [ExifInterface.TAG_ORIENTATION] value to a rotation (+ optional H flip). */
        fun fromExif(orientation: Int): ExifOrientation = when (orientation) {
            ExifInterface.ORIENTATION_NORMAL,
            ExifInterface.ORIENTATION_UNDEFINED -> NONE
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                ExifOrientation(SourceRotation.NONE, true)
            ExifInterface.ORIENTATION_ROTATE_180 ->
                ExifOrientation(SourceRotation.CW180, false)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                ExifOrientation(SourceRotation.CW180, true)
            // Transpose: mirror across the main diagonal. Applied here as flip H FIRST, then
            // the turn ([applyExif]), that is flip H then 270 CW. (C05: these two were
            // swapped -- written as "rotate then flip" but applied flip-first -- which
            // turned every mirrored quarter-turn photo upside down, e.g. every portrait
            // front-camera shot, whose JPEG CameraX tags mirrored.)
            ExifInterface.ORIENTATION_TRANSPOSE ->
                ExifOrientation(SourceRotation.CW270, true)
            ExifInterface.ORIENTATION_ROTATE_90 ->
                ExifOrientation(SourceRotation.CW90, false)
            // Transverse: mirror across the anti-diagonal = flip H, then 90 CW.
            ExifInterface.ORIENTATION_TRANSVERSE ->
                ExifOrientation(SourceRotation.CW90, true)
            ExifInterface.ORIENTATION_ROTATE_270 ->
                ExifOrientation(SourceRotation.CW270, false)
            else -> NONE
        }
    }
}

/**
 * Apply an [ExifOrientation] baseline to this image. The horizontal flip is applied
 * FIRST (in the source pixel grid), then the clockwise rotation, matching the EXIF
 * decode convention where the stored orientation describes how to upright the pixels.
 */
fun LinearImage.applyExif(
    orientation: ExifOrientation,
    isCancelled: () -> Boolean = { false },
): LinearImage {
    return orientedForDecode(orientation, SourceRotation.NONE, isCancelled = isCancelled)
}

/** Return a new [LinearImage] mirrored left-to-right (horizontal flip). */
fun LinearImage.flippedHorizontal(
    isCancelled: () -> Boolean = { false },
): LinearImage = applyExif(ExifOrientation(SourceRotation.NONE, true), isCancelled)

// Below this many pixels a rotation is not worth spawning threads for; preview-scale
// images stay single-threaded.
private const val ROT_PARALLEL_MIN_PIXELS = 64_000L

// Transpose tile edge, in pixels. 64x64x3 float32 is ~49 KB, so a tile plus its
// destination run stays inside L2 while the runs are long enough (192 floats) for the
// bulk write to pay for itself.
private const val ROT_TILE = 64

private fun throwIfRotationCancelled(isCancelled: () -> Boolean) {
    if (isCancelled()) throw CancellationException("source rotation cancelled")
}

internal fun defaultRotWorkers(pixels: Long): Int =
    if (pixels < ROT_PARALLEL_MIN_PIXELS) 1
    else Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

/**
 * Return a new [LinearImage] rotated clockwise by [rotation]. NONE keeps the original.
 * For 90/270 the width and height are swapped. See [orientedForDecode] for ownership.
 */
fun LinearImage.rotated(
    rotation: SourceRotation,
    isCancelled: () -> Boolean = { false },
): LinearImage = rotatedWithWorkers(
    rotation,
    defaultRotWorkers(width.toLong() * height),
    isCancelled,
)

internal fun LinearImage.rotatedWithWorkers(
    rotation: SourceRotation,
    workers: Int,
    isCancelled: () -> Boolean = { false },
): LinearImage {
    return orientedForDecode(ExifOrientation.NONE, rotation, workers, isCancelled)
}

/**
 * Consume one exclusively owned decode: mirror in the stored pixel grid FIRST, then apply
 * the EXIF turn and the user's turn. Quarter turns compose exactly. Do not move a mirror
 * past a turn, or fold interpolated straightening into this integer permutation.
 *
 * If two turns cancel, a writable, tightly bounded input remains the owned result.
 * A padded/offset or read-only input still gets the same normalised writable window as
 * separate transforms would produce. No other caller may keep using a consumed image.
 * On failure, close both owners after all workers have joined.
 */
internal fun LinearImage.orientedForDecode(
    orientation: ExifOrientation,
    manual: SourceRotation,
    workers: Int = defaultRotWorkers(width.toLong() * height),
    isCancelled: () -> Boolean = { false },
): LinearImage {
    if (orientation.isIdentity && manual == SourceRotation.NONE) return this
    val rotation = orientation.rotation.then(manual)
    val flip = orientation.flipH
    var output: LinearImage? = null
    try {
        throwIfRotationCancelled(isCancelled)
        acquireDataLease().use { source ->
            val pixels = checkedRotationSourceWindow(source.data)
            if (!flip && rotation == SourceRotation.NONE && !source.data.isReadOnly &&
                source.data.capacity() == pixels.remaining()
            ) {
                throwIfRotationCancelled(isCancelled)
                return this
            }
            val transposed = rotation == SourceRotation.CW90 || rotation == SourceRotation.CW270
            val nw = if (transposed) height else width
            val nh = if (transposed) width else height
            val (out, lease) = allocRotBuf(pixels.remaining() / Float.SIZE_BYTES)
            output = if (lease != null) {
                LinearImage.fromDataLease(out, nw, nh, colorSpace, lease)
            } else {
                LinearImage(out, nw, nh, colorSpace)
            }
            orientPixels(pixels, out, width, height, rotation, flip, workers, isCancelled)
        }
        close()
        return checkNotNull(output)
    } catch (failure: Throwable) {
        try {
            output?.close()
        } finally {
            close()
        }
        throw failure
    }
}

/**
 * Copy three raw 32-bit words per pixel. No colour arithmetic or float canonicalisation:
 * signed zero, HDR and NaN payloads are bit patterns here. Keep bulk I/O and the tiled
 * transpose (see docs/research/perf-lab.md §16.6); a mirror alters only the destination
 * row of a transposed column, never the run's direction.
 */
private fun orientPixels(
    sourceWindow: ByteBuffer,
    outBuf: ByteBuffer,
    w: Int,
    h: Int,
    rotation: SourceRotation,
    flip: Boolean,
    workers: Int,
    isCancelled: () -> Boolean,
) {
    val ch = 3
    val transposed = rotation == SourceRotation.CW90 || rotation == SourceRotation.CW270
    val parallelFailure = AtomicReference<Throwable?>(null)
    fun isWorkCancelled(): Boolean = parallelFailure.get() != null || isCancelled()

    // A 180° turn reverses both axes; a source mirror cancels its X reversal.
    fun copyRows(src: IntBuffer, dst: IntBuffer, y0: Int, y1: Int) {
        val upsideDown = rotation == SourceRotation.CW180
        val reverse = upsideDown != flip
        // Bound per-worker scratch and cancellation granularity even for a wide panorama.
        val span = minOf(w, 8192)
        val input = IntArray(span * ch)
        val run = if (reverse) IntArray(input.size) else input
        for (y in y0 until y1) {
            val dy = if (upsideDown) h - 1 - y else y
            var left = 0
            while (left < w) {
                throwIfRotationCancelled(::isWorkCancelled)
                val count = minOf(span, w - left)
                val dx = if (reverse) w - left - count else left
                src.position((y * w + left) * ch)
                src.get(input, 0, count * ch)
                if (reverse) {
                    for (i in 0 until count) {
                        val s = i * ch
                        val d = (count - 1 - i) * ch
                        run[d] = input[s]; run[d + 1] = input[s + 1]; run[d + 2] = input[s + 2]
                    }
                }
                dst.position((dy * w + dx) * ch)
                dst.put(run, 0, count * ch)
                left += count
            }
        }
    }

    // 90/270: the destination is a COLUMN, so a row-at-a-time pass can only scatter. Work
    // a tile at a time so each source column makes a contiguous destination row run.
    fun transposeCols(src: IntBuffer, dst: IntBuffer, xStart: Int, xEnd: Int) {
        val tile = IntArray(ROT_TILE * ROT_TILE * ch)
        val run = IntArray(ROT_TILE * ch)
        var xb = xStart
        while (xb < xEnd) {
            throwIfRotationCancelled(::isWorkCancelled)
            val xw = minOf(ROT_TILE, xEnd - xb)
            var yb = 0
            while (yb < h) {
                throwIfRotationCancelled(::isWorkCancelled)
                val yh = minOf(ROT_TILE, h - yb)
                for (j in 0 until yh) {
                    src.position(((yb + j) * w + xb) * ch)
                    src.get(tile, j * xw * ch, xw * ch)
                }
                for (i in 0 until xw) {
                    val x = xb + i
                    val sourceX = if (flip) w - 1 - x else x
                    val drow: Int
                    val dcol0: Int
                    if (rotation == SourceRotation.CW90) {
                        // Destination columns descend in y.
                        drow = sourceX
                        dcol0 = h - (yb + yh)
                        for (j in 0 until yh) {
                            val k = (yh - 1 - j) * ch
                            val s = (j * xw + i) * ch
                            run[k] = tile[s]; run[k + 1] = tile[s + 1]; run[k + 2] = tile[s + 2]
                        }
                    } else {
                        // Destination columns ascend in y.
                        drow = w - 1 - sourceX
                        dcol0 = yb
                        for (j in 0 until yh) {
                            val k = j * ch
                            val s = (j * xw + i) * ch
                            run[k] = tile[s]; run[k + 1] = tile[s + 1]; run[k + 2] = tile[s + 2]
                        }
                    }
                    dst.position((drow * h + dcol0) * ch)
                    dst.put(run, 0, yh * ch)
                }
                yb += yh
            }
            xb += xw
        }
    }

    // Each worker takes its OWN buffer duplicates: an IntBuffer's position is per-view,
    // so sharing one across threads would corrupt the bulk transfers above.
    fun work(a: Int, b: Int) {
        val src = sourceWindow.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer()
        val dst = outBuf.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer()
        if (transposed) transposeCols(src, dst, a, b) else copyRows(src, dst, a, b)
    }

    // Split 0/180 by source ROW and 90/270 by source COLUMN. In both cases the destination
    // ROW is then a function of the split variable alone, so every worker owns whole
    // destination rows — no shared element, and no false sharing either.
    val axis = if (transposed) w else h
    val n = workers.coerceIn(1, minOf(axis, 8))
    if (n == 1) {
        work(0, axis)
    } else {
        val per = (axis + n - 1) / n
        val threads = ArrayList<Thread>(n - 1)
        fun guardedWork(a: Int, b: Int) {
            try {
                work(a, b)
            } catch (failure: Throwable) {
                parallelFailure.compareAndSet(null, failure)
            }
        }
        try {
            var start = per
            while (start < axis) {
                val a = start
                val b = minOf(start + per, axis)
                val thread = Thread { guardedWork(a, b) }
                threads += thread
                thread.start()
                start = b
            }
            guardedWork(0, minOf(per, axis))
        } catch (failure: Throwable) {
            parallelFailure.compareAndSet(null, failure)
        } finally {
            var interrupted = false
            for (thread in threads) {
                while (thread.isAlive) {
                    try {
                        thread.join()
                    } catch (failure: InterruptedException) {
                        interrupted = true
                        parallelFailure.compareAndSet(null, failure)
                    }
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
        parallelFailure.get()?.let { throw it }
    }
    throwIfRotationCancelled(isCancelled)
}
