// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import kotlin.math.min

/** Exact same aperture for all plates, regardless of which side of
 * PreviewView has space. Never feed a decoration back into its constraints. */
internal fun hoodGate(size: Size, rim: Float, landscape: Boolean, square: Boolean): Rect {
    val aspect = gateAspect(landscape, square)
    val w = min(size.width - 2f * rim, (size.height - 2f * rim) * aspect).coerceAtLeast(0f)
    val h = w / aspect
    return Rect(Offset((size.width - w) * .5f, (size.height - h) * .5f), Size(w, h))
}

/**
 * A passive, engraved film-EV index. Negative development, not sensor
 * compensation: the screen's existing labelled reset and accessible state
 * continue to carry the number. Never touch, resize or shade the preview.
 * Resolving a press does not depend on this display or its animation.
 */
@Composable
internal fun BoxScope.FilmIndex(
    landscape: Boolean, square: Boolean, filmEv: Float, dragging: Boolean, reduce: Boolean,
) {
    val ev = filmEv.coerceIn(SpCameraDevelop.EV_MIN, SpCameraDevelop.EV_MAX)
    val direct = rememberUpdatedState(ev)
    val animated = animateFloatAsState(
        ev, if (dragging || reduce) tween(0) else SpMotion.easeOut(145), label = "filmIndex",
    )
    val travel = if (dragging || reduce) direct else animated
    // Observe the moving value at draw time. EV motion does not rebuild
    // the 41 engraved strokes or invalidate the preview's measure pass.
    val scale = remember(landscape, square, travel) {
        Modifier.drawWithCache {
            val gate = hoodGate(size, HOOD_RAIL.toPx(), landscape, square)
            val upright = gate.left > gate.top
            val room = if (upright) gate.left else gate.top
            val span = if (upright) size.height else size.width
            if (room < 39.dp.toPx() || span < 218.dp.toPx() || gate.width < 2f) {
                return@drawWithCache onDrawBehind { }
            }
            val axis = if (upright) Offset(size.width - room * .48f, size.height * .5f)
                else Offset(size.width * .5f, room * .48f)
            val ink = SpStyle.ink
            val chrome = SpStyle.primary
            val accent = SpStyle.accent
            val half = Offset(99.dp.toPx(), 11.dp.toPx())
            val body = Rect(axis - half, axis + half)
            val inset = body.deflate(1.dp.toPx())
            val radius = CornerRadius(4.dp.toPx())
            val rim = Brush.verticalGradient(
                listOf(ink, ink, lerp(ink, chrome, .49f)), body.top, body.bottom,
            )
            val enamel = Brush.verticalGradient(
                listOf(ink, lerp(ink, chrome, .24f), lerp(ink, chrome, .18f)), inset.top, inset.bottom,
            )
            val stroke = Stroke(.85.dp.toPx().coerceAtLeast(1f))
            val notch = Stroke(1.4.dp.toPx().coerceAtLeast(1.5f))
            val lo = SpCameraDevelop.EV_MIN
            val hi = SpCameraDevelop.EV_MAX
            val steps = ((hi - lo) * 5).toInt()
            val track = axis + Offset(9.dp.toPx(), 0f)
            val unit = 16.dp.toPx()
            val marks = Path()
            val majors = Path()
            val nil = Path()
            for (i in 0..steps) {
                val stop = lo + i / 5f
                val x = track.x + unit * stop
                val path = when {
                    stop == 0f -> nil
                    i % 5 == 0 -> majors
                    else -> marks
                }
                path.moveTo(x, track.y + 3.dp.toPx())
                path.lineTo(x, track.y - (if (i % 5 == 0) 6.dp else 1.dp).toPx())
            }
            for (side in listOf(-1f, 1f)) {
                val x = track.x + side * 79.dp.toPx()
                val bar = 3.dp.toPx()
                majors.moveTo(x - bar, track.y)
                majors.lineTo(x + bar, track.y)
                if (side > 0f) {
                    majors.moveTo(x, track.y - bar)
                    majors.lineTo(x, track.y + bar)
                }
            }
            // Film-frame engraving on the left; not a camera meter.
            val icon = Rect(
                Offset(axis.x - 93.dp.toPx(), axis.y - 5.dp.toPx()), Size(11.dp.toPx(), 10.dp.toPx()),
            )
            majors.addRect(icon)
            for (y in listOf(icon.top + 2.dp.toPx(), icon.bottom - 2.dp.toPx())) {
                majors.moveTo(icon.left, y)
                majors.lineTo(icon.right, y)
            }
            val minor = chrome.copy(alpha = .41f)
            val major = chrome.copy(alpha = .77f)
            val datum = 3.dp.toPx()
            val index = 1.9.dp.toPx().coerceAtLeast(2f)
            onDrawBehind {
                rotate(if (upright) -90f else 0f, axis) {
                    drawRoundRect(rim, body.topLeft, body.size, radius)
                    drawRoundRect(enamel, inset.topLeft, inset.size, radius)
                    drawPath(marks, minor, style = stroke)
                    drawPath(majors, major, style = stroke)
                    drawPath(nil, chrome, style = notch)
                    val x = track.x + travel.value * unit
                    val dot = Offset(x, track.y + 2f * datum)
                    drawLine(accent, Offset(x, track.y - 2f * datum), dot, index)
                    drawLine(accent, dot - Offset(datum, 0f), dot + Offset(datum, 0f), index)
                }
            }
        }
    }
    Spacer(Modifier.matchParentSize().then(scale))
}
