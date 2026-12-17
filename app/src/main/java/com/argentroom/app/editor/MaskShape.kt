// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import com.argentroom.app.masks.BlendMode
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.MaskComponent

/**
 * The compact editor can move the first shape, not rebuild a compound
 * selection. Keep subsequent additions, exclusions and intersections in
 * their original order, plus the strength and inversion of each part.
 */
internal fun Mask.withPrimaryShape(shape: MaskComponent): Mask {
    val first = components.firstOrNull()
        ?: return copy(components = listOf(Mask.Component(BlendMode.ADD, shape)))
    if (shape == first.shape) return this
    return copy(components = components.toMutableList().also { it[0] = first.copy(shape = shape) })
}
