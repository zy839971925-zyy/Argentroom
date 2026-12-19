// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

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

/**
 * Single-owner pointer gesture recognizer for fixed and overflow segmented capsules.
 *
 * Key design invariants:
 *  - NEVER keyed on [selected], so rapid taps or mid-flight state changes cannot cancel
 *    an active gesture coroutine.
 *  - Hit-testing uses pure layout coordinates via [dockSlotAt], never animated shell/lens state.
 *  - Only the physically pressed slot receives [PageSpring.pressedSlot] feedback.
 *  - Entering drag anchors smoothly to the currently painted lens edge with monotonic grip
 *    decay ([monotonicGripFactor]), eliminating teleporting and V-shaped reversal cusps.
 */
@Composable
internal fun Modifier.dockInput(
    state: PageSpring,
    count: Int,
    selected: Int?,
    pitch: Float,
    overflow: Boolean,
    scroll: () -> Int,
    repeatTap: Boolean = false,
    pageNavigation: Boolean = true,
    choose: (Int) -> Unit,
): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val feedback = rememberSpHaptics()
    val pick by rememberUpdatedState(choose)
    val readScroll by rememberUpdatedState(scroll)
    val readSelected by rememberUpdatedState(selected)
    return pointerInput(state, count, pitch, overflow, rtl, repeatTap, pageNavigation) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
            val box = size
            val start = down.position
            if (currentEvent.changes.size != 1 || box.width <= 0 || box.height <= 0 ||
                !start.x.isFinite() || !start.y.isFinite() || pitch <= 0f || count < 2
            ) return@awaitEachGesture

            val initialSelected = readSelected
            val base = readScroll()
            val resistance = 6.dp.toPx()
            val deadzone = 0.75.dp.toPx()
            fun position(x: Float) = dockPosition(x, box.width, base, pitch, count, rtl, resistance)
            fun index(x: Float) = (position(x) / pitch + .5f).toInt().coerceIn(0, count - 1)
            val home = dockSlotAt(start.x, box.width, base, pitch, count, rtl)
            var owned = !overflow || home == initialSelected
            val slop = minOf(3.dp.toPx(), viewConfiguration.touchSlop)
            val arm = maxOf(18.dp.toPx(), viewConfiguration.touchSlop * 1.7f)
            val pull = PagePull(box, count, pitch, base, rtl, start, arm)

            var held = false
            var horizontal = false
            var vertical = false
            var dragAnchorOffset = 0f
            var cumulativeTravel = 0f
            var lastPosition = start
            var tick = down.uptimeMillis
            val deadline = tick + viewConfiguration.longPressTimeoutMillis
            var now = tick
            var lastMove = down.uptimeMillis
            var smoothVx = 0f
            val velocity = VelocityTracker().also { it.addPosition(down.uptimeMillis, start) }

            val contact = PullSample(
                at = start,
                page = home,
                commit = false,
                tension = Offset.Zero,
                homeX = start.x,
                leftPx = null,
                badge = false,
                aimPx = home * pitch,
            )
            if (owned) down.consume()
            try {
                if (owned) state.show(contact, pressed = home, dragging = false)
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
                        val current = state.read() ?: contact
                        state.show(current.copy(badge = true), pressed = home, dragging = false)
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
                    val elapsedMs = (ch.uptimeMillis - now).coerceAtLeast(1L).toFloat()
                    now = ch.uptimeMillis
                    val p = ch.position
                    val d = p - start
                    val dx = abs(d.x)
                    val dy = abs(d.y)
                    val stepDelta = p - lastPosition
                    val wasHorizontal = horizontal
                    if (stepDelta.x != 0f || stepDelta.y != 0f) {
                        velocity.addPosition(now, p)
                        if (stepDelta.x != 0f) lastMove = now
                        // Ignore sub-0.2px capacitive micro-jitter when accumulating drag distance.
                        val stepDist = stepDelta.getDistance()
                        if (wasHorizontal && stepDist > 0.2f) cumulativeTravel += stepDist
                        val instantVx = (if (rtl) -stepDelta.x else stepDelta.x) * (1000f / elapsedMs)
                        val alpha = (elapsedMs / (elapsedMs + 36f)).coerceIn(0f, 1f)
                        smoothVx += (instantVx.coerceIn(-pitch * 18f, pitch * 18f) - smoothVx) * alpha
                        lastPosition = p
                    } else {
                        smoothVx *= (36f / (elapsedMs + 36f)).coerceIn(0f, 1f)
                    }

                    if (!owned && (dx >= slop || dy >= slop || !ch.pressed)) break
                    if (!held && !horizontal && dy > viewConfiguration.touchSlop && dy > dx) break
                    if ((!held || horizontal) && (p.y < -box.height * 1.5f || p.y > box.height * 2.5f)) break
                    if (held && !horizontal && dy >= arm && dy > dx) vertical = true
                    if (dx >= slop && (horizontal || dx >= dy)) {
                        if (!horizontal) {
                            horizontal = true
                            vertical = false
                            // Anchor the drag smoothly to the actually painted lens position only
                            // when grabbing the currently selected slot so crossing touch slop
                            // never teleports or lags single-jump swipes.
                            dragAnchorOffset = if (home == initialSelected) {
                                val painted = state.visualLeftPx
                                val baseLeft = if (painted.isFinite()) painted else home * pitch
                                (baseLeft - position(start.x)).coerceIn(-pitch * 0.6f, pitch * 0.6f)
                            } else 0f
                            cumulativeTravel = d.getDistance()
                        }
                    }
                    if (owned && (held || horizontal || !ch.pressed)) ch.consume()

                    val readingDx = if (rtl) -d.x else d.x
                    val strain = if (!horizontal && !vertical) {
                        Offset.Zero
                    } else {
                        smoothVelocityStrain(readingDx, d.y, smoothVx, pitch, box.height.toFloat(), deadzone)
                    }

                    val next = if (vertical) {
                        val step = pull.sample(p, size, base, true) ?: break
                        step.copy(leftPx = step.page * pitch, tension = strain)
                    } else if (horizontal) {
                        val gripWeight = monotonicGripFactor(cumulativeTravel, pitch)
                        val rawLeft = position(p.x) + dragAnchorOffset * gripWeight
                        val maxLeft = pitch * (count - 1)
                        val limit = minOf(pitch * 0.18f, resistance)
                        val left = when {
                            rawLeft < 0f -> rawLeft * limit / (abs(rawLeft) + limit.coerceAtLeast(1f))
                            rawLeft > maxLeft -> {
                                val over = rawLeft - maxLeft
                                maxLeft + over * limit / (over + limit.coerceAtLeast(1f))
                            }
                            else -> rawLeft
                        }
                        val slot = (left / pitch + .5f).toInt().coerceIn(0, count - 1)
                        PullSample(p, slot, slot != home, strain, start.x, leftPx = left, badge = false)
                    } else {
                        contact.copy(at = p, tension = Offset.Zero, badge = held, aimPx = home * pitch)
                    }

                    if (next.page != state.page && now - tick >= 55L) {
                        feedback.tick(major = false)
                        tick = now
                    }
                    val activePressed = if (horizontal || vertical) null else home
                    state.show(next, pressed = activePressed, dragging = horizontal || vertical)

                    if (!ch.pressed) {
                        val tap = !held && !horizontal && !vertical
                        var destination = if (tap) home else next.page
                        // A deliberate flick can carry a multi-page rail one place.
                        // Never extrapolate a paused drag, a vertical pull or a mode switch.
                        if (pageNavigation && horizontal && count > 2 && now - lastMove < 52L &&
                            dx > viewConfiguration.touchSlop
                        ) {
                            val vx = velocity.calculateVelocity().x * (if (rtl) -1f else 1f) / pitch
                            if (vx.isFinite() && abs(vx) > 2.8f) {
                                val lead = (vx * 0.095f).coerceIn(-1f, 1f)
                                destination = ((next.leftPx ?: (destination * pitch)) / pitch + lead)
                                    .roundToInt()
                                    .coerceIn(next.page - 1, next.page + 1)
                                    .coerceIn(0, count - 1)
                            }
                        }
                        val currentSelected = readSelected
                        val shouldCommit = when {
                            !ch.previousPressed -> false
                            tap -> repeatTap || home != currentSelected
                            horizontal -> destination != currentSelected
                            vertical -> next.commit && destination != currentSelected
                            else -> false
                        }
                        if (shouldCommit) {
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

/**
 * Draw-phase animation handle for a segmented capsule.
 * All position/shape lambdas are safe to read inside draw/graphicsLayer without triggering
 * slot or parent recomposition.
 */
internal class DockMotion(
    val left: () -> Float,
    val strain: () -> Offset,
    val pressure: () -> Float,
    val lift: () -> Float,
    val stretch: () -> Float,
    val pressedSlot: () -> Int?,
) {
    /** Smooth coverage with a small overlap so neighbours crossfade cleanly during travel. */
    fun coverage(index: Int, pitch: Float): Float {
        val d = abs(left() / pitch.coerceAtLeast(1f) - index)
        val u = ((.79f - d) / .38f).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}

@Composable
internal fun rememberDockMotion(state: PageSpring, target: Float, reduce: Boolean, pitch: Float): DockMotion {
    val active = state.active
    val dragging = state.isDragging
    val latestTarget by rememberUpdatedState(target)
    val latestPitch by rememberUpdatedState(pitch)
    val latestReduce by rememberUpdatedState(reduce)

    // Single persistent Animatables per rail: NEVER recreate on release/landing,
    // so rapid taps and interrupted switches preserve continuous position & velocity.
    val travel = remember(state) { Animatable(target) }
    val rise = remember(state) { Animatable(0f) }
    val strainDecay = remember(state) { Animatable(0f) }
    val lastTension = remember(state) { arrayOf(Offset.Zero) }
    val stretch = remember(state) { mutableFloatStateOf(0f) }

    val press = animateFloatAsState(
        if (dragging && !reduce) 1f else 0f,
        if (reduce) SpMotion.snap() else spring(dampingRatio = .76f, stiffness = 420f),
        label = "dockPressure",
    )

    val position: () -> Float = {
        val live = state.read()?.leftPx
        val value = if (reduce) {
            live ?: latestTarget
        } else {
            live ?: travel.value
        }
        state.visualLeftPx = value
        value
    }

    // Keep travel synchronized with live drag position so releasing hands off with zero jump.
    LaunchedEffect(state, dragging, reduce) {
        if (!dragging) return@LaunchedEffect
        snapshotFlow { state.read()?.leftPx }.collect { live ->
            if (live != null) {
                travel.snapTo(live)
                val t = state.read()?.tension ?: Offset.Zero
                lastTension[0] = t
            }
        }
    }

    // Glide smoothly toward the target slot on selection changes or release.
    // On tap-down before release (active && !dragging), immediately glide toward the pressed aim.
    val aim = state.aim
    LaunchedEffect(state, active, dragging, aim, target, reduce) {
        if (dragging) return@LaunchedEffect
        val destination = aim ?: latestTarget
        if (reduce) {
            travel.snapTo(destination)
        } else {
            travel.animateTo(
                destination,
                spring(dampingRatio = .84f, stiffness = 680f, visibilityThreshold = .25f),
            )
        }
    }

    // Smooth optical refraction lift while holding or dragging. Settles cleanly after release.
    LaunchedEffect(state, active, dragging, reduce) {
        if (reduce) {
            rise.snapTo(0f)
        } else if (active) {
            rise.animateTo(1f, spring(dampingRatio = .88f, stiffness = 620f))
        } else if (rise.value > 0f) {
            val start = withFrameNanos { it }
            while (abs(travel.value - latestTarget) > latestPitch.coerceAtLeast(1f) * .06f) {
                if (withFrameNanos { it } - start > 140_000_000L) break
            }
            rise.animateTo(0f, spring(dampingRatio = .80f, stiffness = 480f))
        }
    }

    // Smoothly decay shell strain when drag finishes; zero spike when stationary.
    LaunchedEffect(state, dragging, reduce) {
        if (reduce) {
            lastTension[0] = Offset.Zero
            strainDecay.snapTo(0f)
        } else if (dragging) {
            strainDecay.snapTo(1f)
        } else if (strainDecay.value > 0f) {
            strainDecay.animateTo(0f, spring(dampingRatio = .82f, stiffness = 520f, visibilityThreshold = .002f))
            lastTension[0] = Offset.Zero
        }
    }

    // Persistent speed/braking deformation spring. Stops requesting frames once settled.
    LaunchedEffect(state, reduce) {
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
            val curPitch = latestPitch.coerceAtLeast(1f)
            val v = ((next - x) / curPitch / dt).coerceIn(-12f, 12f)
            val braking = ((abs(speed) - v * sign(speed)) / dt).coerceAtLeast(0f)
            speed += (v - speed) * dt / (dt + .022f)
            val goal = if (abs(speed) < 0.04f) 0f
            else .16f * abs(speed) / (3.2f + abs(speed)) - .11f * braking / (28f + braking)
            var value = stretch.floatValue
            val steps = (dt / .006f).toInt() + 1
            val h = dt / steps
            repeat(steps) {
                rate += ((goal - value) * 980f - 46f * rate) * h
                value += rate * h
            }
            stretch.floatValue = value.coerceIn(-.10f, .16f)
            still = if (abs(next - x) < 0.05f && abs(value) < .001f && abs(rate) < .03f && abs(speed) < .02f) {
                still + 1
            } else 0
            x = next
            if (still >= 3) {
                stretch.floatValue = 0f
                snapshotFlow { Triple(state.read()?.leftPx, state.aim, latestTarget) }
                    .first { (live, aimPx, tgt) -> abs((live ?: aimPx ?: tgt) - x) > 0.1f }
                last = withFrameNanos { it }
                still = 0
            }
        }
    }

    return remember(state) {
        DockMotion(
            left = position,
            strain = {
                if (latestReduce) Offset.Zero
                else state.read()?.tension ?: (lastTension[0] * strainDecay.value)
            },
            pressure = { if (latestReduce) 0f else press.value },
            lift = { if (latestReduce) 0f else rise.value },
            stretch = { if (latestReduce) 0f else stretch.floatValue },
            pressedSlot = { state.pressedSlot },
        )
    }
}

/**
 * Subtle paint-space shell response during deliberate drag/pull only.
 * Neither pointer coordinates nor accessibility bounds inherit any transform,
 * and stationary holds stay perfectly steady with zero jitter.
 */
internal fun Modifier.elasticShell(motion: DockMotion?): Modifier {
    if (motion == null) return this
    return drawWithContent {
        val strain = motion.strain()
        val lift = motion.pressure()
        val mag = abs(strain.x) + abs(strain.y)
        if (mag < 0.01f && lift < 0.01f) {
            drawContent()
            return@drawWithContent
        }
        val dx = strain.x * 2.5.dp.toPx()
        val dy = strain.y * 2.2.dp.toPx()
        val sx = 1f + lift * .012f + abs(strain.x) * .010f
        val sy = 1f + lift * .022f + abs(strain.y) * .018f - abs(strain.x) * .016f
        translate(dx, dy) {
            scale(sx, sy, pivot = center) { this@drawWithContent.drawContent() }
        }
    }
}
