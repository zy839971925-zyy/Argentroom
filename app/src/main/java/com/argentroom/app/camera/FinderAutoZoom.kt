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

internal fun automaticModule(marks: List<OpticAnchor>, target: Float, bound: OpticAnchor?, dragging: Boolean): OpticAnchor? {
    if (!target.isFinite() || target <= 0f) return null
    // Stay on a sensor near a seam while the finger is moving. On release
    // choose the longest focal length that can still frame the subject.
    if (dragging && bound != null && bound.ratio > 1f && target in bound.ratio * .97f..bound.ratio) return bound
    if (target >= 1f) return marks.lastOrNull { it.ratio > 1f && it.ratio <= target }
    if (dragging && bound == null && target > .97f) return null
    return marks.lastOrNull { it.ratio < 1f && it.ratio <= target }
        ?: marks.firstOrNull { it.ratio < 1f }
}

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
internal class FinderAutoZoom(val marks: List<OpticAnchor>) {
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
    val range get() = home?.let { supported ->
        if (marks.isEmpty()) supported
        else minOf(supported.start, marks.first().ratio)..maxOf(supported.endInclusive, marks.last().ratio)
    }
    val pending get() = switching || dragging || tap != null || target != null

    fun begin() { tap = null; dragging = true }
    fun move(value: Float, lens: CameraLens?, limit: ClosedFloatingPointRange<Float>?) {
        if (!value.isFinite() || value <= 0f) return
        target = value
        if (!switching && lens != null && limit != null) {
            lens.setZoomDragging(dragging)
            lens.gestureZoom(moduleZoom(value, module, limit))
        }
    }
    fun end(cancel: Boolean = false) {
        dragging = false
        if (cancel && !switching) target = null
    }
    fun select(value: Float) {
        dragging = false
        target = value
        tap = value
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
        switching = false
        val next = target?.let { automaticModule(marks, it, module, dragging) }
        if (next == module) settle()
    }
    fun settle() { switching = false; tap = null; if (!dragging) target = null }
    fun reset() { dragging = false; module = null; settle() }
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
        automaticModule(dial.marks, dial.target ?: 1f, dial.module, dial.dragging)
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
        if (automaticModule(dial.marks, target, from, dial.dragging) != wanted) return@LaunchedEffect
        if (!allowed()) {
            if (!dial.dragging) dial.settle()
            return@LaunchedEffect
        }
        val seen = latestObserve()
        Diag.i("optic handoff target=$target from=${dial.scale} to=${wanted?.ratio ?: 1f} reported=${diagnosticOpticId(seen?.physicalId)} resultZoom=${seen?.zoomRatio}")
        dial.switched(wanted)
    }
}
