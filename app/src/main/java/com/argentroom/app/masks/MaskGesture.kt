/*
 * Argentroom for Android — mask-geometry gesture math. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The pure, JVM-testable core of the draw-on-the-preview mask overlay: hit-test which handle a press
 * grabbed, and turn a drag into updated normalized geometry. No Compose / Android types here (the
 * composable passes plain pixels + normalized deltas), so the error-prone coordinate logic is unit
 * tested without a device — only the rendering + gesture wiring in MaskGeometryOverlay need the screen.
 *
 * Geometry stays NORMALIZED (0..1), exactly as [MaskComponent] stores it, so one edit drives the draft,
 * the zoom ROI and the export identically (resolution-independent), like the rest of the mask model.
 */
package com.argentroom.app.masks
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

object MaskGesture {
    /** Negative handles put an unreachable positive grip on the opposite side.
     * Their sign stays captured from DOWN until release, including crossings. */
    enum class Handle { NONE, MOVE, RX, RY, RX_NEGATIVE, RY_NEGATIVE, P0, P1 }

    private const val MIN_RADIUS = 0.02f
    private const val HIT_FRAC = 0.06f

    /** Use exactly the axes of Radial.alphaAt. Map to pixels only at the
     * boundary: rotating a pixel-space oval would be wrong on non-square images. */
    internal class Axes(val shape: MaskComponent.Radial) {
        private val angle = shape.angleDeg * (Math.PI.toFloat() / 180f)
        val cosine = cos(angle)
        val sine = sin(angle)

        fun x(u: Float, v: Float) = shape.cx + shape.rx * cosine * u - shape.ry * sine * v
        fun y(u: Float, v: Float) = shape.cy + shape.rx * sine * u + shape.ry * cosine * v

        private fun sign(u: Float, v: Float): Float =
            if (x(u, v) in 0f..1f && y(u, v) in 0f..1f) 1f else -1f

        val xGrip = sign(1f, 0f)
        val yGrip = sign(0f, 1f)
    }

    /** Choose the nearest contact, not necessarily the first handle drawn.
     * Leave a centre target between the two grips on small shapes. */
    fun pick(shape: MaskComponent, px: Float, py: Float, canvasW: Int, canvasH: Int): Handle {
        if (canvasW <= 0 || canvasH <= 0) return Handle.MOVE
        if (!px.isFinite() || !py.isFinite()) return Handle.NONE
        val w = canvasW.toFloat()
        val h = canvasH.toFloat()
        val tol = HIT_FRAC * minOf(w, h)
        fun distance(x: Float, y: Float) = hypot(px - x * w, py - y * h)
        return when (shape) {
            is MaskComponent.Radial -> with(Axes(shape)) {
                val a = distance(x(xGrip, 0f), y(xGrip, 0f))
                val b = distance(x(0f, yGrip), y(0f, yGrip))
                when {
                    minOf(a, b) > tol || distance(shape.cx, shape.cy) < minOf(a, b) -> Handle.MOVE
                    a <= b -> if (xGrip > 0) Handle.RX else Handle.RX_NEGATIVE
                    else -> if (yGrip > 0) Handle.RY else Handle.RY_NEGATIVE
                }
            }
            is MaskComponent.Linear -> {
                val a = distance(shape.x0, shape.y0)
                val b = distance(shape.x1, shape.y1)
                when {
                    minOf(a, b) > tol -> Handle.MOVE
                    a <= b -> Handle.P0
                    else -> Handle.P1
                }
            }
            is MaskComponent.Semantic, is BoundSemantic -> Handle.NONE
        }
    }

    /** Convert normalized motion to radius along the grabbed axis. When
     * translating a gradient, stop both endpoints together at the image edge. */
    fun applyDrag(shape: MaskComponent, handle: Handle, dx: Float, dy: Float): MaskComponent {
        if (!dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) return shape
        return when (shape) {
            is MaskComponent.Radial -> when (handle) {
                Handle.MOVE -> shape.copy(cx = c01(shape.cx + dx), cy = c01(shape.cy + dy))
                Handle.RX, Handle.RX_NEGATIVE -> with(Axes(shape)) {
                    val delta = cosine * dx + sine * dy
                    shape.copy(rx = (shape.rx + if (handle == Handle.RX) delta else -delta).coerceIn(MIN_RADIUS, 1f))
                }
                Handle.RY, Handle.RY_NEGATIVE -> with(Axes(shape)) {
                    val delta = -sine * dx + cosine * dy
                    shape.copy(ry = (shape.ry + if (handle == Handle.RY) delta else -delta).coerceIn(MIN_RADIUS, 1f))
                }
                else -> shape
            }
            is MaskComponent.Linear -> when (handle) {
                Handle.P0 -> shape.copy(x0 = c01(shape.x0 + dx), y0 = c01(shape.y0 + dy))
                Handle.P1 -> shape.copy(x1 = c01(shape.x1 + dx), y1 = c01(shape.y1 + dy))
                Handle.MOVE -> {
                    val x = travel(shape.x0, shape.x1, dx)
                    val y = travel(shape.y0, shape.y1, dy)
                    shape.copy(x0 = shape.x0 + x, y0 = shape.y0 + y, x1 = shape.x1 + x, y1 = shape.y1 + y)
                }
                else -> shape
            }
            is MaskComponent.Semantic, is BoundSemantic -> shape
        }
    }

    private fun travel(a: Float, b: Float, d: Float): Float =
        d.coerceIn(minOf(0f, -minOf(a, b)), maxOf(0f, 1f - maxOf(a, b)))

    private fun c01(v: Float) = v.coerceIn(0f, 1f)
}
