// SPDX-License-Identifier: GPL-3.0-or-later
// Small shared controls for finder buttons, selection indicators and the compact pill.
@file:JvmName("SpCameraControlsKt")
@file:JvmMultifileClass

package com.argentroom.app.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.silverphase.spClickable
import com.argentroom.app.ui.LiquidToolbar
import com.argentroom.app.ui.glassPalette

@Composable
internal fun SpRoundGlass(content: @Composable BoxScope.() -> Unit) {
    LiquidToolbar(fallbackSurface = Modifier.spChromeSurface(radius = 24.dp), contentAlignment = Alignment.Center, content = content)
}

@Composable
internal fun SpCamButton(
    title: String,
    glyph: SpCamGlyph,
    enabled: Boolean,
    rotation: Float,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = glassPalette()
    val color = when {
        !enabled -> palette.ink.copy(alpha = .38f)
        selected -> palette.accent
        else -> palette.ink.copy(alpha = 0.9f)
    }
    Box(
        Modifier
            .size(SpDesign.hitSize)
            .spClickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        SpCamGlyphIcon(glyph, color, Modifier.size(SpDesign.glyphSize).rotate(rotation))
    }
}

@Composable
internal fun CheckSlot(checked: Boolean) {
    Box(Modifier.size(14.dp)) {
        if (checked) SpGlyphIcon(SpGlyph.CHECK, glassPalette().accent, Modifier.size(14.dp))
    }
}

@Composable
internal fun SpPill(
    text: String, modifier: Modifier = Modifier,
    accent: Boolean = false, description: String? = null, onClick: (() -> Unit)? = null,
) {
    Text(
        text,
        style = SpDesign.caption,
        color = if (accent) SpStyle.accent else SpStyle.primary.copy(alpha = 0.85f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(CircleShape)
            .background(SpStyle.ink.copy(alpha = 0.35f))
            .then(if (onClick != null) Modifier.spClickable(onClick = onClick) else Modifier)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}
