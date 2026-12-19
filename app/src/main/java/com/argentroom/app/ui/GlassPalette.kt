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
    val base = if (light) SpektraBrand.glassBaseLight else SpektraBrand.glassBaseDark
    val solid = if (light) SpektraBrand.glassSolidLight else SpektraBrand.glassSolidDark
    val ink = if (light) SpektraBrand.glassInkLight else SpektraBrand.glassInkDark
    val accent = if (light) SpektraBrand.glassAccentLight else SpektraBrand.glassAccentDark
    val outline = if (light) SpektraBrand.glassOutlineLight else SpektraBrand.glassOutlineDark
    val lens = if (light) SpektraBrand.glassLensLight else SpektraBrand.glassLensDark
    val sheen = Brush.verticalGradient(
        0f to SpektraBrand.onCanvas.copy(alpha = if (light) .20f else .045f),
        .38f to Color.Transparent,
        .84f to SpektraBrand.scrim.copy(alpha = if (light) .018f else .045f),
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
