// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import com.argentroom.app.silverphase.SpStyle
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val CURTAIN_MS = 208
private const val CONTACT_MS = 680

private fun ease(t: Float, start: Float, end: Float): Float {
    val x = ((t - start) / (end - start)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

internal data class ContactPose(
    val bounds: Rect,
    val degrees: Float,
    val opacity: Float,
    val edge: Float,
    val reveal: Float,
)

/** The aspect eases from finder to the *actual* cropped square thumbnail.
 * A shallow arc toward the centre of the device avoids cutting the scene
 * or covering the shutter for long. Never use a screen-size constant. */
internal fun contactPose(from: Rect, to: Rect, t: Float): ContactPose? {
    if (!from.isFinite || !to.isFinite || from.isEmpty || to.isEmpty ||
        !t.isFinite() || t !in 0f..1f
    ) return null
    val peel = ease(t, 0f, .33f)
    val fly = ease(t, .23f, .94f)
    val settle = ease(t, .83f, 1f)
    val hook = 4f * fly * (1f - fly)
    // Keep the swept silhouette inside the near edge as the card lands.
    val short = min(from.width, from.height)
    val p = from.center + (to.center - from.center) * fly
    val middle = p + Offset(
        x = (from.center.x - to.center.x) * hook * .085f,
        y = -min(short * .092f, kotlin.math.abs(to.center.y - from.center.y) * .18f) * hook,
    )
    fun measure(a: Float, b: Float): Float =
        a * (1f - .19f * peel) * (1f - fly) + b * fly * (.91f + .09f * settle)
    val w = measure(from.width, to.width)
    val h = measure(from.height, to.height)
    return ContactPose(
        bounds = Rect(middle - Offset(w, h) / 2f, Size(w, h)),
        degrees = (if (to.center.x > from.center.x) 1f else -1f) * (peel - fly) * 3.75f,
        opacity = ease(t, 0f, .13f) * (1f - settle),
        edge = ease(t, 0f, .21f) * (1f - ease(t, .63f, .92f)),
        reveal = ease(t, .05f, .53f),
    )
}

/** Each token has a separate clock. A new shot removes its predecessor
 * without running a late "finished" callback against the next animation.
 * Read the running time only in draw, not in the CameraX content tree. */
@Composable
private fun CameraClock(
    token: Long, duration: Int,
    content: @Composable (time: () -> Float) -> Unit,
) {
    val clock = remember(token) { Animatable(0f) }
    var done by remember(token) { mutableStateOf(false) }
    LaunchedEffect(token) {
        clock.animateTo(1f, tween(duration, easing = LinearEasing))
        done = true
    }
    if (!done) content { clock.value }
}

@Composable
internal fun CaptureCurtain(token: Long, modifier: Modifier) {
    CameraClock(token, CURTAIN_MS) { t -> CurtainDrawing(modifier, t) }
}

/** The inner edges describe a regular octagon. Adjacent vanes share
 * the same curved seam after a 45 degree rotation. Cache the gradients
 * and reuse one path for all eight blades, including on 120 Hz displays. */
@Composable
internal fun CurtainDrawing(modifier: Modifier, time: () -> Float) {
    Spacer(modifier.drawWithCache {
        val outer = Offset(size.width * .5f, size.height * .5f).getDistance() * 1.12f
        val blade = Path()
        val metal = Brush.radialGradient(
            listOf(Color(0xff3b3936), Color(0xff262629), Color(0xff0c0c0e)),
            center = Offset.Zero, radius = outer,
        )
        val seam = Color(0xff080809)
        val silver = Color(0xffaaa395)
        val rim = .65.dp.toPx()
        onDrawBehind {
            val t = time()
            val travel = ease(t, 0f, .276f) * (1f - ease(t, .336f, 1f))
            if (travel <= .001f || outer < 1f) return@onDrawBehind
            val radius = outer * (1f - travel)
            val x = radius * .92388f
            val y = radius * .3826834f
            val a = x + (outer - radius) * .48f
            val b = -y - (outer - radius) * .28f
            blade.reset()
            blade.moveTo(x, -y)
            blade.quadraticTo(a, b, outer, -outer * .65f)
            blade.lineTo(outer * 1.166726f, outer * .247487f)
            blade.quadraticTo((a-b)*.707107f, (a+b)*.707107f, x, y)
            blade.close()
            clipRect {
                translate(center.x, center.y) {
                    repeat(8) { n ->
                        rotate(n * 45f + 32f * travel, Offset.Zero) {
                            drawPath(blade, metal)
                            drawPath(blade, seam, style = Stroke(rim))
                            drawLine(silver, Offset(x+rim, -y), Offset(x+rim, y), rim,
                                alpha = .42f * (1f-travel))
                        }
                    }
                }
            }
        }
    })
}

/** Same index marks as the shutter dial. Finite handoff lifetime is
 * owned by the camera binding, never a timer pretending a frame arrived. */
@Composable
internal fun ApertureIndex(modifier: Modifier, tint: Color, reduce: Boolean) {
    val spin = if (reduce) null else rememberInfiniteTransition(label="index").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1150, easing=LinearEasing)), label="transport")
    Canvas(modifier) {
        val r = size.minDimension * .46f
        rotate(spin?.value ?: 0f) {
            repeat(8) { i ->
                rotate(45f*i) {
                    drawLine(tint, center + Offset(-.28f*r, -.52f*r), center + Offset(.47f*r,-.83f*r),
                        r * .125f, alpha = .3f + .10f*i, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
internal fun FinderLensChange(reduce: Boolean) {
    Box(Modifier.fillMaxSize().background(Color(0xff151516).copy(alpha=.38f)), contentAlignment=Alignment.Center) {
        ApertureIndex(Modifier.size(34.dp), SpStyle.accent, reduce)
    }
}

private enum class ContactState { PENDING, WAITING, FLYING, RETIRED }

/** Timeout for starting the proof, never for completing an accepted one.
 * Only the saved JPEG is eligible. A review, the film tray, switching off
 * motion, or losing the shot retires this token without replay on return. */
@Composable
internal fun CaptureContact(
    token: Long, picture: ImageBitmap?, from: Rect, to: Rect, modifier: Modifier,
    eligible: Boolean, suppressed: Boolean,
) {
    var state by remember(token) {
        mutableStateOf(if (suppressed) ContactState.RETIRED else ContactState.PENDING)
    }
    val ready = picture != null && picture.width > 0 && picture.height > 0 &&
        from.isFinite && !from.isEmpty && to.isFinite && !to.isEmpty
    LaunchedEffect(token, eligible, ready, suppressed) {
        when {
            state == ContactState.RETIRED -> Unit
            suppressed -> state = ContactState.RETIRED
            eligible && ready -> state = ContactState.FLYING
            state == ContactState.FLYING || state == ContactState.WAITING -> state = ContactState.RETIRED
            eligible -> {
                state = ContactState.WAITING
                delay(1800)
                state = ContactState.RETIRED
            }
        }
    }
    if (eligible && !suppressed && ready && state == ContactState.FLYING && picture != null) {
        CameraClock(token, CONTACT_MS) { time ->
            ContactDrawing(picture, from, to, modifier, time)
        }
    }
}

/** A single sampled JPEG. No blur, pixel readback, network, second
 * development or full-screen off-screen layer. The amber edge is a
 * decorative border; the centre of the photograph is not colour graded. */
@Composable
internal fun ContactDrawing(
    picture: ImageBitmap, from: Rect, to: Rect, modifier: Modifier, time: () -> Float,
) {
    Canvas(modifier) {
        if (picture.width <= 0 || picture.height <= 0) return@Canvas
        val pose = contactPose(from, to, time()) ?: return@Canvas
        val box = pose.bounds
        val a = pose.opacity
        val rim = min(12.dp.toPx(), min(box.width, box.height) * .061f) * pose.edge
        if (a <= .001f || box.width < 2f || box.height < 2f) return@Canvas
        rotate(pose.degrees, box.center) {
            val r = CornerRadius((2f + 3f * pose.edge).dp.toPx())
            for (layer in 3 downTo 1) {
                val lift = layer * 2.dp.toPx() * pose.edge
                drawRoundRect(SpStyle.ink, box.topLeft + Offset(0f, lift), box.size, r, alpha = .16f * a)
            }
            drawRoundRect(SpStyle.ink, box.topLeft, box.size, r, alpha = a)
            val frame = box.deflate(rim)
            val aspect = frame.width / frame.height
            // Crop at source, never stretch a mirrored or landscape capture.
            val w = min(picture.width, max(1, (picture.height * aspect).roundToInt()))
            val h = min(picture.height, max(1, (picture.width / aspect).roundToInt()))
            drawImage(
                picture,
                srcOffset = IntOffset((picture.width - w) / 2, (picture.height - h) / 2),
                srcSize = IntSize(w, h),
                dstOffset = IntOffset(frame.left.roundToInt(), frame.top.roundToInt()),
                dstSize = IntSize(frame.width.roundToInt(), frame.height.roundToInt()),
                alpha = a,
                filterQuality = FilterQuality.Low,
            )
            if (pose.reveal < 1f) {
                val y = frame.top + frame.height * pose.reveal
                drawRect(
                    SpStyle.ink, Offset(frame.left, y), Size(frame.width, frame.bottom - y),
                    alpha = .36f * a * (1f - pose.reveal),
                )
                drawLine(
                    SpStyle.primary.copy(alpha = .42f * a * (1f - pose.reveal)),
                    Offset(frame.left, y), Offset(frame.right, y), 1.dp.toPx(),
                )
            }
            if (rim > 1f) {
                val n = (box.width / max(1f, 23.dp.toPx())).roundToInt().coerceIn(4, 20)
                val step = frame.width / n
                val hole = Size(min(rim * .66f, step * .45f), rim * .35f)
                repeat(n) { i ->
                    val x = frame.left + step * (i + .5f) - hole.width * .5f
                    val tint = if (i == (pose.reveal * (n-1)).roundToInt()) SpStyle.accent else SpStyle.secondaryText
                    drawRoundRect(tint, Offset(x, box.top + rim * .3f), hole, CornerRadius(1.4f), alpha = a)
                    drawRoundRect(tint, Offset(x, frame.bottom + rim * .3f), hole, CornerRadius(1.4f), alpha = a)
                }
            }
            drawRoundRect(
                SpStyle.accent, box.topLeft, box.size, r, alpha = .64f * a,
                style = Stroke(.85.dp.toPx()),
            )
        }
    }
}
