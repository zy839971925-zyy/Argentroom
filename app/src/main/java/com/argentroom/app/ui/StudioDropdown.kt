// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.argentroom.app.silverphase.LocalSpReduceMotion
import kotlinx.coroutines.flow.first

private val LocalDropDriver = staticCompositionLocalOf<Animatable<Float, androidx.compose.animation.core.AnimationVector1D>?> { null }
internal val LocalDropAmount = staticCompositionLocalOf<(() -> Float)?> { null }

/** The toolbar and the popup use one clock. The original glyph and its pane
 * surrender their paint to the drop, but keep layout, focus and semantics. */
@Composable
internal fun StudioMenuAnchor(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    content: @Composable () -> Unit,
) {
    if (LocalSpReduceMotion.current || LocalInspectionMode.current) {
        Box(modifier) { content() }
        return
    }
    val driver = remember { Animatable(0f) }
    val latest by rememberUpdatedState(progress)
    val amount = remember(driver) { { latest?.invoke() ?: driver.value } }
    CompositionLocalProvider(LocalDropDriver provides driver, LocalDropAmount provides amount) {
        Box(modifier.graphicsLayer {
            alpha = 1f - (amount() / .23f).coerceIn(0f, 1f)
        }) { content() }
    }
}

/** Overlap the triggering button. Derive the local source AFTER window
 * clamping, including split screen, RTL and the landscape camera rail. */
private class DropPosition(private val pad: Int) : PopupPositionProvider {
    var source by mutableStateOf<Rect?>(null)
        private set

    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val a = anchorBounds
        val w = popupContentSize.width
        val h = popupContentSize.height
        val end = if (a.center.x * 2 == windowSize.width) layoutDirection == LayoutDirection.Ltr
            else a.center.x * 2 > windowSize.width
        val x = (if (end) a.right + pad - w else a.left - pad)
            .coerceIn(0, (windowSize.width - w).coerceAtLeast(0))
        val y = (a.top - pad).coerceIn(0, (windowSize.height - h).coerceAtLeast(0))
        source = Rect(
            (a.left - x - pad).toFloat(), (a.top - y - pad).toFloat(),
            (a.right - x - pad).toFloat(), (a.bottom - y - pad).toFloat(),
        )
        return IntOffset(x, y)
    }
}

@Composable
internal fun StudioDropdown(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    pageKey: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalSpReduceMotion.current || LocalInspectionMode.current) {
        DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest,
            scrollState = key(pageKey) { rememberScrollState() }, content = content)
        return
    }
    var mounted by remember { mutableStateOf(false) }
    if (!expanded && !mounted) return
    val inset = 14.dp
    val pad = with(LocalDensity.current) { inset.roundToPx() }
    val position = remember(pad) { DropPosition(pad) }
    val motion = LocalDropDriver.current ?: remember { Animatable(0f) }
    val dismiss by rememberUpdatedState(onDismissRequest)
    val glass = LocalStudioChrome.current.glass
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val menuShape = remember { RoundedCornerShape(16.dp) }
    LaunchedEffect(expanded) {
        // Keep the window alive while folding. Reopening cancels this
        // coroutine and continues from the current value and velocity.
        if (expanded) {
            mounted = true
            // Wait for the first Popup measure so the opening spring never drops initial frames.
            snapshotFlow { position.source != null }.first { it }
        }
        motion.animateTo(if (expanded) 1f else 0f, menuSpring(expanded))
        if (!expanded) mounted = false
    }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = { if (expanded) dismiss() },
        properties = PopupProperties(focusable = true),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            LocalDropAmount provides null, LocalDropDriver provides null,
        ) {
            DetachedLiquidControls {
                Box(Modifier.pointerInput(expanded) {
                    if (expanded) detectTapGestures { dismiss() }
                    else awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }.padding(inset)) {
                    val container = if (glass) {
                        Modifier.menuDrop({ position.source }, { motion.value })
                            .menuInk { motion.value }
                    } else {
                        val shadowPx = with(LocalDensity.current) { 6.dp.toPx() }
                        Modifier.graphicsLayer {
                            val p = motion.value.coerceIn(0f, 1f)
                            val from = position.source
                            val pivotX = if (from != null && size.width > 0f) {
                                (from.center.x / size.width).coerceIn(0f, 1f)
                            } else 1f
                            transformOrigin = TransformOrigin(pivotX, 0f)
                            scaleX = 0.88f + 0.12f * p
                            scaleY = 0.82f + 0.18f * p
                            alpha = (p / 0.35f).coerceIn(0f, 1f)
                            shape = menuShape
                            clip = true
                            shadowElevation = shadowPx * p
                        }.background(surfaceColor, menuShape)
                    }
                    Column(
                        Modifier.widthIn(min = 180.dp, max = 308.dp)
                            .semantics { isTraversalGroup = true }
                            .then(container)
                            .verticalScroll(key(pageKey) { rememberScrollState() })
                            .padding(vertical = 6.dp),
                        content = content,
                    )
                }
            }
        }
    }
}
