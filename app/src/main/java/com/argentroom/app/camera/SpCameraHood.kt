// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spClickable
import java.util.Locale
import kotlin.math.min

internal val HOOD_RAIL = 11.dp

internal fun gateAspect(landscape: Boolean, square: Boolean): Float =
    if (square) 1f else if (landscape) 4f / 3f else 3f / 4f

/** Four folding plates outside the metered area. There is no shader or
 * colour mask over the subject. Precompute the geometry and metal ramps only
 * when the available area or gate changes, never on each preview frame. */
internal fun Modifier.foldHood(landscape: Boolean, square: Boolean): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val rim = HOOD_RAIL.toPx()
    val a = gateAspect(landscape, square)
    val fw = min((w - 2f * rim), (h - 2f * rim) * a).coerceAtLeast(0f)
    val fh = fw / a
    val gate = Rect((w - fw) * .5f, (h - fh) * .5f, (w + fw) * .5f, (h + fh) * .5f)
    val mouth = gate.inflate(4.dp.toPx())
    val lip = Rect(Offset.Zero, size).deflate(1.dp.toPx())
    val pts = listOf(lip.topLeft, lip.topRight, lip.bottomRight, lip.bottomLeft)
    val corners = listOf(mouth.topLeft, mouth.topRight, mouth.bottomRight, mouth.bottomLeft)
    // The ramp is interpolated in Oklab. A .1 lightness over black can
    // collapse into the OLED floor; leave the lip legible without veiling
    // the subject. All four ramps are still cached behind the movie plane.
    val rake = listOf(.32f, .215f, .255f, .287f)
    val walls = List(4) { i ->
        val j = (i + 1) % 4
        val p = Path().apply {
            moveTo(pts[i].x, pts[i].y)
            lineTo(pts[j].x, pts[j].y)
            lineTo(corners[j].x, corners[j].y)
            lineTo(corners[i].x, corners[i].y)
            close()
        }
        val from = (pts[i] + pts[j]) * .5f
        val into = (corners[i] + corners[j]) * .5f
        p to Brush.linearGradient(
            0f to lerp(SpStyle.ink, SpStyle.primary, rake[i]),
            .22f to lerp(SpStyle.ink, SpStyle.primary, rake[i] * .86f),
            .83f to lerp(SpStyle.ink, SpStyle.primary, rake[i] * .48f),
            1f to SpStyle.ink, start = from, end = into,
        )
    }
    val bright = SpStyle.primary.copy(alpha = .24f)
    val low = SpStyle.primary.copy(alpha = .045f)
    val chamfer = Brush.linearGradient(
        listOf(bright, low, bright, low, bright), start = mouth.topLeft, end = mouth.bottomRight,
    )
    val line = .8.dp.toPx().coerceAtLeast(1f)
    val stroke = Stroke(line)
    val length = 11.dp.toPx()
    val etch = gate.inflate(2.dp.toPx())
    val mark = listOf(etch.topLeft, etch.topRight, etch.bottomRight, etch.bottomLeft)
    onDrawBehind {
        drawRect(SpStyle.ink)
        if (fw < 2f || fh < 2f) return@onDrawBehind
        walls.forEachIndexed { i, (path, paint) ->
            drawPath(path, paint)
            drawLine(SpStyle.ink.copy(alpha = .75f), pts[i], corners[i], line)
        }
        drawRect(chamfer, lip.topLeft, lip.size, style = stroke)
        drawRect(chamfer, mouth.topLeft, mouth.size, style = stroke)
        mark.forEachIndexed { i, corner ->
            val color = if (i == 0) SpStyle.accent else SpStyle.primary.copy(alpha = .53f)
            drawLine(color, corner, corner + Offset(if (i == 0 || i == 3) length else -length, 0f), line)
            drawLine(color, corner, corner + Offset(0f, if (i < 2) length else -length), line)
        }
        // Two amber centre indexes on the wall, not on the focusing screen.
        val inset = 1.5.dp.toPx()
        drawLine(SpStyle.accent, mouth.topCenter - Offset(0f, inset), mouth.topCenter - Offset(0f, 3f * inset), line)
        drawLine(SpStyle.accent, mouth.bottomCenter + Offset(0f, inset), mouth.bottomCenter + Offset(0f, 3f * inset), line)
    }
}

/** Index is the last *accepted* roll entry in this process, not a pretend
 * remaining exposure count or a promise that the print has already saved. */
@Composable
internal fun CameraEngraving(id: Long, reduce: Boolean, modifier: Modifier, wide: Boolean = true) {
    val label = stringResource(R.string.camera_drive_index, id)
    Column(modifier.clearAndSetSemantics { contentDescription = label }) {
        if (wide) {
            Text(
                stringResource(R.string.app_name).uppercase(Locale.ROOT),
                color = SpStyle.primary.copy(alpha = .88f), fontSize = 10.sp, letterSpacing = 1.4.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            )
        }
        AnimatedContent(
            targetState = id, label = "advanceFrame",
            transitionSpec = {
                if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (slideInVertically(SpMotion.easeOut(205)) { it } + fadeIn(tween(135))) togetherWith
                    (slideOutVertically(SpMotion.easeOut(180)) { -it } + fadeOut(tween(95)))
            },
        ) { shot ->
            Text(
                "Nº " + shot.toString().padStart(3, '0'), color = SpStyle.accent,
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                lineHeight = 14.sp, letterSpacing = .8.sp, maxLines = 1, softWrap = false,
            )
        }
    }
}

/** The crop is in the saved recipe; the original stays full size. Only the
 * little mask icon animates, not PreviewView's buffer dimensions. */
@Composable
internal fun FrameMask(square: Boolean, enabled: Boolean, rotation: Float, reduce: Boolean, toggle: () -> Unit) {
    val action = stringResource(if (square) R.string.camera_drive_frame_full else R.string.camera_drive_frame_square)
    val position by animateFloatAsState(
        if (square) 1f else 0f, if (reduce) tween(0) else SpMotion.easeOut(190), label = "cornerMask",
    )
    Box(
        Modifier.size(SpDesign.hitSize).spClickable(enabled, onClick = toggle)
            .semantics { contentDescription = action }.rotate(rotation),
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (!enabled) SpStyle.muted else if (square) SpStyle.accent else SpStyle.primary
        Canvas(Modifier.size(28.dp)) {
            val side = 20.dp.toPx()
            val span = side * (1.28f - .28f * position)
            val r = CornerRadius(2.3.dp.toPx())
            drawRoundRect(
                ink, center - Offset(span, side) * .5f, Size(span, side), r, style = Stroke(1.4.dp.toPx()),
            )
        }
        Text(if (square) "1:1" else "↔", color = ink, style = SpDesign.badge, fontSize = 9.sp)
    }
}

internal fun Modifier.shutterBezel(engaged: Boolean): Modifier = drawWithCache {
    val silver = SpStyle.primary
    val graphite = SpStyle.ink
    val etched = silver.copy(alpha = .5f)
    val lip = Brush.sweepGradient(
        listOf(.44f, .15f, .76f, .23f, .3f, .81f, .13f, .49f, .44f).map { lerp(graphite, silver, it) },
    )
    val steel = Brush.verticalGradient(listOf(lerp(graphite, silver, .25f), graphite))
    val edge = size.minDimension * .49f
    val hair = .75.dp.toPx().coerceAtLeast(1f)
    onDrawBehind {
        drawCircle(lip, edge)
        drawCircle(steel, edge - 1.3.dp.toPx())
        drawCircle(graphite, edge - 6.2.dp.toPx())
        repeat(60) { i ->
            rotate(i * 6f) {
                val anchor = center - Offset(0f, edge - 2.dp.toPx())
                val major = i % 5 == 0
                val color = if (i == 0 || (engaged && major)) SpStyle.accent else etched
                drawLine(color, anchor, anchor + Offset(0f, (if (major) 3.3f else 1.7f).dp.toPx()), hair)
            }
        }
        drawCircle(lip, edge - 8.2.dp.toPx(), style = Stroke(1.dp.toPx()))
    }
}

internal fun Modifier.shutterFace(engaged: Boolean): Modifier = drawWithCache {
    val enamel = if (engaged) SpStyle.accent else SpStyle.primary
    val highlight = lerp(enamel, SpStyle.primary, .31f)
    val shadow = lerp(enamel, SpStyle.ink, .23f)
    val curve = Brush.radialGradient(
        listOf(highlight, enamel, shadow), center = Offset(size.width * .38f, size.height * .21f),
        radius = size.width * .91f,
    )
    onDrawBehind { drawRect(curve) }
}
