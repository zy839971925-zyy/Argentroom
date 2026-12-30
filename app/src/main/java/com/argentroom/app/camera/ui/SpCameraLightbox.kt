// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.silverphase.spClickable

/** A committed print is not an editor input. Recheck the live roll at activation:
 * its last entry can change before Compose receives the next StateFlow value. */
internal fun SpCameraShot.reviewOriginalIfCurrent(current: SpCameraShot?): Uri? =
    original.takeIf {
        current != null && id == current.id && original == current.original &&
            editorCanOpen() && current.editorCanOpen()
    }

internal fun SpCameraShot.reviewStatus(): Int = when (phase) {
    SpShotPhase.WAITING -> R.string.camera_proof_waiting
    SpShotPhase.DEVELOPING -> R.string.camera_proof_developing
    SpShotPhase.DONE -> when {
        failed -> R.string.camera_proof_partial
        developed == null -> R.string.camera_proof_no_preview
        else -> R.string.camera_proof_ready
    }
    SpShotPhase.FAILED -> when {
        rawUnavailable -> R.string.camera_raw_companion_kept
        rawRejection!=null -> rawRejection.retainedLabel()
        retainOnlyRaw -> R.string.camera_proof_raw_retained
        else -> R.string.camera_proof_failed
    }
    SpShotPhase.APP_ONLY -> if (failed) R.string.camera_proof_partial else R.string.camera_proof_private
    SpShotPhase.RETAIN_FAILED -> R.string.studio_camera_original_failed
}

/** A no-bitmap review still shows the actual terminal outcome, not a
 * generic "kept" that hides this shot's decode rejection. */
internal fun SpCameraShot?.retainedReviewMessage(available:Boolean):Int=when{
    !available->R.string.camera_drive_temp_unavailable
    this==null->R.string.camera_gallery_original_kept
    phase==SpShotPhase.FAILED||phase==SpShotPhase.RETAIN_FAILED||
        (phase==SpShotPhase.DONE||phase==SpShotPhase.APP_ONLY)&&failed->reviewStatus()
    else->R.string.camera_gallery_original_kept
}

/**
 * Opt-in contact review. Both bitmaps belong to the same exposure. A
 * developed DNG and its JPEG proxy can have different framing, so never
 * wipe one over the other or stretch them to imply registered pixels.
 * Entry uses existing thumbnails only. Actual JPEG pixels are read only
 * when explicitly requested, never from a substitute DNG or the finder.
 */
@Composable
internal fun CameraLightbox(
    shot: SpCameraShot,
    reduced: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onEditOriginal: ((SpCameraShot) -> Unit)? = null,
) {
    // Temporary recovery has its own file check and lives outside review.
    if (shot.phase == SpShotPhase.RETAIN_FAILED) return
    val haptic = rememberSpHaptics()
    val original = shot.captureProof ?: shot.latent
    val print = shot.developed
    var originalSelected by remember(shot.id) { mutableStateOf(false) }
    var reportOpen by remember(shot.id){mutableStateOf(false)}
    val usingOriginal = print == null || (originalSelected && original != null)
    val current = (if (usingOriginal) original else print) ?: return
    // Keep the mount stable if a differently cropped developed DNG
    // arrives. Fit the actual exposure; never reserve a portrait-sized
    // black slot for a landscape negative.
    val negative = original ?: current
    val aspect = negative.width.toFloat() / negative.height
    val originalLabel = if (shot.dedicatedRawOnly || shot.captureProofIsRaw) R.string.camera_max_raw_thumb else R.string.camera_drive_camera_thumb
    val caption = stringResource(if (usingOriginal) originalLabel else R.string.camera_drive_print_thumb)
    var lifted by remember(shot.id) { mutableStateOf(reduced) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(shot.id) {
        lifted = true
        runCatching { focus.requestFocus() }
    }
    val appearance by animateFloatAsState(
        if (lifted) 1f else 0f, if (reduced) tween(0) else SpMotion.easeOut(180), label = "lightbox",
    )
    val pane=stringResource(R.string.camera_drive_inspect)
    val back=stringResource(R.string.spcam_back)
    val title:@Composable (Boolean)->Unit={wide->
        Column{
            Text(shot.filmName,style=SpDesign.label,color=SpStyle.primary,
                maxLines=if(wide)2 else 1,overflow=TextOverflow.Ellipsis)
            // Only after a real completed result, not an advertised RAW route.
            if(shot.phase==SpShotPhase.DONE){
                val format=if(shot.name.endsWith(".dng",ignoreCase=true))"DNG" else "JPEG"
                Text(stringResource(R.string.camera_proof_input,format),style=SpDesign.caption,
                    color=SpStyle.secondaryText,maxLines=if(wide)2 else 1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
    val editAction:@Composable (Modifier)->Unit={actionModifier->
        onEditOriginal?.let{edit->
            val ready=shot.editorCanOpen()
            Box(actionModifier.heightIn(min=SpDesign.hitSize).clip(RoundedCornerShape(12.dp))
                .spClickable(enabled=ready){if(ready)edit(shot)}.padding(horizontal=6.dp),
                contentAlignment=Alignment.Center){
                Text(stringResource(R.string.camera_proof_edit),style=SpDesign.label,
                    color=if(ready)SpStyle.accent else SpStyle.muted,
                    textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
    val picture:@Composable (Modifier)->Unit={pictureModifier->
        BoxWithConstraints(pictureModifier,contentAlignment=Alignment.Center){
            val mat=6.dp
            val border=mat*2
            val w=minOf(maxWidth-border,(maxHeight-border)*aspect).coerceAtLeast(0.dp)
            if(w>0.dp){
                val corners=RoundedCornerShape(5.dp)
                CameraContactPicture(shot,current,caption,usingOriginal,reduced,
                    Modifier.size(w+border,w/aspect+border).clip(corners).background(SpStyle.ink)
                        .border(1.dp,SpStyle.primary.copy(.16f),corners).padding(mat))
            }
        }
    }
    val outcome:@Composable (Boolean)->Unit={wide->
        // Keep the actual result with the photo even after a transient notice.
        Text(stringResource(shot.reviewStatus()),
            Modifier.fillMaxWidth().semantics{liveRegion=LiveRegionMode.Polite}
                .padding(horizontal=4.dp,vertical=5.dp),
            style=SpDesign.label,textAlign=if(wide)TextAlign.Start else TextAlign.Center,
            color=if(shot.failed||shot.phase==SpShotPhase.FAILED)SpStyle.accent else SpStyle.primary.copy(.82f),
            maxLines=if(wide)Int.MAX_VALUE else if(shot.rawRejection!=null)4 else 2,
            overflow=TextOverflow.Ellipsis)
        if(shot.captureReport!=null){
            Box(Modifier.fillMaxWidth().heightIn(min=SpDesign.hitSize).clip(RoundedCornerShape(12.dp))
                .spClickable{reportOpen=true},contentAlignment=Alignment.Center){
                Text(stringResource(R.string.capture_evidence_title),color=SpStyle.accent,style=SpDesign.label,
                    textAlign=TextAlign.Center)
            }
        }
    }
    val sourceSelector:@Composable ()->Unit={
        // Slide one continuous selection surface under the stationary
        // labels. The indicator lives in draw, never in the image layout.
        val slide by animateFloatAsState(
            if (usingOriginal) 0f else 1f,
            if (reduced) tween(0) else SpMotion.smooth028(), label = "proofSelector",
        )
        val accent = SpStyle.accent
        Row(Modifier.fillMaxWidth().selectableGroup().drawWithCache {
            val inset = 3.dp.toPx()
            val radius = CornerRadius(12.dp.toPx())
            val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
            onDrawBehind {
                val x = (if (rtl) 1f - slide else slide) * size.width * .5f
                drawRoundRect(accent.copy(.13f), Offset(x, inset),
                    Size(size.width * .5f, (size.height - inset * 2).coerceAtLeast(0f)), radius)
            }
        }, verticalAlignment = Alignment.CenterVertically) {
            for (source in listOf(true, false)) {
                val label = stringResource(if (source) originalLabel else R.string.camera_drive_print_thumb)
                val enabled = if (source) original != null else print != null
                val selected = source == usingOriginal
                Box(
                    Modifier.weight(1f).padding(vertical = 3.dp).heightIn(min = SpDesign.hitSize)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = selected, enabled = enabled, role = Role.Tab) {
                            if (source != usingOriginal) haptic.select()
                            originalSelected = source
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = SpDesign.label, textAlign = TextAlign.Center,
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
    BoxWithConstraints(
        modifier.fillMaxSize().semantics{isTraversalGroup=true;paneTitle=pane},
        contentAlignment=Alignment.Center,
    ){
        // Actual available window, not the device model or merely the
        // orientation flag. A short wide window should not squeeze a
        // photograph into the leftover height of a portrait-only card.
        val wide=maxWidth>=540.dp&&maxWidth>maxHeight*1.12f
        Box(
            Modifier.matchParentSize().graphicsLayer{alpha=.88f*appearance}.background(SpStyle.ink)
                .clearAndSetSemantics{}
                .clickable(interactionSource=null,indication=null,onClickLabel=back,onClick=onClose),
        )
        val card=Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(12.dp).widthIn(max=if(wide)744.dp else 380.dp)
            .heightIn(max=if(wide)540.dp else 564.dp).fillMaxWidth()
            .then(if(wide)Modifier.fillMaxHeight()else Modifier)
            .graphicsLayer{
                alpha=appearance
                scaleX=.96f+.04f*appearance
                scaleY=scaleX
            }.spChromeSurface(radius=24.dp)
            // Keep the real card's touches above the dismissible scrim.
            .pointerInput(Unit){awaitPointerEventScope{while(true)awaitPointerEvent()}}
            .padding(horizontal=12.dp,vertical=6.dp)
        if(wide){
            Row(card,horizontalArrangement=Arrangement.spacedBy(12.dp),
                verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1.15f).fillMaxHeight(),
                    horizontalAlignment=Alignment.CenterHorizontally){
                    picture(Modifier.weight(1f).fillMaxWidth())
                    sourceSelector()
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        SpChromeButton(back,SpGlyph.BACK,modifier=Modifier.focusRequester(focus),onClick=onClose)
                        Box(Modifier.weight(1f).padding(horizontal=6.dp)){title(true)}
                    }
                    editAction(Modifier.fillMaxWidth())
                    outcome(true)
                }
            }
        }else{
            Column(card,horizontalAlignment=Alignment.CenterHorizontally){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    SpChromeButton(back,SpGlyph.BACK,modifier=Modifier.focusRequester(focus),onClick=onClose)
                    Box(Modifier.weight(1f).padding(horizontal=6.dp)){title(false)}
                    editAction(Modifier.widthIn(min=SpDesign.hitSize,max=128.dp))
                }
                picture(Modifier.weight(1f,fill=false).fillMaxWidth())
                outcome(false)
                sourceSelector()
            }
        }
    }
    if(reportOpen)shot.captureReport?.let{CameraCaptureReportDialog(it){reportOpen=false}}
}
