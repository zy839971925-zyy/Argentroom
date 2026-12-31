// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpCover
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpFinderFinish
import com.argentroom.app.silverphase.SpStyle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val FRAME_W = 58f
private const val FRAME_H = 32f
private const val WINDOW_W = 64f
private const val WINDOW_H = 44f
private const val LIFT = 1.5f

/** The memo turns in its pocket, never into the shutter's touch target or the caption. */
internal fun cameraMemoScale(rotation: Float): Float {
    val radians = Math.toRadians(rotation.toDouble())
    val a = abs(cos(radians)).toFloat()
    val b = abs(sin(radians)).toFloat()
    return minOf(
        1f, WINDOW_W / (FRAME_W * a + FRAME_H * b), (WINDOW_H - 2 * LIFT) / (FRAME_H * a + FRAME_W * b),
    )
}

/**
 * Film-back memo holder: tuck a real end flap from the same picker behind the lip.
 * No copied scene pixels, perpetual animations or per-frame shaders. Share the strip's
 * decode bucket and resolve just the selected face (LC is a look, not the base stock).
 */
@Composable
internal fun CameraMemo(asset: String, open: Boolean, enabled: Boolean, rotation: Float) {
    val reduce = LocalSpReduceMotion.current
    val lift = animateFloatAsState(
        if (open) 1f else 0f,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(if (open) 170 else 120), label = "memoLift",
    )
    val k = cameraMemoScale(rotation)
    Box(Modifier.size(WINDOW_W.dp, WINDOW_H.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(FRAME_W.dp, FRAME_H.dp)
                .graphicsLayer {
                    scaleX = k
                    scaleY = k
                    rotationZ = rotation
                    alpha = if (enabled) 1f else .58f
                    translationY = if (reduce) 0f else -lift.value * LIFT.dp.toPx()
                }
                .drawWithCache {
                    val bevel = Brush.linearGradient(
                        SpFinderFinish.tabBevel,
                        start = Offset.Zero, end = Offset(size.width * .36f, size.height),
                    )
                    val glint = Brush.verticalGradient(
                        SpFinderFinish.tabGlint,
                        startY = 4.dp.toPx(), endY = size.height * .68f,
                    )
                    val rim = CornerRadius(5.dp.toPx())
                    val well = CornerRadius(4.dp.toPx())
                    val face = CornerRadius(2.dp.toPx())
                    val seam = 1.dp.toPx()
                    val inset = Offset(seam, seam)
                    val surface = Size(size.width - 2 * seam, size.height - 2 * seam)
                    val plateSize = Size(size.width - 8 * seam, size.height - 8 * seam)
                    val stroke = Stroke(seam)
                    onDrawWithContent {
                        drawRoundRect(bevel, cornerRadius = rim)
                        drawRoundRect(SpFinderFinish.tabWell, inset, surface, well)
                        drawContent()
                        drawRoundRect(glint, Offset(4 * seam, 4 * seam), plateSize, face)
                        val amount = lift.value
                        if (amount > 0f) {
                            drawRoundRect(SpStyle.accent, inset, surface, well, alpha = amount, style = stroke)
                        }
                    }
                }
                .padding(4.dp).clip(RoundedCornerShape(2.dp)),
        ) {
            // The selector has already committed the stock. Only the printed memo slips
            // through the holder; the fixed bezel, viewfinder and shutter remain live.
            // Start in place on first composition and skip old copy entirely in reduced motion.
            if (reduce) {
                SpCover(asset, SpGlyph.FILM, Modifier.fillMaxSize(), reqWidth = 96.dp)
            } else {
                AnimatedContent(
                    targetState = asset,
                    label = "committedFilmMemo",
                    transitionSpec = {
                        (slideInVertically(SpMotion.easeOut(185)) { h -> -(h * 3 / 5) } +
                            fadeIn(SpMotion.easeOut(105))) togetherWith
                            (slideOutVertically(SpMotion.easeOut(125)) { h -> h / 2 } +
                                fadeOut(SpMotion.easeOut(95)))
                    },
                ) { printed ->
                    SpCover(printed, SpGlyph.FILM, Modifier.fillMaxSize(), reqWidth = 96.dp)
                }
            }
        }
    }
}
