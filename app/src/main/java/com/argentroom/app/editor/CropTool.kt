/*
 * Argentroom for Android — the Crop tab. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Crop is one of the editor's tabs, like Looks, Edit and Masks: the top bar, the photo's place
 * and the bottom bar stay where they are, the crop frame is drawn on the photo itself
 * ([CropCanvas]) and the panel below holds the straighten ruler, the ratio buttons and
 * Rotate / Orientation / Reset ([CropPanelContent]). There is no Cancel or Done: the draft
 * ([CropDraft]) is written to the recipe when the user leaves the tab (another tab, Crop again,
 * Back, Export), which the editor's history records as ONE undo step, so Undo is the way back.
 * It replaced a full-screen overlay that drew a 92% black scrim over the whole editor.
 *
 * While the tab is open the preview is rendered WITHOUT the engine crop (EditorPreviewEffects),
 * so [CropCanvas] is handed the whole frame; the editor shows the canvas only once that
 * crop-free render is the one on screen.
 *
 * On commit the selected rectangle is translated into the engine's existing crop
 * parameters (io.crop / io.crop_center / io.crop_size). The mapping is derived
 * directly from the engine port (runtime/stages/crop_resize.cpp::crop_image):
 *
 *   center is (x, y), fractions of (W, H).
 *   size   is (x, y), fractions of the LONG side max(W, H).
 *
 * So for a normalized rectangle [left, top, right, bottom] (each 0..1 of W or H):
 *   center.x = (left + right) / 2          center.y = (top + bottom) / 2
 *   size.x   = (right - left) * W / maxDim size.y   = (bottom - top) * H / maxDim
 *
 * where maxDim = max(W, H). This reproduces, on the engine side,
 *   cn  = round(shape * center_yx);  sz = round(maxDim * size_yx)
 * i.e. exactly the user's selected pixel box. We snap center so the box stays
 * inside the image (the engine also clamps x0, but we keep the UI honest).
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.render.*
import com.argentroom.app.ui.*
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.silverphase.spControlId
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Aspect-ratio presets for the crop overlay. Fixed ratios are stored long:short and turned
 * portrait or landscape by the orientation toggle, so seven buttons cover what used to be
 * ten chips (#258 asked for 2:3; 4:5 and 9:16 are the social-feed and story frames).
 */
internal enum class CropAspect(val long: Int, val short: Int) {
    FREE(0, 0),
    ORIGINAL(0, 0), // resolved at runtime to the image aspect
    SQUARE(1, 1),
    R5_4(5, 4),
    R4_3(4, 3),
    R3_2(3, 2),
    R16_9(16, 9),
    // The panoramic film gates (upstream spektrafilm PR #38's film-format presets): the 24x65 mm
    // 35 mm panorama camera frame, and 6x17 roll film (56x168 mm).
    R65_24(65, 24),
    R3_1(3, 1);

    val isFixed: Boolean get() = long > 0

    /** W:H for this preset in the given orientation; null for Free / Original. */
    fun ratio(portrait: Boolean): Float? = when {
        !isFixed -> null
        portrait -> short.toFloat() / long
        else -> long.toFloat() / short
    }

    /** "4:5" in portrait, "5:4" in landscape (digits read the same in every locale). */
    fun label(portrait: Boolean): String =
        if (portrait) "$short:$long" else "$long:$short"
}


/** What leaving the Crop tab writes to the recipe: the engine crop fields and the straighten angle. */
internal data class CropCommit(
    val crop: Boolean,
    val center: Pair<Float, Float>,
    val size: Pair<Float, Float>,
    val straighten: Float,
)

/**
 * The Crop tab's in-progress edit over one crop-free preview of [imgW] x [imgH] pixels, seeded
 * from the recipe's committed crop. Nothing reaches the recipe until [commit]; [touched] says
 * whether the user changed anything, so leaving the tab untouched records no undo step (the
 * seed's float round trip would otherwise look like an edit).
 */
@Stable
internal class CropDraft(
    val imgW: Float,
    val imgH: Float,
    /** The committed crop this draft was seeded from (kept for the #139 probe). */
    val initialCrop: Boolean,
    val initialCenter: Pair<Float, Float>,
    val initialSize: Pair<Float, Float>,
    initialStraighten: Float,
) {
    val maxDim = max(imgW, imgH)
    val imageAspect = imgW / imgH

    /** The angle the preview is already rendered at; the canvas draws only the difference. */
    val renderedStraighten = clampStraighten(initialStraighten)

    /** The crop rectangle in NORMALIZED IMAGE COORDS: left/top/right/bottom in 0..1 of (W, H). */
    var rect by mutableStateOf(seedRect(initialCrop, initialCenter, initialSize))
        private set
    var straighten by mutableFloatStateOf(renderedStraighten)
        private set
    var aspect by mutableStateOf(CropAspect.FREE)
        private set

    /** Fixed ratios follow the photo's own orientation by default; the toggle flips them. */
    var portrait by mutableStateOf(imgH > imgW)
        private set
    var touched by mutableStateOf(false)
        private set

    /** The locked W:H of the picked ratio, or null for Free. */
    val lockedAspect: Float? get() = resolveAspect(aspect, portrait, imageAspect)

    /** True when the frame, the angle or the ratio differs from an uncropped, level photo. */
    val isReset: Boolean
        get() = rect == FULL_FRAME && straighten == 0f && aspect == CropAspect.FREE

    /**
     * Keep motion outside the draft until up. Cancellation (system back,
     * a resized window, a replaced preview) never commits a partial frame,
     * nor does it roll back the last successful gesture or its touched flag.
     */
    inner class Stroke(private val handle: Handle) {
        private val initial = rect
        private val constraint = lockedAspect
        private val angle = straighten
        var frame = initial
            private set

        fun move(dx: Float, dy: Float) {
            val next = applyDrag(frame, handle, dx, dy, constraint, imgW, imgH)
            if (visiblyDifferent(frame, next)) frame = next
        }

        fun finish() {
            // A different control could have changed the frame while this
            // gesture was active. It takes priority over a late pointer up.
            if (rect != initial || lockedAspect != constraint || straighten != angle) return
            if (!visiblyDifferent(initial, frame)) return
            rect = frame
            touched = true
        }
    }

    fun drag(handle: Handle, dx: Float, dy: Float) {
        Stroke(handle).apply { move(dx, dy); finish() }
    }

    fun step(step: CropStep): Boolean {
        rect = step.target(rect) ?: return false
        touched = true
        return true
    }

    fun straightenTo(degrees: Float) {
        if (degrees != straighten) {
            straighten = degrees
            touched = true
        }
    }

    fun pickAspect(a: CropAspect, p: Boolean = portrait) {
        aspect = a
        portrait = p
        resolveAspect(a, p, imageAspect)?.let { locked ->
            val next = largestCenteredAspect(rect, locked, imgW, imgH)
            if (next != rect) {
                rect = next
                touched = true
            }
        }
    }

    fun reset() {
        if (isReset) return
        rect = FULL_FRAME
        straighten = 0f
        aspect = CropAspect.FREE
        touched = true
    }

    /** The recipe values for this draft. A full-frame rectangle turns the crop off. */
    fun commit(): CropCommit {
        val r = rect
        val w = (r.right - r.left).coerceIn(0f, 1f)
        val h = (r.bottom - r.top).coerceIn(0f, 1f)
        val isFull = r.left <= 0.001f && r.top <= 0.001f && r.right >= 0.999f && r.bottom >= 0.999f
        if (isFull) return CropCommit(false, 0.5f to 0.5f, initialSize, straighten)
        val cx = (r.left + r.right) / 2f
        val cy = (r.top + r.bottom) / 2f
        // size in fractions of the LONG side (see file header).
        return CropCommit(true, cx to cy, (w * imgW / maxDim) to (h * imgH / maxDim), straighten)
    }

    private fun seedRect(crop: Boolean, center: Pair<Float, Float>, size: Pair<Float, Float>): Rect {
        if (!crop) return FULL_FRAME
        // Invert the engine mapping to recover the normalized rectangle.
        val halfW = (size.first * maxDim / imgW) / 2f
        val halfH = (size.second * maxDim / imgH) / 2f
        return Rect(
            left = (center.first - halfW).coerceIn(0f, 1f),
            top = (center.second - halfH).coerceIn(0f, 1f),
            right = (center.first + halfW).coerceIn(0f, 1f),
            bottom = (center.second + halfH).coerceIn(0f, 1f),
        )
    }

    companion object {
        val FULL_FRAME = Rect(0f, 0f, 1f, 1f)
    }
}

/**
 * The draft for [bitmap] (a crop-free preview) and the recipe's committed crop. A new draft is
 * seeded whenever the committed values or the frame size change: an Undo while the tab is open,
 * a 90-degree rotation (the editor commits the draft first, so nothing set is lost), a new photo. Bitmap identity is deliberately not a key, since every
 * re-render publishes a new bitmap of the same frame.
 */
@Composable
internal fun rememberCropDraft(
    bitmap: Bitmap,
    crop: Boolean,
    center: Pair<Float, Float>,
    size: Pair<Float, Float>,
    straighten: Float,
    /** Bumped by the editor to discard the pending draft (Undo of an uncommitted crop edit). */
    epoch: Int = 0,
): CropDraft {
    val w = bitmap.width
    val h = bitmap.height
    return remember(w, h, crop, center, size, straighten, epoch) {
        CropDraft(w.toFloat().coerceAtLeast(1f), h.toFloat().coerceAtLeast(1f), crop, center, size, straighten)
    }
}

/**
 * The photo with the crop frame on it, filling the editor's photo area. [bitmap] is the
 * crop-free preview at [CropDraft.renderedStraighten]; a straighten drag turns and zooms it to
 * cover the frame (the same largest same-aspect cut the decode makes) until the exact image
 * arrives with the re-render after the tab is left. [bottomInset] keeps it above the panel.
 */
@Composable
internal fun CropCanvas(
    bitmap: Bitmap,
    draft: CropDraft,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val image: ImageBitmap = rememberLeasedImage(bitmap) ?: return

    // Fixed #139 evidence is gated inside the bridge and is a no-op for normal app sessions. The
    // effect runs only after this draft has been seeded from the committed recipe.
    LaunchedEffect(draft) {
        editorProbe.publishCropDraftInitialized(
            bitmapWidth = bitmap.width,
            bitmapHeight = bitmap.height,
            initialCrop = draft.initialCrop,
            initialCenter = draft.initialCenter,
            initialSize = draft.initialSize,
            actualLeft = draft.rect.left,
            actualTop = draft.rect.top,
            actualRight = draft.rect.right,
            actualBottom = draft.rect.bottom,
        )
    }

    // Pixel size of the laid-out image (set by onSizeChanged on the image Box). Used to convert
    // drag pixels <-> normalized coords.
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // Read the in-motion rectangle only during drawing, not composition.
    var liveFrame by remember(draft, canvasSize) { mutableStateOf<Rect?>(null) }
    // The rule-of-thirds grid shows while a handle is held, as in every phone crop tool.
    var dragging by remember(draft, canvasSize) { mutableStateOf(false) }
    // Mouse/trackpad (DeX, ChromeOS, desktop windows): the handle under the cursor, so the
    // cursor shows what a drag from here will do, like any desktop crop tool.
    var hoverHandle by remember(draft, canvasSize) { mutableStateOf(Handle.NONE) }
    val canvasDesc = stringResource(R.string.tool_crop_canvas_desc)
    val resetLabel = stringResource(R.string.tool_crop_reset)
    val resources = LocalResources.current
    val pulse = rememberSpHaptics()

    Box(
        modifier
            .fillMaxSize()
            .padding(bottom = bottomInset)
            // #255: keep the rectangle's side edges, and so all four corners, out of the system
            // back-gesture zones, or a side or corner drag is taken by the system as Back.
            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal))
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .aspectRatio(draft.imageAspect)
                .fillMaxWidth()
                .onSizeChanged { canvasSize = it }
                .semantics {
                    contentDescription = canvasDesc
                    // Do not build formatted announcements or race a second
                    // action on every frame of a direct manipulation.
                    if (!dragging) {
                        val frame = draft.rect
                        stateDescription = resources.getString(
                            R.string.crop_step_frame, (frame.width * 100).roundToInt(),
                            (frame.height * 100).roundToInt(), (frame.center.x * 100).roundToInt(),
                            (frame.center.y * 100).roundToInt(),
                        )
                        customActions = buildList {
                            for (step in CropStep.entries) {
                                if (step.target(frame) == null) continue
                                add(CustomAccessibilityAction(resources.getString(step.label)) {
                                    draft.step(step).also { if (it) pulse.select() }
                                })
                            }
                            if (!draft.isReset) {
                                add(CustomAccessibilityAction(resetLabel) {
                                    draft.reset()
                                    pulse.select()
                                    true
                                })
                            }
                        }
                    }
                }
                .pointerInput(draft, canvasSize) {
                    val tol = 24.dp.toPx()
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pos = event.changes.firstOrNull()?.position ?: continue
                            hoverHandle = when (event.type) {
                                PointerEventType.Exit -> Handle.NONE
                                PointerEventType.Enter, PointerEventType.Move ->
                                    pickHandle(draft.rect, pos, canvasSize, tol)
                                else -> continue
                            }
                        }
                    }
                }
                .pointerHoverIcon(PointerIcon(cropCursorType(hoverHandle)))
                .pointerInput(draft, canvasSize, draft.rect, draft.lockedAspect, draft.straighten) {
                    // Resolve the handle at contact, not at the later position
                    // that crosses touch slop and may already be on another edge.
                    val tol = 24.dp.toPx()
                    var stroke: CropDraft.Stroke? = null
                    fun endGesture() {
                        stroke = null
                        liveFrame = null
                        dragging = false
                    }
                    try {
                        detectDragGestures(
                            orientationLock = null,
                            shouldAwaitTouchSlop = { true },
                            onDragStart = { down, _, _ ->
                                val handle = pickHandle(draft.rect, down.position, canvasSize, tol)
                                stroke = draft.Stroke(handle)
                                dragging = true
                            },
                            onDragEnd = { _ ->
                                stroke?.finish()
                                endGesture()
                            },
                            onDragCancel = { endGesture() },
                        ) { change, drag ->
                            change.consume()
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            stroke?.let {
                                it.move(drag.x / w, drag.y / h)
                                liveFrame = it.frame
                            }
                        }
                    } finally {
                        // Gesture cancellation callbacks are not guaranteed
                        // when this modifier itself is removed or replaced.
                        endGesture()
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                val delta = draft.straighten - draft.renderedStraighten
                if (delta == 0f) {
                    drawImageFit(image)
                } else {
                    val cover = (1.0 / straightenScale(bitmap.width, bitmap.height, delta)).toFloat()
                    val pivot = center
                    withTransform({
                        rotate(delta, pivot)
                        scale(cover, cover, pivot)
                    }) { drawImageFit(image) }
                }
                drawCropChrome(liveFrame ?: draft.rect, grid = dragging || delta != 0f, fineGrid = delta != 0f)
            }
        }
    }
}

/**
 * The Crop tab's panel body: the straighten ruler, the ratios as an M3 connected button group,
 * and Rotate / Orientation / Reset. Rectangle adjustments wait for a crop-free preview.
 * A quarter turn is a command on the retained photo/recipe, not on that preview bitmap.
 */
@Composable
internal fun ColumnScope.CropPanelContent(
    draft: CropDraft?,
    canRotate: Boolean = draft != null,
    onRotate: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (draft == null) {
        val loading = stringResource(R.string.editor_loading)
        Box(
            Modifier.fillMaxWidth().height(CROP_PANEL_LOADING_HEIGHT)
                .spControlId("ar_composition_preview_pending").semantics { contentDescription = loading },
            contentAlignment = Alignment.Center,
        ) { SpectraLoadingIndicator() }
    } else {
        StraightenRuler(
            degrees = draft.straighten,
            onChange = draft::straightenTo,
            tint = colors.onSurfaceVariant,
            needle = colors.primary,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 4.dp),
        )

        // --- aspect ratio: M3 connected button group (single select), theme colours ---
        val aspectGroupDesc = stringResource(R.string.tool_crop_aspect_group)
        val pulse = rememberSpHaptics()
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { contentDescription = aspectGroupDesc; selectableGroup() },
            horizontalArrangement = Arrangement.spacedBy(CONNECTED_GAP),
        ) {
            val entries = CropAspect.entries
            entries.forEachIndexed { i, a ->
                val label = when (a) {
                    CropAspect.FREE -> stringResource(R.string.tool_crop_aspect_free)
                    CropAspect.ORIGINAL -> stringResource(R.string.tool_crop_aspect_original)
                    else -> a.label(draft.portrait)
                }
                ConnectedToggle(
                    label = label,
                    selected = draft.aspect == a,
                    shape = connectedShape(i, entries.size),
                    onClick = {
                        if (draft.aspect != a) pulse.select()
                        draft.pickAspect(a)
                    },
                )
            }
        }
    }

    // --- Rotate / Orientation / Reset ---
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        // Reserve both orientation names up front so a quarter turn does
        // not move Reset. Never split a single long word into fragments
        // across neighbouring controls at large font scales.
        val labels = listOf(
            stringResource(R.string.editor_history_rotate),
            stringResource(R.string.tool_crop_orient_portrait),
            stringResource(R.string.tool_crop_orient_landscape),
            stringResource(R.string.editor_reset_short),
        )
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelMedium
        val room = constraints.maxWidth / 3 - with(LocalDensity.current) { 6.dp.roundToPx() }
        val stacked = labels.any { measurer.measure(it, style, softWrap = false).size.width > room }
        val actions: @Composable (Modifier) -> Unit = { slot ->
            CropToolButton(
                modifier = slot, stacked = stacked,
                label = stringResource(R.string.editor_history_rotate),
                controlId = "ar_composition_rotate",
                enabled = canRotate,
                description = stringResource(R.string.tool_crop_rotate),
                icon = SpectraIcons.Rotate,
                onClick = onRotate,
            )
            // Orientation flips every fixed ratio (4:5 <-> 5:4), so it only does something for a
            // non-square fixed ratio. It stays in place, disabled, so the row never reflows.
            val portrait = draft?.portrait == true
            val orientable = draft != null && draft.aspect.isFixed && draft.aspect != CropAspect.SQUARE
            CropToolButton(
                modifier = slot, stacked = stacked,
                label = stringResource(
                    if (portrait) R.string.tool_crop_orient_portrait else R.string.tool_crop_orient_landscape,
                ),
                description = stringResource(
                    when {
                        !orientable -> if (portrait) R.string.tool_crop_portrait else R.string.tool_crop_landscape
                        portrait -> R.string.crop_step_landscape
                        else -> R.string.crop_step_portrait
                    },
                ),
                enabled = orientable,
                onClick = { draft?.let { it.pickAspect(it.aspect, !portrait) } },
            ) { tint ->
                // A small frame drawn tall or wide: the orientation the ratios are in.
                Canvas(Modifier.size(if (portrait) 14.dp else 20.dp, if (portrait) 20.dp else 14.dp)) {
                    drawRoundRect(
                        color = tint,
                        cornerRadius = CornerRadius(2.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
            CropToolButton(
                modifier = slot, stacked = stacked,
                label = stringResource(R.string.editor_reset_short),
                description = stringResource(R.string.tool_crop_reset),
                icon = SpectraIcons.Reset,
                enabled = draft?.isReset == false,
                onClick = { draft?.reset() },
            )
        }
        if (stacked) {
            Column(Modifier.fillMaxWidth()) { actions(Modifier.fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxWidth()) { actions(Modifier.weight(1f)) }
        }
    }
}

/** Height the panel keeps while the crop-free preview renders, so it does not jump on arrival. */
private val CROP_PANEL_LOADING_HEIGHT = 116.dp

/** One labelled tonal icon button in the crop panel's bottom row. */
@Composable
private fun CropToolButton(
    modifier: Modifier,
    stacked: Boolean,
    label: String,
    description: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    controlId: String? = null,
    glyph: (@Composable (tint: Color) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val pulse = rememberSpHaptics()
    val tint = if (enabled) colors.onSecondaryContainer else colors.onSurface.copy(alpha = .38f)
    // Weight belongs on the direct row child, not TooltipBox's inner anchor.
    Box(modifier.padding(horizontal = 2.dp)) {
        TextTooltip(description) {
            val target = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .clickable(enabled = enabled, role = Role.Button) { pulse.select(); onClick() }
                .spControlId(controlId)
                .semantics { contentDescription = description }
                .padding(vertical = 4.dp)
            val disc: @Composable () -> Unit = {
                Surface(
                    modifier = Modifier.size(40.dp), shape = CircleShape,
                    color = if (enabled) colors.secondaryContainer else colors.onSurface.copy(alpha = .12f),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (icon != null) Icon(icon, contentDescription = null, tint = tint) else glyph?.invoke(tint)
                    }
                }
            }
            val caption: @Composable (Modifier) -> Unit = { textModifier ->
                Text(
                    label, modifier = textModifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) colors.onSurfaceVariant else tint,
                    textAlign = if (stacked) TextAlign.Start else TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (stacked) {
                Row(
                    target.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    disc()
                    caption(Modifier.weight(1f))
                }
            } else {
                Column(target, horizontalAlignment = Alignment.CenterHorizontally) {
                    disc()
                    caption(Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

internal enum class Handle(val xSign: Int, val ySign: Int) {
    NONE(0, 0), MOVE(0, 0),
    TL(-1, -1), TR(1, -1), BL(-1, 1), BR(1, 1),
    L(-1, 0), R(1, 0), T(0, -1), B(0, 1),
}

/** The platform mouse cursor (android.view.PointerIcon type) for hovering a crop [handle]. */
internal fun cropCursorType(handle: Handle): Int = when (handle) {
    Handle.TL, Handle.BR -> android.view.PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
    Handle.TR, Handle.BL -> android.view.PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW
    Handle.L, Handle.R -> android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
    Handle.T, Handle.B -> android.view.PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW
    Handle.MOVE -> android.view.PointerIcon.TYPE_GRAB
    Handle.NONE -> android.view.PointerIcon.TYPE_ARROW
}

/** Resolve an aspect preset to a concrete ratio (Original -> image aspect; Free -> null). */
private fun resolveAspect(a: CropAspect, portrait: Boolean, imageAspect: Float): Float? = when (a) {
    CropAspect.FREE -> null
    CropAspect.ORIGINAL -> imageAspect
    else -> a.ratio(portrait)
}

/** Hit the actual edge nearest the first touch. Keep a central movement
 * lane on narrow frames, with the full allowance outside each edge. */
internal fun pickHandle(rect: Rect, pos: Offset, canvas: IntSize, tol: Float): Handle {
    if (canvas.width <= 0 || canvas.height <= 0) return Handle.MOVE
    val l = rect.left * canvas.width
    val r = rect.right * canvas.width
    val t = rect.top * canvas.height
    val b = rect.bottom * canvas.height
    if (pos.x !in l - tol..r + tol || pos.y !in t - tol..b + tol) return Handle.MOVE

    fun side(p: Float, lo: Float, hi: Float): Int {
        val inside = minOf(tol, (hi - lo) / 3f)
        return when {
            p <= lo + inside -> -1
            p >= hi - inside -> 1
            else -> 0
        }
    }
    val x = side(pos.x, l, r)
    val y = side(pos.y, t, b)
    return Handle.entries.first { it != Handle.NONE && it.xSign == x && it.ySign == y }
}

internal const val MIN_CROP_SPAN = .05f

private fun applyDrag(
    rect: Rect,
    handle: Handle,
    dx: Float,
    dy: Float,
    lockedAspect: Float?,
    imgW: Float,
    imgH: Float,
): Rect {
    if (!dx.isFinite() || !dy.isFinite() || handle == Handle.NONE) return rect
    if (handle == Handle.MOVE) {
        return rect.translate(
            dx.coerceIn(-rect.left, 1f - rect.right),
            dy.coerceIn(-rect.top, 1f - rect.bottom),
        )
    }
    val x = handle.xSign
    val y = handle.ySign
    if ((x == 0 || dx == 0f) && (y == 0 || dy == 0f)) return rect
    val requested = Rect(
        if (x < 0) rect.left + dx else rect.left,
        if (y < 0) rect.top + dy else rect.top,
        if (x > 0) rect.right + dx else rect.right,
        if (y > 0) rect.bottom + dy else rect.bottom,
    )
    if (lockedAspect != null) return constrainToAspect(requested, lockedAspect, imgW, imgH, handle)

    // The stored crop is relative to the long side. A valid crop may
    // span less than 5% after rotation. Never force it larger on touch,
    // and never pass an inverted interval to coerceIn near a corner.
    val minW = minOf(MIN_CROP_SPAN, rect.width)
    val minH = minOf(MIN_CROP_SPAN, rect.height)
    return Rect(
        if (x < 0) requested.left.coerceIn(0f, max(rect.left, rect.right - minW)) else rect.left,
        if (y < 0) requested.top.coerceIn(0f, max(rect.top, rect.bottom - minH)) else rect.top,
        if (x > 0) requested.right.coerceIn(minOf(rect.right, rect.left + minW), 1f) else rect.right,
        if (y > 0) requested.bottom.coerceIn(minOf(rect.bottom, rect.top + minH), 1f) else rect.bottom,
    )
}

/**
 * A side follows its own axis and keeps the opposite midpoint in place.
 * For a corner, project the proposed diagonal onto the locked ratio in
 * IMAGE PIXELS (not fractions of differently sized axes). The opposite
 * corner stays fixed, even if the finger crosses it or leaves the photo.
 */
internal fun constrainToAspect(
    rect: Rect,
    aspect: Float,
    imgW: Float,
    imgH: Float,
    anchor: Handle = Handle.BR,
): Rect {
    val x = anchor.xSign
    val y = anchor.ySign
    if (x == 0 && y == 0) return rect
    val pivotX = when (x) { -1 -> rect.right; 1 -> rect.left; else -> rect.center.x }
    val pivotY = when (y) { -1 -> rect.bottom; 1 -> rect.top; else -> rect.center.y }
    fun room(p: Float, sign: Int) = when (sign) {
        -1 -> p
        1 -> 1f - p
        else -> 2f * minOf(p, 1f - p)
    }

    // Solve for a single span, then clamp it once. Clamping both axes
    // independently silently broke panoramic ratios near the minimum.
    val slope = aspect.toDouble() * imgH / imgW
    val wantedH = when {
        x == 0 -> rect.height.toDouble()
        y == 0 -> rect.width / slope
        else -> (rect.width.toDouble() * imgW * aspect + rect.height.toDouble() * imgH) /
            ((1.0 + aspect.toDouble() * aspect) * imgH)
    }
    val maxH = minOf(room(pivotX, x) / slope, room(pivotY, y).toDouble())
    val minH = minOf(maxH, max(MIN_CROP_SPAN.toDouble(), MIN_CROP_SPAN / slope))
    val height = wantedH.coerceIn(minH, maxH)
    val h = height.toFloat()
    val w = (height * slope).toFloat()
    return Rect(
        (pivotX - if (x < 0) w else if (x == 0) w * .5f else 0f).coerceAtLeast(0f),
        (pivotY - if (y < 0) h else if (y == 0) h * .5f else 0f).coerceAtLeast(0f),
        (pivotX + if (x > 0) w else if (x == 0) w * .5f else 0f).coerceAtMost(1f),
        (pivotY + if (y > 0) h else if (y == 0) h * .5f else 0f).coerceAtMost(1f),
    )
}

/**
 * Picking a ratio chip: the LARGEST box of [aspect] that fits the image, centred on the
 * current box's centre and shifted only as far as needed to stay inside the image.
 *
 * Chips used to go through [constrainToAspect], which keeps the top-left corner and starts
 * from the current box, so the box stuck to the top-left and every ratio shrank from the
 * last one (1:1 after 3:4 was not the largest square). Handle drags still use
 * [constrainToAspect], where keeping the opposite corner is the point.
 */
internal fun largestCenteredAspect(rect: Rect, aspect: Float, imgW: Float, imgH: Float): Rect {
    var nw = 1f
    var nh = (imgW / aspect) / imgH
    if (nh > 1f) {
        nh = 1f
        nw = ((imgH * aspect) / imgW).coerceAtMost(1f)
    }
    val cx = (rect.left + rect.right) / 2f
    val cy = (rect.top + rect.bottom) / 2f
    val l = (cx - nw / 2f).coerceIn(0f, 1f - nw)
    val t = (cy - nh / 2f).coerceIn(0f, 1f - nh)
    return Rect(l, t, l + nw, t + nh)
}

/** Draw the ImageBitmap to fill the whole DrawScope (the Box already has the aspect). */
private fun DrawScope.drawImageFit(image: ImageBitmap) {
    drawImage(
        image = image,
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
        dstOffset = IntOffset(0, 0),
    )
}

/** Dim outside the crop, draw the rule-of-thirds grid (while [grid]), the border and corner handles. */
private fun DrawScope.drawCropChrome(rect: Rect, grid: Boolean, fineGrid: Boolean = false) {
    val w = size.width; val h = size.height
    val l = rect.left * w; val t = rect.top * h
    val r = rect.right * w; val b = rect.bottom * h
    val scrim = SpektraBrand.scrim.copy(alpha = 0.55f)
    // Dim the four exterior bands.
    drawRect(scrim, topLeft = Offset(0f, 0f), size = Size(w, t))
    drawRect(scrim, topLeft = Offset(0f, b), size = Size(w, h - b))
    drawRect(scrim, topLeft = Offset(0f, t), size = Size(l, b - t))
    drawRect(scrim, topLeft = Offset(r, t), size = Size(w - r, b - t))
    // Rule-of-thirds grid.
    val gridColor = SpektraBrand.onCanvas.copy(alpha = 0.45f)
    val cw = (r - l); val ch = (b - t)
    // While straightening, a finer grid to line horizons and verticals up against.
    if (fineGrid) {
        val fine = SpektraBrand.onCanvas.copy(alpha = 0.22f)
        for (i in 1 until 9) {
            if (i % 3 == 0) continue
            val gx = l + cw * i / 9f
            drawLine(fine, Offset(gx, t), Offset(gx, b), strokeWidth = 1f)
            val gy = t + ch * i / 9f
            drawLine(fine, Offset(l, gy), Offset(r, gy), strokeWidth = 1f)
        }
    }
    if (grid) for (i in 1..2) {
        val gx = l + cw * i / 3f
        drawLine(gridColor, Offset(gx, t), Offset(gx, b), strokeWidth = 1.5f)
        val gy = t + ch * i / 3f
        drawLine(gridColor, Offset(l, gy), Offset(r, gy), strokeWidth = 1.5f)
    }
    // Border.
    drawRect(
        SpektraBrand.onCanvas, topLeft = Offset(l, t), size = Size(cw, ch),
        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f),
    )
    // Corner handles (short L brackets).
    val hc = SpektraBrand.onCanvas; val len = 26f; val sw = 5f
    fun corner(cx: Float, cy: Float, sx: Int, sy: Int) {
        drawLine(hc, Offset(cx, cy), Offset(cx + len * sx, cy), strokeWidth = sw)
        drawLine(hc, Offset(cx, cy), Offset(cx, cy + len * sy), strokeWidth = sw)
    }
    corner(l, t, 1, 1); corner(r, t, -1, 1); corner(l, b, 1, -1); corner(r, b, -1, -1)
}

/**
 * The Crop tab's panel in the editor's own panel style: the floating bottom panel on compact and
 * medium windows (surfaceContainer, 28dp top corners, as AdjustmentPanel), or the docked side
 * pane at [sideWidth] on expanded ones (surfaceContainerLow, as SidePanel).
 */
@Composable
internal fun CropPanel(
    modifier: Modifier = Modifier,
    sideWidth: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val title = stringResource(R.string.tool_crop_title)
    val panelTitle = stringResource(R.string.editor_panel_title, title)
    val colors = MaterialTheme.colorScheme
    if (sideWidth == null) {
        Surface(
            color = colors.surfaceContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            modifier = modifier.fillMaxWidth().semantics { paneTitle = panelTitle },
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 12.dp)) { content() }
        }
    } else {
        Surface(
            color = colors.surfaceContainerLow,
            modifier = modifier.width(sideWidth).fillMaxHeight().semantics { paneTitle = panelTitle },
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
                        .semantics { heading() },
                )
                content()
            }
        }
    }
}
