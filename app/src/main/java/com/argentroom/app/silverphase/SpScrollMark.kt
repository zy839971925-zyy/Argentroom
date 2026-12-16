// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * A quiet index on a darkroom sheet, in its existing end margin. A panel
 * that fits has no mark. Observe the scroll on draw, not in composition:
 * neither a fling nor a panel resize should recompose photo controls.
 */
@Composable
internal fun Modifier.spIndexedScroll(state: ScrollState = rememberScrollState()): Modifier {
    val ink = SpStyle.primary
    return drawWithContent {
        drawContent()
        val range = state.maxValue
        if (range <= 0 || range == Int.MAX_VALUE) return@drawWithContent
        val inset = 7.dp.toPx()
        val rail = size.height - 2f * inset
        val width = 2.dp.toPx()
        if (rail < 24.dp.toPx() || size.width < inset * 2f) return@drawWithContent
        val bar = (rail * (size.height / (size.height + range))).coerceIn(16.dp.toPx(), rail)
        val t = state.value.coerceIn(0, range).toFloat() / range
        val x = if (layoutDirection == LayoutDirection.Rtl) inset - width else size.width - inset
        drawRoundRect(
            ink.copy(alpha = if (state.isScrollInProgress) .62f else .32f),
            Offset(x, inset + (rail - bar) * t),
            Size(width, bar),
            CornerRadius(width * .5f),
        )
    }.verticalScroll(state)
}
