// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Resolve neutral darkroom optical surface tokens against the actual surface luminance.
 * Intentionally restrained: calm depth hairlines, no harsh white specular rim glare.
 */
internal class GlassPalette(val light: Boolean) {
    val base = if (light) Color(0xFFF3F5F8) else Color(0xFF1A1B1F)
    val solid = if (light) Color.White else Color(0xFF202226)
    val ink = if (light) Color(0xFF161920) else Color(0xFFF4F5F7)
    val accent = if (light) Color(0xFF8A4900) else Color(0xFFF5A64B)
    val outline = if (light) Color(0xFF6B707B) else Color(0xFF8F949E)
    val lens = if (light) Color(0xFFDDE2EB) else Color(0xFF3E4148)
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (light) .20f else .045f),
        .38f to Color.Transparent,
        .84f to Color.Black.copy(alpha = if (light) .018f else .045f),
        1f to Color.Transparent,
    )
    // Calm structural hairline without bright specular hotspots.
    val edge = rim(Offset.Zero, Offset.Infinite)

    fun rim(start: Offset, end: Offset) = Brush.linearGradient(
        0f to outline.copy(alpha = if (light) .22f else .22f),
        .5f to outline.copy(alpha = if (light) .12f else .10f),
        1f to outline.copy(alpha = if (light) .18f else .16f),
        start = start, end = end,
    )
}

private val dayGlass = GlassPalette(true)
private val nightGlass = GlassPalette(false)

@Composable
internal fun glassPalette(): GlassPalette =
    if (MaterialTheme.colorScheme.surface.luminance() > .5f) dayGlass else nightGlass
