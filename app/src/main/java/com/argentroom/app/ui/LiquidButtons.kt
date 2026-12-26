/* Argentroom — native actions inside the Liquid Glass presentation. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.ui

import com.argentroom.app.silverphase.spPressFeedback

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioIconAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    if (!LocalStudioChrome.current.glass) {
        IconButton(
            onClick = onClick, modifier = modifier.liquidControl(input, enabled), enabled = enabled,
            interactionSource = input,
        ) {
            Box(Modifier.spPressFeedback(input, enabled, .91f), contentAlignment = Alignment.Center) { content() }
        }
        return
    }
    Box(
        modifier.size(48.dp).liquidControl(input, enabled, face = true)
            .clickable(interactionSource = input, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides glassPalette().ink.copy(alpha = if (enabled) 1f else .38f), content = content)
    }
}

/** Only the glass branch takes over paint. Text, hit size, action and semantic labels are stable. */
@Composable
internal fun StudioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
    glassAccent: Boolean = primary,
    shape: Shape = ButtonDefaults.shape,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    if (!LocalStudioChrome.current.glass) {
        if (primary) {
            Button(onClick, modifier.liquidControl(input, enabled).spPressFeedback(input, enabled, .965f), enabled = enabled, shape = shape, contentPadding = contentPadding, interactionSource = input, content = content)
        } else {
            FilledTonalButton(onClick, modifier.liquidControl(input, enabled).spPressFeedback(input, enabled, .965f), enabled = enabled, shape = shape, contentPadding = contentPadding, interactionSource = input, content = content)
        }
        return
    }
    val palette = glassPalette()
    val ink = when {
        !enabled -> palette.ink.copy(alpha = .38f)
        glassAccent -> palette.accent
        else -> palette.ink
    }
    Box(
        modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
            .liquidControl(input, enabled, selected = enabled && glassAccent, face = true)
            .clickable(interactionSource = input, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(Modifier.padding(contentPadding), verticalAlignment = Alignment.CenterVertically, content = content)
            }
        }
    }
}

/** Status, links and dialog actions stay subordinate to the primary glass surface. */
@Composable
internal fun StudioQuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    if (!LocalStudioChrome.current.glass) {
        TextButton(onClick = onClick, modifier = modifier.liquidControl(input, enabled).spPressFeedback(input, enabled, .975f), enabled = enabled, interactionSource = input, content = content)
    } else {
        StudioButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            primary = false,
            contentPadding = ButtonDefaults.TextButtonContentPadding,
            content = content,
        )
    }
}
