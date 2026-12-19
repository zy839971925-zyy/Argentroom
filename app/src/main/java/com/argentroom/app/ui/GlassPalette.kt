// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Resolve against the actual surface, including nested camera and editor scopes. */
internal class GlassPalette(val light: Boolean) {
    val base = if (light) Color(0xFFF6F8FB) else Color(0xFF202226)
    val solid = if (light) Color.White else Color(0xFF27292D)
    val ink = if (light) Color(0xFF171B22) else Color(0xFFF5F6F8)
    val accent = if (light) Color(0xFF723900) else Color(0xFFFFBD69)
    val outline = if (light) Color(0xFF747881) else Color(0xFF9C9FA6)
    val lens = if (light) Color(0xFFDCE2EB) else Color(0xFF393C42)
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (light) .54f else .105f),
        .35f to Color.White.copy(alpha = .012f),
        .82f to Color.Black.copy(alpha = if (light) .026f else .052f),
        1f to Color.White.copy(alpha = .055f),
    )
    // One directional reflection. Avoid superimposed strokes on the same silhouette.
    val edge = Brush.linearGradient(
        0f to Color.White.copy(alpha = if (light) .94f else .52f),
        .26f to ink.copy(alpha = .12f),
        .56f to ink.copy(alpha = .055f),
        .84f to ink.copy(alpha = .18f),
        1f to Color.White.copy(alpha = if (light) .80f else .36f),
    )
}

private val dayGlass = GlassPalette(true)
private val nightGlass = GlassPalette(false)

@Composable
internal fun glassPalette(): GlassPalette =
    if (MaterialTheme.colorScheme.surface.luminance() > .5f) dayGlass else nightGlass
