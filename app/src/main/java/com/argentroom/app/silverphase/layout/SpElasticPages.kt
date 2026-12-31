// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.glassPalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Separate identity even when two consecutive releases have identical coordinates. */
internal class DockRelease(val sample: PullSample)

/**
 * Decoupled interaction telemetry for a segmented glass capsule:
 *  - [pressedSlot]: exact physical slot under the finger before drag starts (ONLY this slot bounces).
 *  - [page]: hovered/dragged target slot for readout & color crossfade.
 *  - [visualLeftPx]: updated by the motion loop so a new drag starts from the actually painted position.
 *  - [sample]: live drag sample read only in draw/frame phases (never forces slot recomposition).
 */
@Stable
internal class PageSpring {
    var page by mutableStateOf<Int?>(null)
        private set
    var pressedSlot by mutableStateOf<Int?>(null)
        private set
    var isDragging by mutableStateOf(false)
        private set
    var active by mutableStateOf(false)
        private set
    private var sample by mutableStateOf<PullSample?>(null)
    var landing by mutableStateOf<DockRelease?>(null)
        private set
    var aim by mutableStateOf<Float?>(null)
        private set
    var badge by mutableStateOf(false)
        private set
    /** Painted reading-order left edge (px), kept outside SnapshotState to avoid invalidations. */
    var visualLeftPx: Float = Float.NaN
    internal var anchor: LayoutCoordinates? = null

    fun tension(): Offset = sample?.tension ?: Offset.Zero
    fun read() = sample

    fun show(value: PullSample?, pressed: Int? = if (value == null) null else pressedSlot, dragging: Boolean = false) {
        if (value == null) {
            sample?.takeIf { it.leftPx != null }?.let { landing = DockRelease(it) }
            active = false
            pressedSlot = null
            isDragging = false
            aim = null
            badge = false
            page = null
            sample = null
            return
        }
        active = true
        pressedSlot = pressed
        isDragging = dragging
        aim = value.aimPx
        badge = value.badge
        page = value.page
        sample = value
    }
}

/** Place OUTSIDE the clipped rail. Draw a small, non-intercepting name tag
 * just beyond the fingertip. No Popup, extra window, image readback or
 * system gesture exclusion. Reduced motion keeps this readout stationary. */
@Composable
internal fun Modifier.pullReadout(
    spring: PageSpring,
    labels: List<String>,
    reduce: Boolean,
): Modifier {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val palette = glassPalette()
    return onGloballyPositioned { spring.anchor = it }.drawWithCache {
        val label = if (spring.badge) spring.page?.let { labels.getOrNull(it) } else null
        val rim = 9.dp.toPx()
        val chrome = 38.dp.toPx()
        // Reserve the full horizontal stretch when shaping the label. Don't
        // blink off at high font scales or remeasure during pointer moves.
        val available = ((size.width - 2 * rim) / 1.1f - chrome).toInt().coerceAtLeast(1)
        val layout = label?.let {
            measurer.measure(
                it, style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = available),
            )
        }
        onDrawWithContent {
            drawContent()
            if (layout == null) return@onDrawWithContent
            val grip = spring.read() ?: return@onDrawWithContent
            val node = spring.anchor?.takeIf { it.isAttached } ?: return@onDrawWithContent
            val root = node.findRootCoordinates().size
            val zero = node.positionInRoot()
            val tall = max(chrome, layout.size.height + 16.dp.toPx())
            val base = layout.size.width + chrome
            val reach = if (reduce) Offset.Zero else grip.tension
            val w = base + min(tall * .24f, base * .1f) * abs(reach.x)
            val h = tall + tall * .065f * (abs(reach.y) - abs(reach.x))
            val p = if (reduce) center else grip.at
            val badge = Size(w, h)
            val topLeft = pullBadge(root, zero + p, zero.x + grip.homeX, badge, rim, 42.dp.toPx())
                ?: return@onDrawWithContent
            val x = topLeft.x - zero.x
            val y = topLeft.y - zero.y
            val tint = if (grip.commit) palette.accent else palette.outline
            val radius = CornerRadius(h * .5f)
            drawRoundRect(SpStyle.ink.copy(alpha = .18f), Offset(x, y + 3.dp.toPx()), badge, radius)
            drawRoundRect(palette.solid, Offset(x, y), badge, radius)
            drawRoundRect(tint, Offset(x, y), badge, radius, style = Stroke(1.dp.toPx()))
            drawCircle(tint, 2.75.dp.toPx(), Offset(x + 13.dp.toPx(), y + h * .5f))
            drawText(
                layout, palette.ink,
                Offset(x + (w - layout.size.width) / 2f + 4.dp.toPx(), y + (h - layout.size.height) / 2f),
            )
        }
    }
}
