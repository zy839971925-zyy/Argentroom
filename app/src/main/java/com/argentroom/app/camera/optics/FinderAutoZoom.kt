// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.*
import com.argentroom.app.diagnostics.Diag
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Ratios on the dial are relative to the main field of view. CameraControl
 * on an explicitly bound sensor takes ratios relative to that sensor. */
internal fun moduleZoom(global: Float, module: OpticAnchor?, limit: ClosedFloatingPointRange<Float>) =
    (global / (module?.ratio ?: 1f)).coerceIn(limit.start, limit.endInclusive)

/** A direct public ID can also be a child of the current logical camera.
 * Do not require a pinned output receipt for an unpinned logical stream. */
internal fun logicalModuleSeen(mark: OpticAnchor, seen: CameraOpticsObservation?): Boolean {
    val route = mark.route
    if (seen?.physicalId != (route.physicalId ?: route.logicalId)) return false
    if (route.physicalId != null && seen.logicalCameraId != route.logicalId) return false
    val focal = seen.focalMm ?: return true
    val nominal = route.actualFocalMm ?: return true
    return abs(focal - nominal) <= maxOf(.1f, nominal * .05f)
}

@Stable
internal class FinderAutoZoom(anchors: List<OpticAnchor>) {
    var home by mutableStateOf<ClosedFloatingPointRange<Float>?>(null)
    var module by mutableStateOf<OpticAnchor?>(null)
        private set
    var target by mutableStateOf<Float?>(null)
        private set
    var dragging by mutableStateOf(false)
        private set
    var switching by mutableStateOf(false)
        private set
    var startedNs = 0L
        private set
    var tap by mutableStateOf<Float?>(null)
        private set
    val scale get() = module?.ratio ?: 1f
    // Metadata seeds the dial; a narrower bound session overrides it for this camera generation.
    private val measured = mutableStateMapOf<String, Float>()
    private val transport = FinderTransportChoices(anchors)
    val marks by derivedStateOf { transport.routes(measured) }
    fun recordRange(active: OpticAnchor?, limit: ClosedFloatingPointRange<Float>) {
        if (active == null) home = limit
        else if (limit.endInclusive.isFinite() && limit.endInclusive >= 1f)
            measured[active.route.id] = limit.endInclusive
    }
    // One alternate *finder* negotiation per explicit user gesture. Never blacklist the
    // failed module for future requests, and never issue an exposure here.
    private var retryMarks by mutableStateOf<List<OpticAnchor>?>(null)
    private val available get() = retryMarks ?: marks
    fun wanted(value: Float) = automaticModule(available, value, module, dragging, measured, home)
    val range get() = home?.let { opticalDialRange(available, it, measured) }
    private fun reachable(value: Float) = home?.let { reachableZoom(available, value, it, measured) } ?: value
    val pending get() = switching || dragging || tap != null || target != null

    fun begin() {
        // Pinch delivers a factor on every move, not a separate "down"
        // callback. Only one physical rebind retry is allowed per gesture;
        // a second input frame must not re-arm the just-failed route.
        if (dragging) return
        retryMarks = null
        tap = null
        dragging = true
    }
    fun move(value: Float, lens: CameraLens?, limit: ClosedFloatingPointRange<Float>?) {
        if (!value.isFinite() || value <= 0f) return
        val framed = reachable(value)
        target = framed
        if (!switching && lens != null && limit != null) {
            lens.setZoomDragging(dragging)
            lens.gestureZoom(moduleZoom(framed, module, limit))
        }
    }
    fun end(cancel: Boolean = false) {
        dragging = false
        if (cancel && !switching) target = null
    }
    fun select(value: Float) {
        if (!value.isFinite() || value <= 0f) return
        retryMarks = null
        dragging = false
        val framed = reachable(value)
        target = framed
        tap = framed
    }
    fun switched(next: OpticAnchor?) {
        startedNs = System.nanoTime()
        switching = true
        tap = null
        module = next
    }
    /** A reversal received while CameraX was binding belongs to the new
     * session. Keep the target pending until it reaches the correct route. */
    fun rebound() {
        target = target?.let(::reachable)
        switching = false
        val next = target?.let(::wanted)
        if (next == module) settle()
    }
    fun settle() { switching = false; tap = null; if (!dragging) target = null }
    /** Called only after all preview-bind configurations for *this exact* automatic
     * sensor have failed, before the still transaction. Keep the user's target if one
     * other public route can frame it. An unmeasured ceiling is not evidence of reach.
     * Once a fallback settles, or on stale callbacks, do not switch the idle finder. */
    fun recoverFailedAutoBind(failed: OpticAnchor): Boolean {
        if (!switching || module != failed || retryMarks != null) return false
        val goal = target ?: return false
        val initial = home ?: return false
        val routes = marks.filter { mark ->
            opticalModule(mark.route) != opticalModule(failed.route) &&
                (mark.ratio == goal || measured[mark.route.id] != null || mark.route.maxDigitalZoom != null)
        }
        val next = automaticModule(routes, goal, null, false, measured, initial)
        if (next == null && goal !in initial) return false
        retryMarks = routes
        switched(next)
        return true
    }
    fun reset() { dragging = false; module = null; retryMarks = null; settle() }
}

/** Key the decision by *which sensor* is wanted. Pixel-by-pixel movement
 * must neither restart the grace period nor tear down a working session. */
@Composable
internal fun DriveFinderZoom(
    dial: FinderAutoZoom, lens: CameraLens?, limit: ClosedFloatingPointRange<Float>?,
    ready: Boolean, enabled: Boolean, reduce: Boolean,
    observe: () -> CameraOpticsObservation?, maySwitch: () -> Boolean,
) {
    // Suppress recomposition for intermediate values on the same sensor.
    val wanted = remember(dial) { derivedStateOf {
        dial.wanted(dial.target ?: 1f)
    } }.value // Immutable target for this effect; a different optical route restarts it.
    val latestObserve by rememberUpdatedState(observe)
    val allowed by rememberUpdatedState(maySwitch)
    val outside by remember(dial, limit) { derivedStateOf {
        limit != null && dial.target?.let { it !in limit } == true
    } }
    val hasTarget by remember(dial) { derivedStateOf { dial.target != null } }
    LaunchedEffect(dial, lens, ready, enabled, wanted, dial.module, dial.dragging, dial.tap, dial.switching, outside, hasTarget, limit) {
        if (!enabled) {
            lens?.setZoomDragging(false)
            dial.end()
            if (!dial.switching) dial.settle()
            return@LaunchedEffect
        }
        if (!ready || lens == null || limit == null || dial.target == null) return@LaunchedEffect
        val from = dial.module
        val drag = dial.dragging
        val tap = dial.tap
        if (dial.switching) {
            dial.recordRange(from, limit)
            lens.setZoomDragging(drag)
            val latest = dial.target ?: return@LaunchedEffect
            lens.zoom(moduleZoom(latest, from, limit))
            val elapsed = (System.nanoTime() - dial.startedNs) / 1_000_000
            Diag.i("optic rebound target=$latest scale=${dial.scale} local=${lens.desiredZoom} bindMs=$elapsed")
            dial.rebound()
            return@LaunchedEffect
        }
        val tryLogical = from == null && !outside
        if (tap != null && (wanted == from || tryLogical)) {
            val start = lens.desiredZoom
            val stop = moduleZoom(tap, from, limit)
            if (!reduce && start != stop) {
                val begin = withFrameNanos { it }
                do {
                    val t = withFrameNanos { ((it - begin) / 155000000f).coerceIn(0f, 1f) }
                    if (dial.tap != tap) return@LaunchedEffect
                    lens.zoom(zoomTransition(start, stop, t))
                } while (t < 1f)
            } else lens.zoom(stop)
        }
        if (wanted == from) {
            if (!drag) dial.settle()
            return@LaunchedEffect
        }
        if (tryLogical && wanted != null) {
            // Allow HAL crossover, including the result latency after the last command.
            for (i in 0 until 10) {
                delay(32)
                val seen = latestObserve()
                if (logicalModuleSeen(wanted, seen) &&
                    (drag || lens.confirmedRatio()?.let { ratio ->
                        abs(ratio - (dial.target ?: 0f)) < .001f &&
                            (seen?.zoomRatio?.let { abs(it - ratio) <= maxOf(.025f,ratio*.025f) } != false)
                    } == true)) {
                    if (!drag) {
                        Diag.i("optic logical target=${dial.target} reported=${diagnosticOpticId(seen?.physicalId)} focalMm=${seen?.focalMm}")
                        dial.settle()
                    }
                    return@LaunchedEffect
                }
            }
        } else if (drag) delay(85)
        val target = dial.target ?: return@LaunchedEffect
        if (dial.wanted(target) != wanted) return@LaunchedEffect
        if (!allowed()) {
            if (!dial.dragging) dial.settle()
            return@LaunchedEffect
        }
        val seen = latestObserve()
        Diag.i("optic handoff target=$target from=${dial.scale} to=${wanted?.ratio ?: 1f} reported=${diagnosticOpticId(seen?.physicalId)} resultZoom=${seen?.zoomRatio}")
        dial.switched(wanted)
    }
}
