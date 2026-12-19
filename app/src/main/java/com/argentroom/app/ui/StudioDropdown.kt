// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion

/** Keep the platform popup's anchor, focus, scrolling and back handling. Animate
 * only the menu inside it, without measuring a changing list on each frame. */
@Composable
internal fun StudioDropdown(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val chrome = LocalStudioChrome.current
    if (!chrome.glass) {
        DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, content = content)
        return
    }
    val palette = glassPalette()
    val reduce = LocalSpReduceMotion.current || LocalInspectionMode.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val outline = RoundedCornerShape(20.dp)
    val progress = remember { Animatable(0f) }
    LaunchedEffect(expanded, reduce) {
        if (reduce) progress.snapTo(if (expanded) 1f else 0f)
        else if (expanded) progress.animateTo(1f, spring(dampingRatio = .81f, stiffness = 680f))
        else if (progress.value != 0f) progress.animateTo(0f, SpMotion.easeOut(85))
    }
    DropdownMenu(
        expanded = expanded, onDismissRequest = onDismissRequest, containerColor = Color.Transparent,
        tonalElevation = 0.dp, shadowElevation = 0.dp, shape = RoundedCornerShape(0.dp),
    ) {
        // Popup contents are not members of the toolbar that launched them.
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            DetachedLiquidControls {
                Column(
                    Modifier.graphicsLayer {
                        val p = if (reduce) 1f else progress.value
                        transformOrigin = TransformOrigin(if (rtl) .12f else .88f, 0f)
                        scaleX = .28f + .72f * p
                        scaleY = .16f + .84f * (p + .37f * p * (1f - p))
                        alpha = (p * 2.8f).coerceIn(0f, 1f)
                        shape = outline
                        clip = true
                        shadowElevation = 6.dp.toPx()
                    }.background(if (chrome.opaque) palette.solid else palette.base.copy(alpha = .965f))
                        .then(if (chrome.opaque) Modifier.border(1.dp, palette.outline, outline)
                            else Modifier.border(.65.dp, palette.edge, outline))
                        .padding(vertical = 5.dp),
                    content = content,
                )
            }
        }
    }
}
