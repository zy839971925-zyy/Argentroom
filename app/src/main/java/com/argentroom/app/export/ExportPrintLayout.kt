/*
 * Argentroom for Android — single-pass layout for the full-screen export mask. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Portrait order: Photo -> Stage text (anchored directly below actual photo bottom) ->
 * Progress pill -> Cancel.
 * Landscape order (maxWidth >= 520 dp && maxWidth > 1.2 * maxHeight): Photo left,
 * controls right (Stage text -> Progress pill -> Cancel), balanced as one composition.
 *
 * Measures controls first, fits the photo into the remaining safe area at its exact
 * aspect ratio in a single pass, and centers the combined composition so extra space
 * sits evenly above and below instead of creating a huge gap between photo and text.
 */
package com.argentroom.app.export

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.ui.SpektraBrand
import kotlin.math.min
import kotlin.math.roundToInt

internal object ExportMaskTags {
    const val PHOTO_FRAME = "ar_export_mask_photo_frame"
    const val STAGE = "ar_export_mask_stage"
    const val PROGRESS = "ar_export_mask_progress"
    const val CANCEL = "ar_export_mask_cancel"
}

/** Pure pixel geometry result for [ExportPrintLayout], unit-testable without Robolectric native runtime. */
internal data class ExportPrintGeometry(
    val landscape: Boolean,
    val photoRect: IntRect?,
    val controlsRect: IntRect,
)

internal fun computeExportPrintGeometry(
    containerW: Int,
    containerH: Int,
    density: Float,
    fontScale: Float,
    photoAspect: Float?,
    controlsWidth: Int,
    controlsHeight: Int,
): ExportPrintGeometry {
    fun dpPx(dp: Float) = (dp * density).roundToInt()
    val w = containerW.coerceAtLeast(0)
    val h = containerH.coerceAtLeast(0)
    val cw = controlsWidth.coerceIn(0, w)
    val ch = controlsHeight.coerceIn(0, h)
    val validAspect = photoAspect?.takeIf { it.isFinite() && it > 0.05f && it < 20f }
    val landscape = w >= dpPx(520f) && w > (h * 1.2f).roundToInt()
    val compact = h < dpPx(480f) || w < dpPx(340f) || fontScale > 1.35f
    val outerX = dpPx(if (compact) 12f else 20f).coerceAtMost(w / 4)
    val outerY = dpPx(if (compact) 12f else 16f).coerceAtMost(h / 4)
    val usableW = (w - 2 * outerX).coerceAtLeast(0)
    val usableH = (h - 2 * outerY).coerceAtLeast(0)

    if (!landscape) {
        val gap = dpPx(if (compact) 12f else 16f)
        val minReadable = dpPx(56f)
        val photoSize = if (validAspect != null) {
            val availH = (usableH - ch - gap).coerceAtLeast(0)
            val fitW = min(usableW.toFloat(), availH.toFloat() * validAspect)
            val fitH = fitW / validAspect
            if (fitW >= minReadable && fitH >= minReadable) {
                IntSize(fitW.roundToInt().coerceIn(1, usableW), fitH.roundToInt().coerceIn(1, availH))
            } else null
        } else null

        return if (photoSize != null) {
            val totalH = photoSize.height + gap + ch
            val top = ((h - totalH) / 2).coerceIn(outerY, (h - totalH).coerceAtLeast(0))
            val photoX = ((w - photoSize.width) / 2).coerceAtLeast(0)
            val controlsX = ((w - cw) / 2).coerceAtLeast(0)
            ExportPrintGeometry(
                landscape = false,
                photoRect = IntRect(photoX, top, photoX + photoSize.width, top + photoSize.height),
                controlsRect = IntRect(controlsX, top + photoSize.height + gap, controlsX + cw, top + photoSize.height + gap + ch),
            )
        } else {
            val controlsX = ((w - cw) / 2).coerceAtLeast(0)
            val controlsY = ((h - ch) / 2).coerceAtLeast(0)
            ExportPrintGeometry(
                landscape = false,
                photoRect = null,
                controlsRect = IntRect(controlsX, controlsY, controlsX + cw, controlsY + ch),
            )
        }
    } else {
        val sideGap = dpPx(if (compact) 14f else 20f)
        val minReadable = dpPx(64f)
        val photoSize = if (validAspect != null) {
            val availW = (usableW - cw - sideGap).coerceAtLeast(0)
            val fitW = min(availW.toFloat(), usableH.toFloat() * validAspect)
            val fitH = fitW / validAspect
            if (fitW >= minReadable && fitH >= minReadable) {
                IntSize(fitW.roundToInt().coerceIn(1, availW), fitH.roundToInt().coerceIn(1, usableH))
            } else null
        } else null

        return if (photoSize != null) {
            val totalW = photoSize.width + sideGap + cw
            val startX = ((w - totalW) / 2).coerceIn(outerX, (w - totalW).coerceAtLeast(0))
            val photoY = ((h - photoSize.height) / 2).coerceAtLeast(0)
            val controlsY = ((h - ch) / 2).coerceAtLeast(0)
            ExportPrintGeometry(
                landscape = true,
                photoRect = IntRect(startX, photoY, startX + photoSize.width, photoY + photoSize.height),
                controlsRect = IntRect(startX + photoSize.width + sideGap, controlsY, startX + photoSize.width + sideGap + cw, controlsY + ch),
            )
        } else {
            val controlsX = ((w - cw) / 2).coerceAtLeast(0)
            val controlsY = ((h - ch) / 2).coerceAtLeast(0)
            ExportPrintGeometry(
                landscape = true,
                photoRect = null,
                controlsRect = IntRect(controlsX, controlsY, controlsX + cw, controlsY + ch),
            )
        }
    }
}

private const val SLOT_PHOTO = "photo"
private const val SLOT_CONTROLS = "controls"

@Composable
internal fun ExportPrintLayout(
    photoAspect: Float?,
    darkroom: Boolean,
    photo: (@Composable (Modifier) -> Unit)?,
    stage: @Composable () -> Unit,
    progress: @Composable () -> Unit,
    cancel: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val validAspect = photoAspect?.takeIf { it.isFinite() && it > 0.05f && it < 20f }
    val hasPhoto = photo != null && validAspect != null
    val fontScale = LocalDensity.current.fontScale
    val reduceMotion = LocalSpReduceMotion.current
    // Subtle optical entrance for the photo plate without ever blocking Cancel hits on frame 0.
    val photoReveal = remember(hasPhoto, reduceMotion) { Animatable(if (reduceMotion || !hasPhoto) 1f else 0f) }
    LaunchedEffect(hasPhoto, reduceMotion) {
        if (hasPhoto && !reduceMotion && photoReveal.value < 1f) {
            photoReveal.animateTo(1f, SpMotion.easeOut(180))
        }
    }

    Layout(
        modifier = modifier.fillMaxSize(),
        content = {
            if (hasPhoto) {
                // Glow halo is purely decorative and drawn behind the measured frame
                // without adding layout padding that would push stage text away.
                Box(
                    Modifier
                        .layoutId(SLOT_PHOTO)
                        .testTag(ExportMaskTags.PHOTO_FRAME)
                        .graphicsLayer {
                            val p = photoReveal.value
                            alpha = 0.85f + 0.15f * p
                            val s = 0.985f + 0.015f * p
                            scaleX = s
                            scaleY = s
                        }
                        .then(
                            if (darkroom) {
                                Modifier.drawBehind {
                                    val radius = (maxOf(size.width, size.height) * 0.72f).coerceAtLeast(1f)
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            SpektraBrand.proofGlow,
                                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                                            radius = radius,
                                        ),
                                        radius = radius,
                                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                                    )
                                }
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    photo(Modifier.fillMaxSize())
                }
            }
            Box(
                Modifier.layoutId(SLOT_CONTROLS),
                contentAlignment = Alignment.Center,
            ) {
                val compactControl = fontScale > 1.35f
                val stageToProgress = if (compactControl) 8.dp else 10.dp
                val progressToCancel = if (compactControl) 12.dp else 14.dp
                Column(
                    Modifier.widthIn(max = 400.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Measure the only Stop action first. If localized/dynamic
                    // text exceeds a short landscape window, just the live
                    // stage/progress region scrolls. In normal windows this
                    // region wraps its natural content, preserving the layout.
                    Column(
                        Modifier.weight(1f, fill = false).fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 28.dp)
                                .testTag(ExportMaskTags.STAGE),
                            contentAlignment = Alignment.Center,
                        ) {
                            stage()
                        }
                        Spacer(Modifier.height(stageToProgress))
                        Box(
                            Modifier.testTag(ExportMaskTags.PROGRESS),
                            contentAlignment = Alignment.Center,
                        ) {
                            progress()
                        }
                    }
                    Spacer(Modifier.height(progressToCancel))
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .testTag(ExportMaskTags.CANCEL),
                        contentAlignment = Alignment.Center,
                    ) {
                        cancel()
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth.coerceAtLeast(0)
        val height = constraints.maxHeight.coerceAtLeast(0)
        if (width == 0 || height == 0) {
            return@Layout layout(width, height) {}
        }

        val landscape = width >= 520.dp.roundToPx() && width > (height * 1.2f).roundToInt()
        val compact = height < 480.dp.roundToPx() || width < 340.dp.roundToPx() || fontScale > 1.35f
        val outerX = (if (compact) 12.dp else 20.dp).roundToPx().coerceAtMost(width / 4)
        val outerY = (if (compact) 12.dp else 16.dp).roundToPx().coerceAtMost(height / 4)
        val usableW = (width - 2 * outerX).coerceAtLeast(0)
        val usableH = (height - 2 * outerY).coerceAtLeast(0)

        val controlsMeasurable = measurables.first { it.layoutId == SLOT_CONTROLS }
        val photoMeasurable = measurables.firstOrNull { it.layoutId == SLOT_PHOTO }

        val controlMaxW = if (!landscape) {
            min(usableW, 400.dp.roundToPx()).coerceAtLeast(0)
        } else {
            (width * 0.40f).roundToInt()
                .coerceIn(240.dp.roundToPx(), 360.dp.roundToPx())
                .coerceAtMost(usableW)
        }
        val controlsPlaceable = controlsMeasurable.measure(
            Constraints(minWidth = 0, maxWidth = controlMaxW, minHeight = 0, maxHeight = usableH),
        )
        val geom = computeExportPrintGeometry(
            containerW = width,
            containerH = height,
            density = density,
            fontScale = fontScale,
            photoAspect = if (photoMeasurable != null) validAspect else null,
            controlsWidth = controlsPlaceable.width,
            controlsHeight = controlsPlaceable.height,
        )
        val photoPlaceable = if (photoMeasurable != null && geom.photoRect != null) {
            photoMeasurable.measure(Constraints.fixed(geom.photoRect.width, geom.photoRect.height))
        } else {
            null
        }

        layout(width, height) {
            if (photoPlaceable != null && geom.photoRect != null) {
                photoPlaceable.placeRelative(geom.photoRect.left, geom.photoRect.top)
            }
            controlsPlaceable.placeRelative(geom.controlsRect.left, geom.controlsRect.top)
        }
    }
}
