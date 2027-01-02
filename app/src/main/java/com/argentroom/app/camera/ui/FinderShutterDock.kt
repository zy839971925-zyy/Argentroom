// SPDX-License-Identifier: GPL-3.0-or-later
// Shutter button and last accepted camera original, including its long-press review.
@file:JvmName("SpCameraControlsKt")
@file:JvmMultifileClass

package com.argentroom.app.camera

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle

@Composable
internal fun Shutter(
    enabled: Boolean, busy: Boolean, countdown: Int, reduceMotion: Boolean, onClick: () -> Unit,
) {
    val title = if (countdown > 0) stringResource(R.string.camera_drive_timer_cancel, countdown)
        else stringResource(R.string.spcam_shutter)
    val busyStatus = if (busy && countdown == 0) stringResource(R.string.camera_shutter_busy) else null
    val input = remember { MutableInteractionSource() }
    val down by input.collectIsPressedAsState()
    // The same clickable owns the event. No interceptor, pointer delay
    // or render callback is introduced by the off-centre mechanical travel.
    val tactile = !reduceMotion && countdown == 0
    var point by remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(input, tactile) {
        point = Offset.Unspecified
        if (tactile) input.interactions.collect {
            if (it is PressInteraction.Press) point = it.pressPosition
        }
    }
    val travel by animateFloatAsState(
        when { reduceMotion -> 1f; down -> .925f; busy -> .97f; else -> 1f },
        if (reduceMotion) tween(0) else if (down) SpMotion.pressIn() else SpMotion.pressRelease(.001f),
        label = "driveTravel",
    )
    Box(
        Modifier
            .padding(horizontal = 12.dp)
            .size(84.dp)
            .clickable(interactionSource = input, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = title
                if (busyStatus != null) stateDescription = busyStatus
            }
            .graphicsLayer { alpha = if (enabled || busy) 1f else 0.45f }
            .shutterBezel(busy || countdown > 0 || (reduceMotion && down)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(if (countdown > 0) 27.dp else 58.dp)
                .graphicsLayer {
                    scaleX = travel
                    scaleY = travel
                    val sink = ((1f - travel) / .075f).coerceIn(0f, 1f)
                    translationY = 1.6.dp.toPx() * sink
                    val press = point
                    if (tactile && press.isSpecified && press.x.isFinite() && press.y.isFinite()) {
                        val middle = 42.dp.toPx()
                        cameraDistance = 640.dp.toPx()
                        rotationX = 5f * sink * ((press.y - middle) / middle).coerceIn(-1f, 1f)
                        rotationY = -5f * sink * ((press.x - middle) / middle).coerceIn(-1f, 1f)
                    } else {
                        rotationX = 0f
                        rotationY = 0f
                    }
                }
                .clip(if (countdown > 0) RoundedCornerShape(6.dp) else CircleShape)
                .shutterFace(busy || countdown > 0),
        )
        if (busy && countdown == 0) {
            // Reduced motion keeps the state cue, only removes the spin.
            ApertureIndex(Modifier.size(26.dp), SpStyle.ink, reduceMotion)
        }
    }
}

@Composable
internal fun LatestShot(
    shot: SpCameraShot?,
    hasPrevious: Boolean = false,
    waiting: Int,
    progress: Float?,
    rotation: Float,
    reduceMotion: Boolean,
    modifier: Modifier,
    onInspect: (() -> Unit)? = null,
    awaitingEditor:Boolean=false,
    onClick: () -> Unit,
) {
    val title = stringResource(R.string.spcam_latest)
    val archive = shot == null && hasPrevious
    val reviewStatus = when {
        awaitingEditor->stringResource(R.string.camera_latest_edit_waiting)
        archive -> if (onInspect != null) {
            stringResource(R.string.camera_gallery_archive) + " · " + stringResource(R.string.camera_drive_inspect_hint)
        } else stringResource(R.string.camera_gallery_archive)
        shot != null -> stringResource(shot.reviewStatus())
        else -> null
    }
    val queueStatus = if (waiting > 0) stringResource(R.string.camera_drive_queue_count, waiting) else null
    val status = listOfNotNull(reviewStatus, queueStatus).joinToString(" · ")
    val inspectLabel = if (onInspect != null) stringResource(R.string.camera_drive_inspect) else null
    val tapLabel = when{
        awaitingEditor->stringResource(R.string.camera_latest_edit_cancel)
        shot!=null||archive->stringResource(R.string.camera_latest_edit_original)
        else->null
    }
    Box(
        modifier
            .size(56.dp)
            .combinedClickable(
                enabled = shot != null || hasPrevious, role = Role.Button,
                onLongClickLabel = inspectLabel,
                onLongClick = onInspect,
                onClickLabel = tapLabel, onClick = onClick,
            )
            .semantics {
                contentDescription = title
                if (status.isNotEmpty()) stateDescription = status
            },
        contentAlignment = Alignment.Center,
    ) {
        val image = shot?.developed ?: shot?.latent
        // At larger type the count is itself the placeholder's useful
        // information. Do not stack a redundant glyph underneath it.
        val countCoversPlaceholder = waiting > 1 && LocalDensity.current.fontScale >= 1.5f
        Crossfade(targetState = image, animationSpec = tween(if (reduceMotion) 0 else 420, easing = com.argentroom.app.silverphase.SpMotion.EaseOut), label = "latestShot") { img ->
            Box(
                Modifier
                    .size(48.dp)
                    .rotate(rotation)
                    .clip(CircleShape)
                    .background(SpStyle.primary.copy(alpha = 0.12f))
                    .border(1.dp, SpStyle.primary.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (img != null) {
                    Image(
                        img, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            // A shot still in the developer reads as a latent image.
                            alpha = if (shot?.phase?.inProgress == true) 0.55f else 1f
                        },
                    )
                } else if (!countCoversPlaceholder) {
                    // Do not reveal an earlier photograph unprompted on a fresh launch.
                    SpGlyphIcon(
                        if (archive) SpGlyph.FILM_STACK else SpGlyph.PHOTO,
                        if (archive) SpStyle.accent else SpStyle.primary.copy(alpha = 0.7f),
                        Modifier.size(SpDesign.glyphSize),
                    )
                }
            }
        }
        if (waiting > 0) {
            if (progress != null && progress > 0f) {
                CircularProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(56.dp),
                    color = SpStyle.accent,
                    strokeWidth = 2.dp,
                    trackColor = SpStyle.primary.copy(alpha = 0.15f),
                )
            } else if (reduceMotion) {
                Box(Modifier.size(56.dp).border(2.dp, SpStyle.accent, CircleShape))
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(56.dp),
                    color = SpStyle.accent,
                    strokeWidth = 2.dp,
                    trackColor = SpStyle.primary.copy(alpha = 0.15f),
                )
            }
            if (waiting > 1) {
                val inset = with(LocalDensity.current) { 3.sp.toDp().coerceIn(4.dp, 6.dp) }
                Box(
                    modifier = Modifier.align(Alignment.TopEnd)
                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                        .clip(CircleShape).background(SpStyle.accent)
                        .padding(horizontal = inset, vertical = 3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // Natural font metrics, not the surrounding Material body
                    // line-height or a clipped nominal-height digital label.
                    BasicText(
                        if (waiting > 99) "99+" else waiting.toString(),
                        style = SpDesign.badge.copy(
                            color = SpStyle.ink, textAlign = TextAlign.Left,
                            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = true),
                        ), maxLines = 1,
                    )
                }
            }
        } else if (shot?.failed == true) {
            Box(
                Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(SpStyle.destructive),
            )
        }
    }
}
