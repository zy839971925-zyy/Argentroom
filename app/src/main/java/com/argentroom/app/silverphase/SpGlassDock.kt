// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Reading-order centre minus half a pitch. Slot identity is only for tint, haptics and UP. */
internal fun dockPosition(
    x: Float, viewport: Int, scroll: Int, pitch: Float, count: Int, rtl: Boolean, resistance: Float,
): Float {
    val reading = if (rtl) viewport - x else x
    val raw = reading + scroll - pitch * .5f
    val clamped = raw.coerceIn(0f, pitch * (count - 1))
    val past = raw - clamped
    val limit = minOf(pitch * .18f, resistance)
    return clamped + past * limit / (abs(past) + limit.coerceAtLeast(1f))
}

/** Fixed rails own taps and drags. In overflow, a swipe beginning off the lens scrolls
 * the list as usual. Holding any slot still unlocks vertical access to hidden stages. */
@Composable
internal fun Modifier.dockInput(
    state: PageSpring, count: Int, selected: Int?, pitch: Float, overflow: Boolean,
    scroll: () -> Int, repeatTap: Boolean = false,
    pageNavigation: Boolean = true, choose: (Int) -> Unit,
): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val feedback = rememberSpHaptics()
    val pick by rememberUpdatedState(choose)
    val readScroll by rememberUpdatedState(scroll)
    return pointerInput(state, count, selected, pitch, overflow, rtl, repeatTap, pageNavigation) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
            val box = size
            val start = down.position
            if (currentEvent.changes.size != 1 || box.width <= 0 || box.height <= 0 ||
                !start.x.isFinite() || !start.y.isFinite() || pitch <= 0f || count < 2
            ) return@awaitEachGesture
            val base = readScroll()
            val resistance = 6.dp.toPx()
            fun position(x: Float) = dockPosition(x, box.width, base, pitch, count, rtl, resistance)
            fun index(x: Float) = (position(x) / pitch + .5f).toInt().coerceIn(0, count - 1)
            val home = index(start.x)
            var owned = !overflow || home == selected
            val slop = minOf(2.dp.toPx(), viewConfiguration.touchSlop)
            val arm = maxOf(18.dp.toPx(), viewConfiguration.touchSlop * 1.7f)
            val pull = PagePull(box, count, pitch, base, rtl, start, arm)
            var held = false
            var horizontal = false
            var vertical = false
            var tick = down.uptimeMillis
            val deadline = tick + viewConfiguration.longPressTimeoutMillis
            var now = tick
            var drift = 0f
            var lastMove = down.uptimeMillis
            val velocity = VelocityTracker().also { it.addPosition(down.uptimeMillis, start) }
            // Preserve an off-centre grip. Let the finger take over smoothly
            // during the first half-pitch, rather than teleporting on touch slop.
            val grip = if (home == selected) {
                val center = (home + .5f) * pitch - base
                start.x - if (rtl) box.width - center else center
            } else 0f
            val contact = PullSample(start, home, false, Offset.Zero, start.x, badge = false, aimPx = home * pitch)
            if (owned) down.consume()
            try {
                if (owned) state.show(contact)
                while (true) {
                    val event = if ((pageNavigation || overflow) && !held && !horizontal) {
                        withTimeoutOrNull((deadline - now).coerceAtLeast(1L)) {
                            awaitPointerEvent(PointerEventPass.Initial)
                        }
                    } else awaitPointerEvent(PointerEventPass.Initial)
                    if (event == null) {
                        if (size != box || readScroll() != base) break
                        held = true
                        owned = true
                        state.show((state.read() ?: contact).copy(badge = true))
                        feedback.tick(major = true)
                        continue
                    }
                    val ch = event.changes.singleOrNull()
                    if (ch == null || ch.id != down.id || ch.isConsumed || size != box ||
                        readScroll() != base || !ch.position.x.isFinite() || !ch.position.y.isFinite()
                    ) {
                        if (owned) event.changes.forEach { it.consume() }
                        break
                    }
                    val elapsed = (ch.uptimeMillis - now).coerceAtLeast(1L).toFloat()
                    now = ch.uptimeMillis
                    val p = ch.position
                    if (p.x != ch.previousPosition.x) {
                        velocity.addPosition(now, p)
                        lastMove = now
                    }
                    val d = p - start
                    val dx = abs(d.x)
                    val dy = abs(d.y)
                    if (!owned && (dx >= slop || dy >= slop || !ch.pressed)) break
                    if (!held && !horizontal && dy > viewConfiguration.touchSlop && dy > dx) break
                    if ((!held || horizontal) && (p.y < -box.height * 1.5f || p.y > box.height * 2.5f)) break
                    if (held && !horizontal && dy >= arm && dy > dx) vertical = true
                    if (dx >= slop && (horizontal || dx >= dy)) {
                        horizontal = true
                        vertical = false
                    }
                    if (owned && (held || horizontal || !ch.pressed)) ch.consume()
                    val next = if (vertical) {
                        val step = pull.sample(p, size, base, true) ?: break
                        step.copy(leftPx = step.page * pitch)
                    } else {
                        val finger = p.x - grip * (1f - dx * 1.65f / pitch).coerceAtLeast(0f)
                        val left = if (horizontal) position(finger) else home * pitch
                        val slot = if (horizontal) index(finger) else home
                        // A short velocity component lets the shell change direction
                        // before the drag crosses its starting point. Never filter x.
                        val speed = (p.x - ch.previousPosition.x) * 70f / (pitch * elapsed)
                        drift += (speed.coerceIn(-1f, 1f) - drift) * (elapsed / (elapsed + 32f))
                        val strain = Offset(
                            .52f * d.x / (abs(d.x) + pitch * .72f) + .48f * drift,
                            d.y / (abs(d.y) + box.height * .85f),
                        )
                        if (horizontal) PullSample(p, slot, slot != home, strain, start.x, left, badge = false)
                        else contact.copy(at = p, tension = strain, badge = held)
                    }
                    if (next.page != state.page && now - tick >= 55L) {
                        feedback.tick(major = false)
                        tick = now
                    }
                    state.show(next)
                    if (!ch.pressed) {
                        val tap = !held && !horizontal
                        var destination = next.page
                        // A deliberate flick can carry a multi-page rail one place.
                        // Never extrapolate a paused drag, a vertical pull or a mode switch.
                        if (pageNavigation && horizontal && count > 2 && now - lastMove < 48L && dx > viewConfiguration.touchSlop) {
                            val vx = velocity.calculateVelocity().x * (if (rtl) -1f else 1f) / pitch
                            if (vx.isFinite() && abs(vx) > 2.8f) {
                                val lead = (vx * .095f).coerceIn(-1f, 1f)
                                destination = ((next.leftPx ?: 0f) / pitch + lead).roundToInt()
                                    .coerceIn(next.page - 1, next.page + 1).coerceIn(0, count - 1)
                            }
                        }
                        if (ch.previousPressed && (tap && (repeatTap || home != selected) ||
                                !tap && destination != selected && (!held || next.commit || horizontal))) {
                            feedback.select()
                            pick(destination)
                        }
                        break
                    }
                }
            } finally {
                state.show(null)
            }
        }
    }
}

/** The pointer bypasses interpolation. Capture the last sample on release so settling
 * starts at the painted position, even if UP and the last MOVE land in one frame. */
internal class DockMotion(
    val left: () -> Float, val strain: () -> Offset, val pressure: () -> Float,
    val lift: () -> Float, val stretch: () -> Float,
) {
    // Smooth coverage with a small overlap: both neighbours light up at mid-travel.
    fun coverage(index: Int, pitch: Float): Float {
        val d = abs(left() / pitch.coerceAtLeast(1f) - index)
        val u = ((.79f - d) / .38f).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}

@Composable
internal fun rememberDockMotion(state: PageSpring, target: Float, reduce: Boolean, pitch: Float): DockMotion {
    val active = state.page != null
    val landing = state.landing
    val aim = state.aim
    val travel = remember(landing) { Animatable(landing?.sample?.leftPx ?: target) }
    val decay = remember(landing) { Animatable(if (landing == null) 0f else 1f) }
    val press = animateFloatAsState(
        if (active && !reduce) 1f else 0f,
        if (reduce) SpMotion.snap() else spring(dampingRatio = .61f, stiffness = 330f),
        label = "dockPressure",
    )
    val rise = remember(state) { Animatable(0f) }
    val stretch = remember(state) { mutableFloatStateOf(0f) }
    val position = { state.read()?.leftPx ?: travel.value }
    // A tap should finish raising the lens even when DOWN and UP are close.
    // Keep it above the rim until travel has nearly settled. New input cancels the drop.
    LaunchedEffect(state, active, reduce, target, pitch, travel) {
        if (reduce) {
            rise.snapTo(0f)
        } else if (active) {
            rise.animateTo(1f, spring(dampingRatio = .86f, stiffness = 660f))
        } else if (rise.value > 0f || abs(travel.value - target) > .08f * pitch) {
            if (rise.value < .85f) rise.animateTo(1f, spring(dampingRatio = .88f, stiffness = 930f, visibilityThreshold = .04f))
            val start = withFrameNanos { it }
            while (abs(travel.value - target) > pitch * .055f) {
                if (withFrameNanos { it } - start > 160_000_000L) break
            }
            rise.animateTo(0f, spring(dampingRatio = .69f, stiffness = 510f))
        }
    }
    // A small independent spring responds to lens speed and braking. Time steps
    // are bounded for dropped frames. A motionless hold stops requesting frames.
    LaunchedEffect(state, active, target, reduce, pitch, travel) {
        if (reduce) {
            stretch.floatValue = 0f
            return@LaunchedEffect
        }
        var x = position()
        var last = withFrameNanos { it }
        var speed = 0f
        var rate = 0f
        var still = 0
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) * 1e-9f).coerceIn(.003f, .04f)
            last = now
            val next = position()
            val v = ((next - x) / pitch.coerceAtLeast(1f) / dt).coerceIn(-14f, 14f)
            val braking = ((abs(speed) - v * kotlin.math.sign(speed)) / dt).coerceAtLeast(0f)
            speed += (v - speed) * dt / (dt + .018f)
            val goal = .19f * abs(speed) / (3f + abs(speed)) - .145f * braking / (26f + braking)
            var value = stretch.floatValue
            val steps = (dt / .006f).toInt() + 1
            val h = dt / steps
            repeat(steps) {
                rate += ((goal - value) * 1240f - 43f * rate) * h
                value += rate * h
            }
            stretch.floatValue = value.coerceIn(-.13f, .19f)
            still = if (next == x && abs(value) < .001f && abs(rate) < .04f && abs(speed) < .01f) still + 1 else 0
            x = next
            if (still >= 3) {
                stretch.floatValue = 0f
                if (!active) break
                snapshotFlow { position() }.first { it != x }
                last = withFrameNanos { it }
                still = 0
            }
        }
    }
    // Taps glide immediately toward the pressed slot. A drag cancels the
    // glide and supplies its own position until UP, without spring latency.
    LaunchedEffect(active, aim, target, reduce, travel) {
        val destination = aim ?: if (active) return@LaunchedEffect else target
        if (reduce) travel.snapTo(destination)
        else travel.animateTo(destination, spring(dampingRatio = .82f, stiffness = 720f, visibilityThreshold = .35f))
    }
    LaunchedEffect(decay, reduce, active) {
        if (active || reduce) decay.snapTo(0f) else if (decay.value != 0f) decay.animateTo(0f, SpMotion.pressRelease(.001f))
    }
    return DockMotion(
        left = { if (reduce) target else position() },
        strain = {
            if (reduce) Offset.Zero else state.read()?.tension ?: (landing?.sample?.tension ?: Offset.Zero) * decay.value
        },
        pressure = { if (reduce) 0f else press.value },
        lift = { if (reduce) 0f else rise.value },
        stretch = { if (reduce) 0f else stretch.floatValue },
    )
}

/** Apply the entire shell response in paint space. Neither pointer coordinates nor
 * accessibility bounds inherit a transform. No layout/preview work on MOVE. */
internal fun Modifier.elasticShell(motion: DockMotion?): Modifier {
    if (motion == null) return this
    return drawWithContent {
        val lift = motion.pressure()
        val strain = motion.strain()
        val dx = strain.x * 3.5.dp.toPx()
        val dy = (strain.y * 3f - lift * .8f) * 1.dp.toPx()
        val sx = 1f + lift * .024f + abs(strain.x) * .012f
        val sy = 1f + lift * .064f + abs(strain.y) * .035f - abs(strain.x) * .029f
        translate(dx, dy) {
            scale(sx, sy, pivot = center) { this@drawWithContent.drawContent() }
        }
    }
}
