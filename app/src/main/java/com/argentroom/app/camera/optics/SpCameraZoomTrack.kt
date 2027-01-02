// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow

/**
 * CameraX exposes one continuous range. Marks on our ring are shortcuts,
 * not claims about the device's physical cameras. Equal travel doubles the
 * ratio at both ends of the ring. Never integrate from lagging LiveData.
 */
internal class SpZoomTrack private constructor(val low: Float, val high: Float, opticalStops:List<Float>) {
    private val lower = log2(low)
    private val upper = log2(high)
    private val turnsPerDp = ((upper - lower) / 220f).coerceIn(1f / 80f, 1f / 38f)

    private val marks = opticalStops.filter { it.isFinite() && it in low..high }.distinct().sorted().ifEmpty{listOf(1f)}

    fun shortcuts(slots: Int): List<Float> = visibleOpticMarks(marks,slots)

    fun nearest(stops: List<Float>, current: Float): Float =
        stops.minBy { abs(log2(current / it)) }

    inner class Gesture(value: Float) {
        private var turns = log2(value.coerceIn(low, high))
        private var notch = marks.firstOrNull { it == value }
        var tick = false
            private set
        var requested = value.coerceIn(low, high)
            private set
        private var sent = requested

        /**
         * Continuous log2 drag without snapping the output value: precision jumps
         * belong to shortcut taps, while dragging returns the exact continuous ratio.
         * Hysteresis applies ONLY to the tactile detent tick when passing stops so
         * the motor buzzes once without distorting or sticking the zoom ratio.
         */
        fun move(dp: Float): Float {
            tick = false
            if (!dp.isFinite()) return requested
            turns = (turns + dp * turnsPerDp).coerceIn(lower, upper)
            val raw = when (turns) {
                lower -> low
                upper -> high
                else -> 2f.pow(turns).coerceIn(low, high)
            }
            val previous = notch
            notch = if (raw == high || raw == low) {
                marks.firstOrNull { it == raw }
            } else {
                previous?.takeIf { abs(log2(it / raw)) < .058f }
                    ?: nearest(marks, raw).takeIf { abs(log2(it / raw)) <= .033f }
            }
            tick = notch != null && previous != notch
            requested = raw
            return requested
        }

        /** Called once per display frame, then once more on a clean release. */
        fun drain(): Float? {
            if (requested == sent) return null
            sent = requested
            return requested
        }
    }

    companion object {
        fun from(min: Float, max: Float, opticalStops:List<Float> = emptyList(), usableWithoutZoom:Boolean=false): SpZoomTrack? {
            if (!min.isFinite() || !max.isFinite() || min <= 0f || min > 1f || max < 1f) return null
            if (max - min < .05f && !usableWithoutZoom) return null
            return SpZoomTrack(min, max,opticalStops)
        }
    }
}


/**
 * One drag owns its accumulated log-space intent, even while a newly bound
 * optical route reports a different real zoom range. Rebase at that intent
 * (or the new boundary), never at lagging ZoomState. Distinguish the
 * gesture's extended optical range from CameraControl's actual range:
 * only clamped, changed absolute commands leave this mailbox.
 */
internal class StableZoomDrag(initialTrack:SpZoomTrack, initial:Float) {
    private var track=initialTrack
    private var gesture=track.Gesture(initial)
    private var lastSent=gesture.requested

    val tick get()=gesture.tick

    private fun rebase(next:SpZoomTrack) {
        if(next===track)return
        gesture=next.Gesture(gesture.requested)
        track=next
    }

    fun move(next:SpZoomTrack, dp:Float):Float {
        rebase(next)
        return gesture.move(dp)
    }

    fun target(next:SpZoomTrack):Float {
        rebase(next)
        return gesture.requested
    }

    fun drain(next:SpZoomTrack, actualLow:Float, actualHigh:Float):Float? {
        val value=target(next).coerceIn(actualLow,actualHigh)
        if(value==lastSent)return null
        lastSent=value
        return value
    }
}

/** Main-thread mailbox for gesture intents, not a synthetic sensor readout.
 * Offer returns true only for an empty mailbox; the caller posts one vsync.
 * A clean release drains the exact trailing value; a removed/rebound view
 * invalidates its mailbox, so it cannot drive the next sensor. */
internal class FinderZoomFrames {
    private var pending:Float?=null
    fun offer(ratio:Float):Boolean {
        if(!ratio.isFinite() || ratio<=0f) return false
        val schedule=pending==null
        pending=ratio
        return schedule
    }
    fun drain():Float?=pending.also { pending=null }
    fun cancel(){pending=null}
}

/** Time based, so a 120 Hz finder follows the same curve as a 60 Hz one.
 * Log space gives identical pacing for 0.6→1.2 and 2→4. */
internal fun followZoom(previous:Float,target:Float,elapsedMs:Long):Float {
    if(!target.isFinite() || target<=0f)return previous
    if(!previous.isFinite() || previous<=0f || abs(log2(target/previous))<.001f)return target
    val fraction=1f-kotlin.math.exp(-elapsedMs.coerceIn(1L,96L).toFloat()/18f)
    return (previous*2f.pow(log2(target/previous)*fraction))
        .coerceIn(minOf(previous,target),maxOf(previous,target))
}

internal fun canUseLogicalStop(stop:OpticAnchor,parent:String?,range:ClosedFloatingPointRange<Float>?)=
    range!=null && stop.route.physicalId!=null && stop.route.logicalId==parent && !stop.route.front &&
        stop.ratio in range && stop.ratio<=1f && stop.ratio>0f

/** An explicit clean release can choose a public optical stop outside the
 * current logical zoom range. It is a new lens selection, not a synthetic
 * CameraControl zoom value. A small boundary overshoot, reversal, or a
 * pinned physical session never triggers a switch. */
internal fun externalOpticAtRelease(anchors:List<OpticAnchor>, pinned:Boolean,
    low:Float,high:Float,target:Float):OpticAnchor? {
    if(pinned||!low.isFinite()||!high.isFinite()||low<=0f||high<low||
        !target.isFinite()||target<=0f||target in low..high)return null
    val boundary=if(target<low)low else high
    val side=anchors.filter{it.ratio.isFinite()&&it.ratio>0f&&
        (if(target<low)it.ratio<low else it.ratio>high)}
    val closest=side.minByOrNull{abs(log2(target/it.ratio))}?:return null
    // Commit only once the user has deliberately passed the log-space
    // midpoint. Inside that midpoint, continue to use the actual bound lens.
    return closest.takeIf{abs(log2(target/it.ratio)) < abs(log2(target/boundary))}
}

internal fun zoomTransition(from:Float,to:Float,fraction:Float):Float {
    if(fraction<=0f)return from
    if(fraction>=1f)return to
    val progress=fraction*fraction*(3f-2f*fraction)
    return (from*2f.pow(log2(to/from)*progress)).coerceIn(minOf(from,to),maxOf(from,to))
}
