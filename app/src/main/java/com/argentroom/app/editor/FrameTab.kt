/*
 * Argentroom for Android -- the Frame tab. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Controls for the export frame (style, width, colour, aspect) and the framed copy of the
 * preview the editor shows while the tab is open. The same controls sit in the export sheet,
 * so a library export can set a frame too. Post-engine and UI-only, like the border itself:
 * no engine param, no parity impact. Every framed image here is painted by
 * [FilmBorderRenderer], the code the export uses, so what the tab shows is what the file gets.
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.ui.*
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.key
import com.argentroom.app.silverphase.rememberSpHaptics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Long edge of the framed copy the editor shows while the Frame tab is open. */
private const val FRAMED_PREVIEW_EDGE = 1600

/**
 * A copy of [preview] scaled to [edge] with [spec] painted around it, or null for no frame or
 * an unusable preview. Off the main thread: the scale and the border paint are per-pixel passes.
 */
internal fun framedThumbnail(preview: Bitmap?, spec: FrameSpec, edge: Int, caption: String? = null): Bitmap? {
    if (preview == null || preview.isRecycled || spec.isNone) return null
    return runCatching {
        val small = scaleBitmapToLongEdge(preview, edge)
        try {
            val layout = FilmBorderGeometry.layout(spec, small.width, small.height, caption = caption)
                ?: return@runCatching null
            FilmBorderRenderer.render(small, layout)
        } finally {
            if (small !== preview) small.recycle()
        }
    }.getOrNull()
}

/** Same-photo drags retain the last real framed image until a new one
 * arrives. Each generated bitmap is exclusively owned here; all composed
 * readers take the existing preview lease before it can be retired. */
@Composable
internal fun rememberFramedPreview(preview: Bitmap?, spec: FrameSpec, edge: Int, caption: String? = null): Bitmap? =
    rememberOwnedFramedPreview(preview,spec,edge,caption,rememberAppDispatchers().default)

@Composable
internal fun rememberOwnedFramedPreview(
    preview:Bitmap?,spec:FrameSpec,edge:Int,caption:String?,worker:CoroutineDispatcher,
):Bitmap? {
    // A retiring photo or changed frame style/EXIF caption is a different
    // proof. Only a width/color/custom-caption drag can retain its image.
    val owner=remember(preview,edge,spec.style,
        if(spec.captionLook.caption==CaptionKind.CUSTOM)CaptionKind.CUSTOM else caption){
        FramedPreviewOwner()
    }
    DisposableEffect(owner){onDispose{owner.close()}}
    LaunchedEffect(preview,spec,edge,caption,worker,owner){
        val next=computeFramedPreviewBitmap(preview,spec,edge,caption,worker,::framedThumbnail)
        // The resource already belongs to this UI turn. No suspension between
        // accepting it and the owner's deterministic retirement of its old one.
        if(isActive)owner.replace(next)else next?.let(::retirePreviewBitmap)
    }
    return owner.image
}

private class FramedPreviewOwner {
    var image by mutableStateOf<Bitmap?>(null)
        private set
    private var closed=false
    fun replace(next:Bitmap?){
        if(closed){next?.let(::retirePreviewBitmap);return}
        val previous=image
        if(previous===next)return
        image=next
        previous?.let(::retirePreviewBitmap)
    }
    fun close(){
        if(closed)return
        closed=true
        val previous=image
        image=null
        previous?.let(::retirePreviewBitmap)
    }
}

private class FramedPreviewResult(val bitmap:Bitmap?)

internal suspend fun computeFramedPreviewBitmap(
    preview:Bitmap?,spec:FrameSpec,edge:Int,caption:String?,worker:CoroutineDispatcher,
    render:(Bitmap,FrameSpec,Int,String?)->Bitmap?,
):Bitmap? {
    if(preview==null||spec.isNone)return null
    val lease=acquirePreviewLease(preview)?:return null
    return lease.use{held->
        withOwnedContext(worker,dispose={result:FramedPreviewResult->
            result.bitmap?.takeUnless{it.isRecycled}?.recycle()
        }){
            val result=render(held.value,spec,edge,caption)
            check(result!==held.value){"Framed preview must own its render"}
            FramedPreviewResult(result)
        }.bitmap
    }
}

/**
 * The caption [look] gives the photo at [sourceUri] with [filmProfile], worded as the export
 * will word it. The EXIF is read off the main thread, once per photo, and only for a caption
 * that needs it.
 */
@Composable
internal fun rememberFrameCaption(look: FrameLook, sourceUri: Uri?, filmProfile: String): String? {
    val context = LocalContext.current
    val dispatchers = rememberAppDispatchers()
    val needsExif = look.caption == CaptionKind.SHOT_INFO || look.caption == CaptionKind.DATE
    // produceState keys restart its producer, not its cached value. Never flash another
    // photo's metadata while a slow content provider opens the current source.
    val tags by key(sourceUri, needsExif) {
        produceState(emptyMap<String, String>()) {
            if (sourceUri != null && needsExif) {
                value = withContext(dispatchers.io) { readSourceExif(context.applicationContext, sourceUri).tags }
            }
        }
    }
    val stock = remember(context, filmProfile, look.caption) {
        if (look.caption == CaptionKind.FILM_STOCK) StockCatalog.displayName(context, filmProfile) else null
    }
    return FrameCaptions.text(look, tags, stock)
}

/** The editor canvas while the Frame tab is open: the preview with its frame, fitted. */
@Composable
internal fun FramedPreviewCanvas(preview: Bitmap, spec: FrameSpec, bottomInset: Dp, caption: String? = null) {
    val framed = rememberFramedPreview(preview, spec, FRAMED_PREVIEW_EDGE, caption)
    // Both the framed result and a bare editor preview are drawn under
    // a read lease across source, crop, style and width changes.
    val shown = framed?.let{rememberLeasedImage(it)} ?: rememberLeasedImage(preview)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomInset + 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (shown != null) Image(
            bitmap = shown,
            contentDescription = stringResource(R.string.frame_preview_cd),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * The frame controls: style, then width and colour where the style takes them, then aspect,
 * then the caption (paper styles) or the edge markings (strips).
 * [frameless] is true for formats that export the bare photo; the controls stay editable
 * (the choice is kept for the next JPEG/PNG export) under a note saying so. [caption] is the
 * caption as worded for the photo on screen, when there is one photo to word it for
 * ([captionKnown]); it lets the controls say when the photo has nothing to caption with.
 */
@Composable
internal fun FrameControls(
    spec: FrameSpec,
    onChange: (FrameSpec) -> Unit,
    preview: Bitmap?,
    frameless: Boolean,
    modifier: Modifier = Modifier,
    caption: String? = null,
    captionKnown: Boolean = false,
    /** The photo's own film edge (camera.filmEdge.active) is on: it outranks this frame (C05). */
    engineFilmEdge: Boolean = false,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (engineFilmEdge) FrameNote(stringResource(R.string.frame_rebate_note))
        else if (frameless) FrameNote(stringResource(R.string.frame_export_note))
        FrameHeading(stringResource(R.string.frame_style))
        FrameStyleRow(spec, preview, onSelect = { onChange(spec.copy(style = it)) })
        val style = spec.style
        if (style.takesWidth) {
            val defaultPercent = FilmBorderGeometry.defaultWidth(style) * 100f
            val range = FrameLook.WIDTH_RANGE
            EnhancedSlider(
                label = stringResource(R.string.frame_width),
                value = (spec.look.width ?: FilmBorderGeometry.defaultWidth(style)) * 100f,
                range = range.start * 100f..range.endInclusive * 100f,
                step = 0.5f,
                decimals = 1,
                default = defaultPercent,
                onValueChange = { pct ->
                    // Back at the style's own width: store null, so the look stays "default".
                    val w = if (kotlin.math.abs(pct - defaultPercent) < 0.01f) null else pct / 100f
                    onChange(spec.copy(look = spec.look.copy(width = w)))
                },
            )
        }
        if (style != FilmBorder.CAMERA_PROOF && (style.takesColor || spec.look.aspect != FrameAspect.ORIGINAL)) {
            FrameHeading(stringResource(R.string.frame_color))
            if (!style.takesColor) FrameNote(stringResource(R.string.frame_strip_color_note))
            FrameColorRow(spec.look.color, onSelect = { onChange(spec.copy(look = spec.look.copy(color = it))) })
        }
        FrameHeading(stringResource(R.string.frame_aspect))
        val aspects = FrameAspect.entries
        SubTabRow(
            tabs = aspects.map { stringResource(it.labelRes) },
            selected = aspects.indexOf(spec.look.aspect),
            onSelect = { onChange(spec.copy(look = spec.look.copy(aspect = aspects[it]))) },
        )
        FrameNote(stringResource(R.string.frame_aspect_note))
        when {
            style == FilmBorder.CAMERA_PROOF -> {
                FrameNote(stringResource(R.string.frame_camera_proof_note))
                if (captionKnown && caption == null) FrameNote(stringResource(R.string.frame_caption_missing))
            }
            style.isStrip -> EdgeMarkingControls(spec, onChange)
            else -> CaptionControls(spec, onChange, caption, captionKnown)
        }
    }
}

/** What the caption says, its text when custom, and its typeface. */
@Composable
private fun CaptionControls(spec: FrameSpec, onChange: (FrameSpec) -> Unit, caption: String?, captionKnown: Boolean) {
    val look = spec.look
    fun update(l: FrameLook) = onChange(spec.copy(look = l))
    FrameHeading(stringResource(R.string.frame_caption))
    val kinds = CaptionKind.entries
    FrameChipRow(
        labels = kinds.map { stringResource(it.labelRes) },
        selected = kinds.indexOf(look.caption),
        onSelect = { update(look.copy(caption = kinds[it])) },
    )
    if (look.caption == CaptionKind.CUSTOM) {
        OutlinedTextField(
            value = look.captionText,
            onValueChange = { update(look.copy(captionText = FrameLook.draftCaption(it))) },
            label = { Text(stringResource(R.string.frame_caption_text)) },
            singleLine = true,
            supportingText = { Text("${look.captionText.length} / ${FrameLook.CAPTION_MAX}") },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (look.hasCaption) {
        if (captionKnown && caption == null && look.caption != CaptionKind.CUSTOM) {
            FrameNote(stringResource(R.string.frame_caption_missing))
        }
        val fonts = CaptionFont.entries
        SubTabRow(
            tabs = fonts.map { stringResource(it.labelRes) },
            selected = fonts.indexOf(look.captionFont),
            onSelect = { update(look.copy(captionFont = fonts[it])) },
        )
    }
}

/** Whether the strip carries edge text, its label, and a fixed frame number. */
@Composable
private fun EdgeMarkingControls(spec: FrameSpec, onChange: (FrameSpec) -> Unit) {
    val look = spec.look
    fun update(l: FrameLook) = onChange(spec.copy(look = l))
    FrameHeading(stringResource(R.string.frame_markings))
    SwitchRow(
        label = stringResource(R.string.frame_markings_show),
        checked = look.edgeMarkings,
        onCheckedChange = { update(look.copy(edgeMarkings = it)) },
    )
    if (!look.edgeMarkings) return
    OutlinedTextField(
        value = look.edgeLabel,
        // Trailing spaces stay while typing (the next word follows); the layout trims them.
        onValueChange = { raw ->
            update(look.copy(edgeLabel = FrameLook.draftEdgeLabel(raw)))
        },
        label = { Text(stringResource(R.string.frame_markings_label)) },
        placeholder = { Text(FilmBorderGeometry.EDGE_LABEL) },
        supportingText = {
            Text(stringResource(R.string.frame_markings_hint, look.edgeLabel.length, FrameLook.EDGE_LABEL_MAX))
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    EnhancedSlider(
        label = stringResource(R.string.frame_number),
        value = (look.frameNumber ?: 0).toFloat(),
        range = 0f..FrameLook.FRAME_NUMBER_RANGE.last.toFloat(),
        step = 1f,
        decimals = 0,
        default = 0f,
        onValueChange = { v ->
            val n = v.roundToInt()
            update(look.copy(frameNumber = n.takeIf { it in FrameLook.FRAME_NUMBER_RANGE }))
        },
    )
    FrameNote(stringResource(R.string.frame_number_note))
}

/** A one-of-N row of text chips that scrolls sideways when the labels run long. */
@Composable
private fun FrameChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val pulse = rememberSpHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { i, label ->
            val isSelected = i == selected
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .selectable(selected = isSelected, role = Role.RadioButton) {
                        if (!isSelected) {
                            pulse.select()
                            onSelect(i)
                        }
                    }.heightIn(min = 48.dp),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    modifier = Modifier.wrapContentHeight().padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun FrameHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun FrameNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Colour swatches; "Style default" and "From photo" are text chips beside them. */
@Composable
private fun FrameColorRow(selected: FrameColor, onSelect: (FrameColor) -> Unit) {
    val pulse = rememberSpHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FrameColor.entries.forEach { color ->
            val isSelected = color == selected
            val label = stringResource(color.labelRes)
            val ring = if (isSelected) {
                BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
            } else {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            }
            val choose = {
                if (!isSelected) {
                    pulse.select()
                    onSelect(color)
                }
            }
            val argb = color.argb
            if (argb != null) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = choose)
                        .semantics { contentDescription = label }
                        .padding(4.dp)
                        .border(ring, CircleShape)
                        .padding(if (isSelected) 5.dp else 0.dp)
                        .clip(CircleShape)
                        .background(Color(argb)),
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = choose)
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.wrapContentHeight().padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
