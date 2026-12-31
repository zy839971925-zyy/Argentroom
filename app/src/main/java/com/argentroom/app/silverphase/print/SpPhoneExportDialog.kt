/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.argentroom.app.silverphase

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.ui.LocalStudioChrome

/**
 * The editable export form is immediately laid out in a real modal Android
 * window. In contrast to the decorative inspector morph, neither its alpha,
 * viewport nor input can be held at zero by an interrupted animation.
 */
@Composable
internal fun SpPhoneExportDialog(
    reduceMotion: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val title = stringResource(R.string.tool_export_title)
    val chrome = LocalStudioChrome.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false, // Full-window dialog; our actual scrim handles outside taps.
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.matchParentSize()
                    .background(SpStyle.ink.copy(alpha = .28f))
                    .spControlId("ar_export_dialog_scrim")
                    .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            )
            // safeDrawing consumes the keyboard/navigation/cutout insets here;
            // the existing form's imePadding uses only any unconsumed remainder.
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val gutter = if (maxHeight < 420.dp) 6.dp else SpDesign.gutter
                val compact = maxHeight < 560.dp || LocalDensity.current.fontScale >= 1.5f
                val height = minOf(
                    640.dp,
                    if (compact) maxHeight - gutter * 2 else minOf(maxHeight * .86f, maxHeight - gutter * 2),
                ).coerceAtLeast(1.dp)
                val firstLayout = remember { booleanArrayOf(false) }
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = gutter, end = gutter, bottom = gutter)
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .height(height)
                        .spControlId("ar_export_dialog_surface")
                        .semantics { paneTitle = title }
                        .onSizeChanged { size ->
                            if (!firstLayout[0] && size.width > 0 && size.height > 0) {
                                firstLayout[0] = true
                                Diag.i("export-entry options dialog layout=${size.width}x${size.height}")
                            }
                        }
                        // Own the panel's blank space; never let it hit the scrim.
                        // Observe at Final without consuming children’s pointer events.
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Final)
                            }
                        },
                    shape = RoundedCornerShape(24.dp),
                    color = if (chrome.glass) SpStyle.canvas else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f)),
                    shadowElevation = 8.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().height(SpDesign.hitSize)) {
                            // The light is decorative: the first frame and all
                            // hit targets are complete even without a frame clock.
                            val light = remember { Animatable(0f) }
                            if (!reduceMotion) LaunchedEffect(Unit) {
                                light.animateTo(1f, SpMotion.easeOut(240))
                            }
                            val accent = MaterialTheme.colorScheme.primary
                            Canvas(Modifier.align(Alignment.Center).size(width = 54.dp, height = 2.dp)) {
                                val glow = if (reduceMotion) .4f else .32f + .3f * light.value
                                drawRoundRect(
                                    Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = glow), Color.Transparent)),
                                    cornerRadius = CornerRadius(size.height / 2f),
                                )
                            }
                            SpChromeButton(
                                spS(R.string.sp_collapse_panel), SpGlyph.CHEVRON_DOWN,
                                modifier = Modifier.align(Alignment.CenterEnd).spControlId("ar_export_dialog_close"),
                                onClick = onDismiss,
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                    }
                }
            }
        }
    }
}
