// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.glassPalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Separate identity even when two consecutive releases have identical coordinates. */
internal class DockRelease(val sample: PullSample)

/** Only the hovered slot invalidates composition. The moving droplet, its
 * tension and its position invalidate draw, never the photo, list or camera. */
@Stable
internal class PageSpring {
    var page by mutableStateOf<Int?>(null)
        private set
    private var sample by mutableStateOf<PullSample?>(null)
    var landing by mutableStateOf<DockRelease?>(null)
        private set
    var aim by mutableStateOf<Float?>(null)
        private set
    var badge by mutableStateOf(false)
        private set
    internal var anchor: LayoutCoordinates? = null

    fun tension(): Offset = sample?.tension ?: Offset.Zero
    fun read() = sample

    fun show(value: PullSample?) {
        if (value == null) sample?.takeIf { it.leftPx != null }?.let { landing = DockRelease(it) }
        aim = value?.aimPx
        badge = value?.badge == true
        page = value?.page
        sample = value
    }
}

/** Initial-pass observer yields immediately to a tap, a scroll or a fast
 * editor scrub. Only a stationary long press claims the gesture. Consume
 * the final UP *before* normal tab handlers, even when returning to cancel. */
@Composable
internal fun Modifier.elasticPages(
    spring: PageSpring,
    count: Int,
    selected: Int?,
    enabled: Boolean,
    pitch: Float,
    scroll: () -> Int,
    choose: (Int) -> Unit,
): Modifier {
    if (!enabled || count < 2 || pitch <= 0f) return this
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val studioTouch = rememberSpHaptics()
    val latest by rememberUpdatedState(choose)
    val offset by rememberUpdatedState(scroll)
    return pointerInput(spring, count, selected, pitch, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
            if (currentEvent.changes.size != 1) return@awaitEachGesture
            val start = size
            val at = offset()
            val threshold = max(18.dp.toPx(), viewConfiguration.touchSlop * 1.7f)
            val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val move = event.changes.singleOrNull() ?: break
                    if (move.id != down.id || move.isConsumed || !move.pressed ||
                        (move.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                        offset() != at || size != start
                    ) break
                }
                true
            }
            if (early != null || size != start || offset() != at) return@awaitEachGesture
            val pull = PagePull(start, count, pitch, at, rtl, down.position, threshold)
            val first = pull.sample(down.position, size, at, true) ?: return@awaitEachGesture
            try {
                spring.show(first)
                studioTouch.tick(major = true)
                var lastTick = down.uptimeMillis
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull()
                    val valid = change != null && change.id == down.id && !change.isConsumed
                    val next = pull.sample(change?.position ?: Offset.Zero, size, offset(), valid)
                    // If a second finger, resize or ancestor cancels an already
                    // armed gesture, don't leave a synthetic click for a child.
                    event.changes.forEach { it.consume() }
                    if (next == null || change == null) {
                        spring.show(null)
                        if (event.changes.none { it.pressed }) break
                        continue
                    }
                    if (!change.pressed) {
                        if (change.previousPressed && next.commit && next.page != selected) {
                            studioTouch.release()
                            latest(next.page)
                        }
                        break
                    }
                    if (next.commit && next.page != spring.page && change.uptimeMillis - lastTick >= 70L) {
                        studioTouch.tick(major = false)
                        lastTick = change.uptimeMillis
                    }
                    spring.show(next)
                }
            } finally {
                spring.show(null)
            }
        }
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
