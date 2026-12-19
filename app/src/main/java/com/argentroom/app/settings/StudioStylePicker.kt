// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.controlLens
import com.argentroom.app.silverphase.lensBounds

/** The row owns the only switch semantics and the full touch target. */
@Composable
internal fun StudioSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val current = rememberUpdatedState(onCheckedChange)
    val pending = remember(checked, enabled, rtl) { mutableStateOf<Float?>(null) }
    val rest = if (checked) 1f else 0f
    val quiet = LocalSpReduceMotion.current
    val value = animateFloatAsState(
        pending.value ?: rest,
        if (quiet || pending.value != null) SpMotion.snap() else SpMotion.pressRelease(.001f),
        label = "studioSwitch",
    )
    val colors = MaterialTheme.colorScheme
    val motion = if (!enabled) Modifier else Modifier.pointerInput(checked, rtl) {
        detectHorizontalDragGestures(
            onDragStart = { pending.value = value.value },
            onDragCancel = { pending.value = null },
            onDragEnd = {
                val next = (pending.value ?: rest) >= .5f
                pending.value = null
                if (next != checked) current.value(next)
            },
        ) { change, dx ->
            change.consume()
            val shift = dx / (size.width - size.height).coerceAtLeast(1)
            pending.value = ((pending.value ?: rest) + if (rtl) -shift else shift).coerceIn(0f, 1f)
        }
    }
    fun fraction() = (pending.value ?: value.value).coerceIn(0f, 1f)
    Canvas(
        Modifier.size(width = 50.dp, height = 30.dp).then(motion)
            .graphicsLayer { alpha = if (enabled) 1f else .38f }
            .controlLens(thumb = true, toggle = { fraction() }) {
                val p = fraction()
                val r = size.height * .5f
                val x = r + (size.width - size.height) * (if (rtl) 1f - p else p)
                val stretch = if (quiet) 0f else 4f * p * (1f - p)
                val diameter = size.height - 6.dp.toPx()
                lensBounds(x, r, diameter * (1f + .16f * stretch), diameter * (1f - .08f * stretch))
            },
    ) {
        val p = fraction()
        val r = size.height * .5f
        drawRoundRect(lerp(colors.outline, colors.primary, p), cornerRadius = CornerRadius(r))
        val x = r + (size.width - size.height) * (if (rtl) 1f - p else p)
        drawCircle(colors.onPrimary.copy(alpha = .35f), r * .57f, Offset(x, r))
    }
}
