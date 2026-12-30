// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.graphics.Bitmap
import androidx.compose.runtime.snapshots.Snapshot
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.MaskComponent
import com.argentroom.app.masks.hasSemantic
import com.argentroom.app.render.GradeCache

/**
 * A direct command on the live frame, never an observer of rotation. Opening
 * a recipe or restoring history already supplies geometry in that orientation.
 * Publish the angle, draft and masks together to the same preview/history readers.
 */
internal fun EditorSession.commitFraming(draft: CropCommit?, turnClockwise: Boolean): Boolean {
    if (draft == null && !turnClockwise) return false
    Snapshot.withMutableSnapshot {
        if (draft != null) {
            params.crop = draft.crop
            params.cropCenter = draft.center
            params.cropSize = draft.size
            params.straightenDegrees = draft.straighten
        }
        if (turnClockwise) {
            if (params.crop) {
                // Centres are fractions of each axis, spans of the LONG
                // axis. That denominator does not change on a quarter turn.
                val (x, y) = params.cropCenter
                val (w, h) = params.cropSize
                params.cropCenter = (1f - y) to x
                params.cropSize = h to w
            }
            if (params.localAdjustments.isNotEmpty()) {
                params.localAdjustments = params.localAdjustments.map { it.clockwise() }
            }
            rotation.value = rotation.value.next()
        }
    }
    return true
}

private fun LocalAdjustment.clockwise(): LocalAdjustment {
    if (mask.hasSemantic) return this // Retired legacy record is read-only.
    val moved = mask.components.map { part ->
        val next = when (val s = part.shape) {
            is MaskComponent.Linear -> s.copy(x0 = 1f - s.y0, y0 = s.x0, x1 = 1f - s.y1, y1 = s.x1)
            // Radial.alphaAt uses normalized axes. Swapping the radii
            // rotates both axes 90 degrees, even for a tilted ellipse.
            // Adding to angleDeg as well would turn the ellipse twice.
            is MaskComponent.Radial -> s.copy(cx = 1f - s.cy, cy = s.cx, rx = s.ry, ry = s.rx)
            // Recomputed for the newly oriented decode; there are no
            // stored vertices. Colour/luminance gates are also invariant.
            is MaskComponent.Semantic -> s
        }
        if (next === part.shape) part else part.copy(shape = next)
    }
    return copy(mask = mask.copy(components = moved))
}

/** Avoid accepting a crop against the previous settled frame while a new
 * source, turn, straighten or undo is pending. Same dimensions do not imply
 * the same geometry (e.g. a square photo or two fast quarter turns). */
internal class CropSurface(private val bitmap: Bitmap, private val source: GradeCache.DecodeKey) {
    fun current(
        visible: Bitmap?,
        uri: String?,
        kind: String,
        rotation: SourceRotation,
        straighten: Float,
    ): Bitmap? = bitmap.takeIf {
        it === visible && !it.isRecycled && source.uri == uri && source.kind == kind &&
            source.rotationDegrees == rotation.degrees && source.straightenDegrees == straighten
    }
}
