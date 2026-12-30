/*
 * Argentroom for Android -- contact proof for the export frame. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.export.scaleBitmapToLongEdge
import com.argentroom.app.look.*
import com.argentroom.app.rememberAppDispatchers
import com.argentroom.app.render.acquirePreviewLease
import com.argentroom.app.render.rememberLeasedImage
import com.argentroom.app.render.rememberOwnedPreviewBitmap
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.rememberSpHaptics

private const val STYLE_THUMB_EDGE = 160

/** Settings and the library batch picker have no single source photo. The labelled
 * CC0 plate is only a contact proof: no gallery permission, EXIF, engine or output
 * file. Never use it to stand in for a missing photo in the single-image editor. */
@Composable
internal fun SampleFrameControls(spec: FrameSpec, onChange: ((FrameSpec) -> Unit)?) {
    val resources = LocalResources.current
    val dispatchers = rememberAppDispatchers()
    val plate=rememberOwnedPreviewBitmap(resources,dispatchers.default){
        try{
            BitmapFactory.decodeResource(resources,R.drawable.guide_harbour_800t,BitmapFactory.Options().apply{
                inScaled=false
                inSampleSize=2
            })
        }catch(_:RuntimeException){null}catch(_:OutOfMemoryError){null}
    }
    // The sample has no metadata. Never invent shooting or location data.
    val caption = FrameCaptions.text(spec.captionLook, emptyMap(), "Fujifilm Velvia 50")
    val framed = rememberFramedPreview(plate, spec, 272, caption)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Reserve the space before decoding to avoid moving the controls under a finger.
            Box(Modifier.fillMaxWidth().height(136.dp), contentAlignment = Alignment.Center) {
                val shown = (if (spec.isNone) plate else framed)?.let { rememberLeasedImage(it) }
                if (shown != null) Image(
                    bitmap = shown,
                    contentDescription = stringResource(R.string.tool_export_border_preview_cd,
                        stringResource(spec.style.labelRes)),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                text = stringResource(R.string.settings_frame_sample),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (onChange != null) {
        Spacer(Modifier.height(12.dp))
        FrameControls(spec, onChange, preview = plate, frameless = false)
    }
}

/** Resize once per preview, not once per frame style, colour or finger movement.
 * Never let an editor-owned (possibly retired) bitmap escape the read lease.
 * The small immutable copies live as long as their readers and any pending draw. */
internal fun frameProofSource(preview: Bitmap): Bitmap? = acquirePreviewLease(preview)?.use { lease ->
    try {
        val source = lease.value
        detachFrameProofBitmap(source,scaleBitmapToLongEdge(source,STYLE_THUMB_EDGE))
    } catch (_: RuntimeException) {
        null // A missing thumbnail must not make style selection inaccessible.
    } catch (_: OutOfMemoryError) { null }
}

/** The scaler may return the leased input itself, an independently owned
 * ARGB bitmap, or a temporary non-ARGB allocation needing a second copy. */
internal fun detachFrameProofBitmap(source:Bitmap,small:Bitmap):Bitmap?{
    if(small!==source&&small.config==Bitmap.Config.ARGB_8888)return small
    return try{small.copy(Bitmap.Config.ARGB_8888,false)}
    finally{if(small!==source)small.recycle()}
}

@Composable
private fun rememberFrameProofSource(preview:Bitmap?):Bitmap?{
    val worker=rememberAppDispatchers().default
    return rememberOwnedPreviewBitmap(preview,worker){preview?.let(::frameProofSource)}
}

@Composable
internal fun FrameStyleRow(spec: FrameSpec, preview: Bitmap?, onSelect: (FilmBorder) -> Unit) {
    val source = rememberFrameProofSource(preview)
    val pulse = rememberSpHaptics()
    val reduce = LocalSpReduceMotion.current
    val current = FilmBorder.entries.indexOf(spec.style)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = current)
    val width = (76f * LocalDensity.current.fontScale.coerceIn(1f, 1.55f)).dp
    LaunchedEffect(current, width, reduce) {
        val layout = state.layoutInfo
        val tile = layout.visibleItemsInfo.firstOrNull { it.index == current }
        if (tile == null || tile.offset < layout.viewportStartOffset ||
            tile.offset + tile.size > layout.viewportEndOffset
        ) {
            if (reduce || tile == null) state.scrollToItem(current) else state.animateScrollToItem(current)
        }
    }
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(), state = state,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(FilmBorder.entries, key = { it.name }) { style ->
            // Keep the contact strip on the native aspect; the main proof shows the full crop.
            val thumbSpec = FrameSpec(style, spec.look.copy(aspect = FrameAspect.ORIGINAL))
            val thumb = if (thumbSpec.isNone) source else rememberFramedPreview(source, thumbSpec, STYLE_THUMB_EDGE)
            val selected = style == spec.style
            val scale = animateFloatAsState(
                targetValue = if (selected) 1f else .93f,
                animationSpec = if (reduce) SpMotion.snap() else SpMotion.easeOut(165),
                label = "frame-proof",
            )
            Column(
                Modifier.width(width).clip(RoundedCornerShape(12.dp))
                    .selectable(selected, role = Role.RadioButton) {
                        if (!selected) {
                            pulse.select()
                            onSelect(style)
                        }
                    }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier.size(68.dp),
                ) {
                    val shown=thumb?.let{rememberLeasedImage(it)}
                    if (shown != null) Image(
                        bitmap = shown,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.padding(4.dp).graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                        },
                    )
                }
                Text(
                    stringResource(style.labelRes), style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
