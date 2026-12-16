// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spChromeSurface

/**
 * Opt-in contact review. Both bitmaps belong to the same exposure. A
 * developed DNG and its JPEG proxy can have different framing, so never
 * wipe one over the other or stretch them to imply registered pixels.
 * Reads existing thumbnails only. No image decode or render on entry.
 */
@Composable
internal fun CameraLightbox(
    shot: SpCameraShot,
    reduced: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val original = shot.latent
    val print = shot.developed
    var originalSelected by remember(shot.id) { mutableStateOf(false) }
    val usingOriginal = print == null || (originalSelected && original != null)
    val current = (if (usingOriginal) original else print) ?: return
    // Keep the mount stable if a differently cropped developed DNG
    // arrives. Fit the actual exposure; never reserve a portrait-sized
    // black slot for a landscape negative.
    val negative = original ?: current
    val aspect = negative.width.toFloat() / negative.height
    val caption = stringResource(if (usingOriginal) R.string.camera_drive_camera_thumb else R.string.camera_drive_print_thumb)
    var lifted by remember(shot.id) { mutableStateOf(reduced) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(shot.id) {
        lifted = true
        runCatching { focus.requestFocus() }
    }
    val appearance by animateFloatAsState(
        if (lifted) 1f else 0f, if (reduced) tween(0) else SpMotion.easeOut(180), label = "lightbox",
    )
    val pane = stringResource(R.string.camera_drive_inspect)
    Box(
        modifier.fillMaxSize().semantics { isTraversalGroup = true; paneTitle = pane },
        contentAlignment = Alignment.Center,
    ) {
        val back = stringResource(R.string.spcam_back)
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = .88f * appearance }
                .background(SpStyle.ink)
                .clearAndSetSemantics { }
                .clickable(interactionSource = null, indication = null, onClickLabel = back, onClick = onClose),
        )
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(12.dp)
                .widthIn(max = 380.dp).heightIn(max = 564.dp).fillMaxWidth()
                .graphicsLayer {
                    alpha = appearance
                    scaleX = .96f + .04f * appearance
                    scaleY = scaleX
                }
                .spChromeSurface(radius = 24.dp)
                // Hit-test this panel above the dismissible scrim. Do not
                // consume events meant for the actual tabs or back button.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SpChromeButton(back, SpGlyph.BACK, modifier = Modifier.focusRequester(focus), onClick = onClose)
                Text(
                    shot.filmName, Modifier.weight(1f).padding(horizontal = 6.dp),
                    style = SpDesign.label, color = SpStyle.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (print == null && shot.phase.inProgress) {
                    Text(
                        stringResource(R.string.spcam_latest_developing), Modifier.widthIn(max = 118.dp),
                        style = SpDesign.caption, color = SpStyle.accent, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            BoxWithConstraints(
                Modifier.weight(1f, fill = false).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val mat = 6.dp
                val border = mat * 2
                val w = minOf(maxWidth - border, (maxHeight - border) * aspect).coerceAtLeast(0.dp)
                if (w > 0.dp) {
                    val corners = RoundedCornerShape(5.dp)
                    Crossfade(
                        current,
                        Modifier.size(w + border, w / aspect + border)
                            .clip(corners).background(SpStyle.ink)
                            .border(1.dp, SpStyle.primary.copy(.16f), corners)
                            .padding(mat)
                            // Announce one frame, not both during a crossfade.
                            .semantics { contentDescription = caption },
                        if (reduced) tween(0) else tween(185, easing = SpMotion.EaseOut),
                        label = "contactSheetPrint",
                    ) { bitmap ->
                        Image(
                            bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.Medium,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                for (source in listOf(true, false)) {
                    val label = stringResource(if (source) R.string.camera_drive_camera_thumb else R.string.camera_drive_print_thumb)
                    val enabled = if (source) original != null else print != null
                    val selected = source == usingOriginal
                    Box(
                        Modifier.weight(1f).padding(vertical = 3.dp).heightIn(min = SpDesign.hitSize)
                            .clip(RoundedCornerShape(12.dp))
                            .background((if (selected) SpStyle.accent else SpStyle.primary).copy(if (selected) .094f else 0f))
                            .selectable(selected = selected, enabled = enabled, role = Role.Tab) { originalSelected = source },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = SpDesign.label,
                            color = when {
                                selected -> SpStyle.accent
                                enabled -> SpStyle.primary
                                else -> SpStyle.muted
                            },
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
