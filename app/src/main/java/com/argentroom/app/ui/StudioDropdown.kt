// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.argentroom.app.silverphase.spPressFeedback
import com.argentroom.app.silverphase.LocalSpReduceMotion
import kotlinx.coroutines.flow.first

private val LocalDropDriver = staticCompositionLocalOf<Animatable<Float, androidx.compose.animation.core.AnimationVector1D>?> { null }
internal val LocalDropAmount = staticCompositionLocalOf<(() -> Float)?> { null }

/** Keep the full Material hit target and semantics steady. Only the ink yields
 * to the same native press/cancel lifecycle. Multiline neighbours keep a real
 * gutter even when the font alone is taller than the default 48dp row. */
@Composable
internal fun StudioDropdownItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val press = remember { MutableInteractionSource() }
    DropdownMenuItem(
        text = { Box(Modifier.spPressFeedback(press, enabled, .978f)) { text() } },
        onClick = onClick, modifier = modifier,
        leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        enabled = enabled, interactionSource = press,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The toolbar and the popup use one clock. The original glyph and its pane
 * surrender their paint to the drop, but keep layout, focus and semantics. */
@Composable
internal fun StudioMenuAnchor(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    content: @Composable () -> Unit,
) {
    val reduce = LocalSpReduceMotion.current
    if (LocalInspectionMode.current) {
        Box(modifier) { content() }
        return
    }
    // Keep the anchor and pointer-input owner mounted when preferences change.
    // Changing motion style is not a new shutter/menu button.
    val driver = remember { Animatable(0f) }
    LaunchedEffect(reduce) { if (reduce) driver.snapTo(0f) }
    val latest by rememberUpdatedState(progress)
    val amount = remember(driver) { { latest?.invoke() ?: driver.value } }
    CompositionLocalProvider(LocalDropDriver provides driver, LocalDropAmount provides amount) {
        Box(modifier.graphicsLayer {
            alpha = if (reduce) 1f else 1f - (amount() / .23f).coerceIn(0f, 1f)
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
    val reduce = LocalSpReduceMotion.current
    if (LocalInspectionMode.current) {
        DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest,
            scrollState = key(pageKey) { rememberScrollState() }, content = content)
        return
    }
    var mounted by remember { mutableStateOf(false) }
    if (!expanded && (reduce || !mounted)) return
    val inset = 14.dp
    val pad = with(LocalDensity.current) { inset.roundToPx() }
    val position = remember(pad) { DropPosition(pad) }
    val motion = LocalDropDriver.current ?: remember { Animatable(if (reduce) 1f else 0f) }
    val amount: () -> Float = remember(motion, reduce) { { if (reduce) 1f else motion.value } }
    val dismiss by rememberUpdatedState(onDismissRequest)
    val glass = LocalStudioChrome.current.glass
    LaunchedEffect(expanded, reduce) {
        // The app's Reduce Motion switch is independent of the Android animator scale.
        // A stock DropdownMenu would still perform its own entrance/exit transition.
        if (reduce) {
            mounted = false
            // The reduced window paints directly at its destination via amount();
            // don't leave the separate source glyph faded after it closes.
            motion.snapTo(0f)
            return@LaunchedEffect
        }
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
                    // Both themes use the same measured source and one interruptible
                    // spring. Material keeps opaque ink and the true chip/icon bounds;
                    // it no longer scales an almost-full popup around an approximate pivot.
                    val container = Modifier.menuDrop({ position.source }, amount, useAnchorBounds = !glass,
                        fitInkInside = true).menuInk(start = .45f, fullyVisible = .88f, progress = amount)
                    Column(
                        Modifier.widthIn(min = 180.dp, max = 308.dp)
                            .semantics { isTraversalGroup = true }
                            .then(container)
                            .verticalScroll(key(pageKey) { rememberScrollState() })
                            .padding(vertical = 8.dp),
                        content = content,
                    )
                }
            }
        }
    }
}
