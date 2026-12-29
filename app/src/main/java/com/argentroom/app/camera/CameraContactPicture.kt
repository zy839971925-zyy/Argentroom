// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.render.PreviewBitmapOwner
import com.argentroom.app.render.produceOwnedPreviewBitmap
import com.argentroom.app.render.rememberLeasedImage
import com.argentroom.app.render.retirePreviewBitmap
import com.argentroom.app.render.withOwnedContext
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.rememberSpHaptics
import kotlinx.coroutines.isActive
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** The ordinary loupe is cost-free until the user picks a point on the developed JPEG.
 * A second tap or Back returns to the complete frame; new shots, switching tabs and
 * backgrounding forget the region. No zoomed version enters the roll's bitmap cache. */
@Composable
internal fun CameraContactPicture(
    shot: SpCameraShot,
    photo: ImageBitmap,
    caption: String,
    originalSelected: Boolean,
    reduced: Boolean,
    modifier: Modifier = Modifier,
) {
    val printIdentity=shot.printIdentity?.takeIf{shot.phase==SpShotPhase.DONE}
    val identity=printIdentity?.takeUnless{originalSelected}
    val uri = shot.resultUri
    var point by remember(shot.id, identity, uri) { mutableStateOf<Offset?>(null) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val hit = with(LocalDensity.current) { SpDesign.hitSize.roundToPx() }
    val canInspect = identity != null && uri != null && minOf(bounds.width, bounds.height) >= hit
    val location = point.takeIf { canInspect }
    // Keep the shot-owned 384px thumbnail instant. A verified, private fit
    // proof is retained only while this contact sheet is alive. Toggling
    // original/print cannot thrash the same full JPEG read.
    val app=LocalContext.current.applicationContext
    val sharp=remember(shot.id,printIdentity,uri){PreviewBitmapOwner()}
    DisposableEffect(sharp){onDispose{sharp.close()}}
    var attemptedEdge by remember(sharp){mutableIntStateOf(0)}
    val targetEdge=maxOf(bounds.width,bounds.height).coerceAtMost(1440)
    LaunchedEffect(sharp,identity,uri,targetEdge,location==null){
        if(location!=null||identity==null||uri==null)return@LaunchedEffect
        val currentEdge=maxOf(sharp.image?.width?:photo.width,sharp.image?.height?:photo.height)
        if(targetEdge<=384||targetEdge<=maxOf(currentEdge,attemptedEdge))return@LaunchedEffect
        // Opening/rotating the contact sheet can perform several immediate
        // layouts. Let the target settle while the existing proof is visible.
        // A change of the short axis alone never restarts the same decode.
        delay(40)
        val decoded=produceOwnedPreviewBitmap(ProcessDispatchers.io){
            if(!isActive)null else identity.fitPreview(app,uri,targetEdge){isActive}
        }
        if(isActive){
            attemptedEdge=maxOf(attemptedEdge,targetEdge)
            if(decoded!=null)sharp.replace(decoded)
        }else decoded?.let(::retirePreviewBitmap)
    }
    val sharpImage=sharp.image?.let{bitmap->remember(bitmap){bitmap.asImageBitmap()}}
    val displayPhoto=if(originalSelected)shot.captureProof?:photo else sharpImage?:photo
    val haptics = rememberSpHaptics()
    val detail = stringResource(R.string.camera_proof_pixel)
    val exit = stringResource(R.string.camera_proof_whole)
    val toggle = if (location == null) detail else exit
    val label = if (location == null) caption else detail
    val currentThumbSize by rememberUpdatedState(IntSize(displayPhoto.width, displayPhoto.height))
    fun select(position: Offset?) {
        if (point != position) haptics.select()
        point = position
    }
    BackHandler(enabled = location != null) { select(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { point = null }
    val inspect = if (!canInspect) Modifier else Modifier
        .semantics {
            role = Role.Button
            onClick(toggle) {
                select(if (location == null) Offset(.5f, .5f) else null)
                true
            }
        }
        .pointerInput(location, shot.id, identity, bounds) {
            detectTapGestures { at ->
                if (location != null) select(null)
                else proofPoint(at, bounds, currentThumbSize)?.let(::select)
            }
        }
    Box(
        modifier.onSizeChanged { bounds = it }
            .then(when{
                location==null&&!originalSelected&&sharpImage!=null->Modifier.testTag("ar_contact_verified_fit")
                location==null&&!originalSelected&&targetEdge>384&&attemptedEdge>=targetEdge->Modifier.testTag("ar_contact_fit_checked")
                else->Modifier
            })
            .semantics(mergeDescendants = true) { contentDescription = label }
            .then(inspect),
        contentAlignment = Alignment.Center,
    ) {
        if (location == null || identity == null || uri == null) {
            Crossfade(
                displayPhoto,
                Modifier.fillMaxSize(),
                if (reduced) tween(0) else tween(185, easing = SpMotion.EaseOut),
                label = "contactSheetPrint",
            ) {
                // The outgoing animation still reads the old owned bitmap.
                // Retirement waits for this actual composition's read lease.
                rememberLeasedImage(it.asAndroidBitmap())?.let{image->
                    Image(image,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit,filterQuality=FilterQuality.Medium)
                }
            }
            if (canInspect) {
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(SpStyle.ink.copy(.88f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .clearAndSetSemantics { },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SpGlyphIcon(SpGlyph.SEARCH, SpStyle.primary, Modifier.size(13.dp))
                    Text(stringResource(R.string.camera_proof_ratio), style = SpDesign.caption, color = SpStyle.primary)
                }
            }
        } else key(shot.id, identity, uri, bounds, location) {
            val app = LocalContext.current.applicationContext
            val view = bounds
            var reading by remember { mutableStateOf(true) }
            var sample by remember { mutableStateOf<CameraPrintSample?>(null) }
            LaunchedEffect(Unit){
                val delivered=withOwnedContext(ProcessDispatchers.io,dispose={result:ContactSampleDelivery->
                    result.value?.image?.asAndroidBitmap()?.let(::retirePreviewBitmap)
                }){ContactSampleDelivery(identity.sample(app,uri,location,view){isActive})}.value
                try{
                    if(isActive){
                        sample=delivered
                        reading=false
                        if(delivered!=null)awaitCancellation()
                    }
                }finally{
                    sample=null
                    delivered?.image?.asAndroidBitmap()?.let(::retirePreviewBitmap)
                }
            }
            val frame=sample
            val image=frame?.image?.asAndroidBitmap()?.let{rememberLeasedImage(it)}
            if(frame!=null&&image!=null){
                val actual = stringResource(R.string.camera_proof_dimensions, frame.source.width, frame.source.height)
                Canvas(Modifier.fillMaxSize().semantics { stateDescription = actual }) {
                    // No Fit, Crop or graphicsLayer scaling inside this plane.
                    val dimensions = IntSize(image.width, image.height)
                    drawImage(
                        image = image,
                        srcOffset = IntOffset.Zero, srcSize = dimensions,
                        dstOffset = IntOffset((view.width - image.width) / 2, (view.height - image.height) / 2),
                        dstSize = dimensions, filterQuality = FilterQuality.None,
                    )
                }
                Text(
                    actual,
                    Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(SpStyle.ink.copy(.88f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp).clearAndSetSemantics { },
                    style = SpDesign.caption, color = SpStyle.primary,
                )
            } else {
                Text(
                    stringResource(if (reading) R.string.camera_proof_reading else R.string.camera_proof_unavailable),
                    Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = SpDesign.label, textAlign = TextAlign.Center, color = SpStyle.primary,
                )
            }
        }
    }
}

private class ContactSampleDelivery(val value:CameraPrintSample?)
