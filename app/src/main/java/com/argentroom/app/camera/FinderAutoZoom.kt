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
    // settle to the widest uncropped field capable of the intended framing.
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
    var tap by mutableStateOf<Float?>(null)
        private set
    val scale get() = module?.ratio ?: 1f
    val range get() = home?.let { minOf(it.start, marks.first().ratio)..maxOf(it.endInclusive, marks.last().ratio) }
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
        switching = true
        tap = null
        module = next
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
    val wanted = automaticModule(dial.marks, dial.target ?: 1f, dial.module, dial.dragging)
    val latestObserve by rememberUpdatedState(observe)
    val allowed by rememberUpdatedState(maySwitch)
    val outside = limit != null && dial.target?.let { it !in limit } == true
    LaunchedEffect(dial, lens, ready, enabled, wanted, dial.module, dial.dragging, dial.tap, dial.switching, outside, dial.target != null, limit) {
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
            lens.zoom(moduleZoom(requireNotNull(dial.target), from, limit))
            Diag.i("optic rebound target=${dial.target} scale=${dial.scale} local=${lens.desiredZoom}")
            dial.settle()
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
                if (logicalModuleSeen(wanted, seen)) {
                    if (!drag) {
                        Diag.i("optic logical target=${dial.target} reported=${diagnosticOpticId(seen?.physicalId)} focalMm=${seen?.focalMm}")
                        dial.settle()
                    }
                    return@LaunchedEffect
                }
            }
        } else if (drag) delay(85)
        val target = dial.target ?: return@LaunchedEffect
        if (automaticModule(dial.marks, target, from, dial.dragging) != wanted || !allowed()) return@LaunchedEffect
        val seen = latestObserve()
        Diag.i("optic handoff target=$target from=${dial.scale} to=${wanted?.ratio ?: 1f} reported=${diagnosticOpticId(seen?.physicalId)} resultZoom=${seen?.zoomRatio}")
        dial.switched(wanted)
    }
}
