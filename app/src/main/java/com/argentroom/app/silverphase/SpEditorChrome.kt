/*
 * Silverphase Android port — phone editor chrome and layout. GPLv3.
 * DESIGN.md "普通 iPhone 编辑布局" + compactWorkspace (SilverphaseApp.swift:586-660) +
 * CompactPhoneEditor.swift:
 *  - top: library, adaptive undo/redo/compare shortcuts and the export/menu capsule;
 *    every shortcut is also available in the menu on a compact display;
 *  - status overlay under the toolbar, 16dp from the left and 12dp below it: file name,
 *    original pixel size, preview/original/processing state;
 *  - the photo is fitted to the work area remaining above a panel (never cropped);
 *  - seven fixed process stages in a floating bottom control; the floating panel above them;
 *  - press-and-hold ~250ms on the photo (moving < 8dp) shows the original until release.
 *
 * Motion: the panel grows out of the tab that opened it and folds back into the selected tab
 * (SpMorph, .smooth(0.28)); the material browser grows out of the 当前胶片/当前相纸 card; the
 * Android tools drawer and every menu grow out of the menu button. Swipe-down and predictive
 * back drive the fold directly and hand their release velocity to the spring.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.diagnostics.Diag

import com.argentroom.app.ui.StudioMenuAnchor
import com.argentroom.app.ui.LiquidToolbarRow
import com.argentroom.app.ui.LiquidToolbar
import com.argentroom.app.ui.LocalStudioChrome
import androidx.compose.ui.text.rememberTextMeasurer
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.settings.HelpSpot
import com.argentroom.app.settings.LocalQuickHelp
import com.argentroom.app.settings.helpSpot
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.VisibilityThreshold
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import com.argentroom.app.ui.MaterialSymbols
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.togetherWith
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keep all three islands on the safe side of the cutout and all hit boxes at least 48dp. */
@Composable
internal fun SpEditorTopBar(
    onBack: () -> Unit,
    exportVisible: Boolean,
    exportEnabled: Boolean,
    onExport: () -> Unit,
    onMenu: (SpOrigin) -> Unit,
    onMenuOrigin: (SpOrigin) -> Unit,
    onExportOrigin: (SpOrigin) -> Unit,
    modifier: Modifier = Modifier,
    actions: SpQuickActions? = null,
    backTitleRes:Int=R.string.sp_back_to_library,
    below: (@Composable (EditorWorkspace?) -> Unit)? = null,
) {
    var menuOrigin by remember { mutableStateOf<SpOrigin?>(null) }
    val help = LocalQuickHelp.current
    BoxWithConstraints(
        modifier.fillMaxWidth()
            .windowInsetsPadding(SpTopInsets.union(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)))
            .padding(top = SpTopBreathing),
    ) {
        val area = maxWidth - SpDesign.gutter * 2
        val fixed = if (exportVisible) 3 else 2
        val free = ((area - 8.dp) / SpDesign.hitSize).toInt() - fixed
        // Undo, redo and compare never lose a slot. Give the active desk a
        // readable pill when it fits; otherwise share the metadata row below.
        val workspace = LocalEditorWorkspace.current
        val quick = if (actions != null) 3 else 0
        val deskWidth = (area - SpDesign.hitSize * (fixed + quick) - 16.dp)
            .coerceIn(SpDesign.hitSize, 136.dp)
        // Preserve the six editing actions. Prefer an explicit two-way control on
        // the caption line to an ambiguous icon squeezed into the top bar.
        val desk = workspace?.takeIf {
            free > quick && (deskWidth >= 96.dp || below == null || maxHeight < 360.dp)
        }
        val slots = free - if (desk != null) 1 else 0
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().height(SpDesign.hitSize + 8.dp).padding(horizontal = SpDesign.gutter),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidToolbar(fallbackSurface = Modifier.spChromeSurface(shape = CircleShape)) {
                    SpChromeButton(
                        spS(backTitleRes), SpGlyph.BACK,
                        modifier = Modifier.helpSpot(help, HelpSpot.LIBRARY), onClick = onBack,
                    )
                }
                if (desk != null) {
                    Spacer(Modifier.width(6.dp))
                    DeskSwitch(desk, width = deskWidth)
                }
                Spacer(Modifier.weight(1f))
                if (actions != null && slots > 0) {
                    SpQuickActionStrip(actions, slots)
                    Spacer(Modifier.weight(1f))
                }
                LiquidToolbarRow(fallbackSurface = Modifier.spChromeSurface(shape = RoundedCornerShape(24.dp))) {
                    if (exportVisible) SpChromeButton(
                        spS(R.string.sp_export), SpGlyph.EXPORT,
                        modifier = Modifier.spOriginOf(onExportOrigin).helpSpot(help, HelpSpot.EXPORT)
                            .spControlId("ar_editor_export"),
                        enabled = exportEnabled, onClick = onExport,
                    )
                    val menu = LocalSpOverlay.current?.morph
                    StudioMenuAnchor(progress = {
                        if (menu != null && menu.origin == menuOrigin) menu.progress.value else 0f
                    }) {
                        SpChromeButton(
                            spS(R.string.sp_menu), SpGlyph.MENU,
                            modifier = Modifier.spOriginOf({ menuOrigin = it; onMenuOrigin(it) }),
                        ) { menuOrigin?.let(onMenu) }
                    }
                }
            }
            below?.invoke(if (desk == null && area >= 180.dp) workspace else null)
        }
    }
}

/**
 * C03: the top bar keeps the status-bar and cut-out height even when full-screen editing hides
 * the status bar, so it never hugs the screen edge; plus a little breathing room.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal val SpTopInsets: WindowInsets
    @Composable get() = WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
internal val SpTopBreathing = 6.dp

/** These layout policies belong only to the compact editor, never the wide / folding shell. */
internal val LocalSpPhoneCanvas = staticCompositionLocalOf { false }
internal val LocalPhoneCaptionVisible = androidx.compose.runtime.compositionLocalOf { false }
private val LocalCompactStatus = staticCompositionLocalOf { false }
internal val LocalSpInlineStatus = staticCompositionLocalOf { false }


/**
 * A scrollable sheet needs its grip, header and at least one full 48dp action.
 * Reserve 84dp for the canvas where possible. In a short viewport (IME or
 * split screen) the last full control takes priority. The plot and temporary status pills do not resize the photo.
 */
internal fun Density.phonePanelLimit(maximum: Float, room: Float): Float {
    val controls = (SpPanelChromeHeight + SpDesign.hitSize + 12.dp).toPx()
    return minOf(maximum, maxOf(controls, room - 84.dp.toPx()))
}

private val statusStyle = SpDesign.caption.copy(fontFeatureSettings = "tnum")

/** Keep the live reading in the same frame as the photo. A tick is just a text update. */
@Composable
private fun StatusLine(line: String, emphasized: Boolean, modifier: Modifier = Modifier) {
    if (line.isNotEmpty()) Text(
        line, modifier = modifier, style = statusStyle,
        color = if (emphasized) SpStyle.accent else SpStyle.secondaryText,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ExposureProgress(lastProgress: Float, reduce: Boolean, modifier: Modifier) {
    val shown = androidx.compose.animation.core.animateFloatAsState(
        lastProgress, if (reduce) SpMotion.snap() else SpMotion.smooth030(0.001f), label = "exportProgress",
    )
    // Read once per draw, not per layout. The progress bar never
    // remeasures its parent for each interpolated pixel of progress.
    Box(
        modifier.height(3.dp)
            .clip(RoundedCornerShape(1.5.dp)).background(SpStyle.well)
            .drawBehind {
                val w = size.width * SpControlFeedback.fraction(lastProgress, shown.value, reduce)
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
                if (w > 0f) drawRoundRect(
                    SpStyle.accent, Offset(x, 0f), Size(w, size.height), CornerRadius(size.height * 0.5f),
                )
            },
    )
}

/** The status overlay: file name, pixel size, and state, in 11dp/12dp secondary text. */
@Composable
internal fun SpStatusOverlay(
    fileName: String?, pixelSize: String?, state: String?, modifier: Modifier = Modifier,
    /** Export progress 0…1 while an export runs (MobileOperation's accent ProgressView), else null. */
    progress: Float? = null,
    comparing: Boolean = false,
    percent: String? = null,
    onPhotoInfo: (() -> Unit)? = null,
) {
    if (fileName == null && state == null && progress == null) return
    val reduce = LocalSpReduceMotion.current
    val compact = LocalCompactStatus.current
    val live = comparing || progress != null
    // A source caption is a direct shortcut to the existing read-only
    // photo/physical-capture information. In very short windows leave it
    // in the menu rather than consuming the remaining canvas height.
    val directInfo = onPhotoInfo?.takeIf { !compact && fileName != null }
    val infoLabel = spS(R.string.sp_photo_info)
    val captionAction = if (directInfo == null) Modifier else
        Modifier.heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = infoLabel, onClick = directInfo)
            .spControlId("ar_phone_photo_info")
    // Isolate only the numeric width × height. RTL should mirror the header,
    // not turn a landscape size into portrait (or reorder the file name).
    val dimensions = if (pixelSize != null && LocalLayoutDirection.current == LayoutDirection.Rtl) {
        "\u2066$pixelSize\u2069"
    } else pixelSize
    // A contact-sheet caption, not another toolbar. Keep the file and its
    // dimensions apart so short progress changes never move the photo.
    // Under large type or a second-row desk switch, keep the stacked layout.
    if (LocalSpInlineStatus.current && !compact) {
        BoxWithConstraints(
            modifier.fillMaxWidth().then(captionAction)
                .padding(horizontal = SpDesign.contentInset).heightIn(min = 36.dp),
        ) {
            val room = if (fileName == null) maxWidth else maxWidth * .73f
            Row(
                Modifier.fillMaxWidth().align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (fileName != null) {
                    SourceCaptionTitle(fileName, Modifier.weight(1f), directInfo != null, .88f)
                }
                // Prioritise the live state if the pair is exceptionally long.
                val line = listOfNotNull(state, dimensions).joinToString(" · ")
                StatusLine(line, live, Modifier.widthIn(max = room))
            }
            if (progress != null && progress.isFinite()) {
                ExposureProgress(
                    progress.coerceIn(0f, 1f), reduce,
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = 2.dp),
                )
            }
        }
        return
    }
    // A keyboard or a short split window has only a single-line caption.
    // Put the progress track beside it rather than consuming another 5dp
    // from the remaining camera canvas. The folder thumbnails retain their
    // full touch targets even while a tools sheet and IME share the screen.
    if (compact) {
        Row(modifier.fillMaxWidth().padding(start=SpDesign.contentInset,end=8.dp,top=2.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val line=listOfNotNull(state,dimensions,fileName).joinToString(" · ")
                if(progress!=null&&state!=null) {
                    val measurer=rememberTextMeasurer()
                    fun fits(text:String)=measurer.measure(text,statusStyle,maxLines=1).size.width<=constraints.maxWidth
                    StatusLine(when {
                        fits(line)->line
                        percent==null||fits(state)->state
                        else->"$percent · ${state.removeSuffix(percent).trimEnd()}"
                    },true)
                }else StatusLine(line,live)
            }
            if(progress!=null&&progress.isFinite())
                ExposureProgress(progress.coerceIn(0f,1f),reduce,Modifier.width(32.dp))
        }
        return
    }
    Column(
        modifier.then(captionAction).padding(start = SpDesign.contentInset, end = 8.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (!compact && fileName != null) {
            SourceCaptionTitle(fileName, Modifier, directInfo != null, .92f)
        }
        // Leave the track in the caption gutter even while idle. Starting an export
        // must not animate a resize of the image surface or shrink the last control.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fields = if (compact || comparing) listOfNotNull(state, dimensions, fileName.takeIf { compact })
                else listOfNotNull(dimensions, state)
            val line = fields.joinToString(" · ")
            if (progress != null && state != null) {
                // Measure only this small HUD. At 2× type the desk switch may leave
                // less room than a translated export verb plus its percentage.
                val measurer = rememberTextMeasurer()
                fun fits(text: String) = measurer.measure(text, statusStyle, maxLines = 1).size.width <= constraints.maxWidth
                StatusLine(when {
                    fits(line) -> line
                    percent == null || fits(state) -> state
                    else -> "$percent · ${state.removeSuffix(percent).trimEnd()}"
                }, true)
            } else StatusLine(line, live)
        }
        if (progress != null && progress.isFinite()) {
            ExposureProgress(progress.coerceIn(0f, 1f), reduce, Modifier.fillMaxWidth())
        } else Spacer(Modifier.height(3.dp))
    }
}

// The icon belongs to the source name, not the pixel/status line. This
// keeps the actual source/preview dimensions' available width unchanged.
@Composable
private fun SourceCaptionTitle(fileName:String,modifier:Modifier,info:Boolean,alpha:Float) {
    val color=SpStyle.primary.copy(alpha=alpha)
    if(!info){
        Text(fileName,style=SpDesign.cardTitle,color=color,maxLines=1,
            overflow=TextOverflow.Ellipsis,modifier=modifier)
        return
    }
    Row(modifier,verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(5.dp)){
        Text(fileName,style=SpDesign.cardTitle,color=color,maxLines=1,
            overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
        Icon(MaterialSymbols.Info,contentDescription=null,tint=color,
            modifier=Modifier.size(15.dp))
    }
}

/**
 * Hold-to-compare on the canvas without stealing pinch/pan/double-tap from it: observed in the
 * Initial pass. A 250 ms hold (≤ 8 dp travel) claims its own release, never the initial down.
 */
internal fun Modifier.spHoldToCompare(
    enabled: Boolean,
    ignoreDownAt: (androidx.compose.ui.geometry.Offset) -> Boolean = { false },
    onPeek: (Boolean) -> Unit,
): Modifier = composed {
    val peek by rememberUpdatedState(onPeek)
    val ignore by rememberUpdatedState(ignoreDownAt)
    pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val slop = 8.dp.toPx()
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (ignore(down.position)) return@awaitEachGesture
                var peeking = false
                val timer = launch { delay(250); peeking = true; peek(true) }
                try {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.size > 1) { timer.cancel(); break }
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        // The child still owns a tap, double tap and pinch. Once the
                        // original is showing this is no longer a tap: a 250–500 ms
                        // release used to reach tap-to-hide under the same finger.
                        if (peeking) ch.consume()
                        if (!ch.pressed || ch.position.x < 0f || ch.position.y < 0f ||
                            ch.position.x > size.width || ch.position.y > size.height) break
                        if (!peeking && (ch.position - down.position).getDistance() > slop) { timer.cancel(); break }
                    }
                } finally {
                    timer.cancel()
                    if (peeking) peek(false)
                }
            }
        }
    }
}

/** Keep an obscured inspector out of touch and accessibility hit testing. */
private fun Modifier.spBlockTouches(block: Boolean): Modifier =
    if (!block) this else this.clearAndSetSemantics {}.pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
    }

/** Predictive back that drives a morph and hands its release velocity to the spring. */
@Composable
private fun SpMorphBack(enabled: Boolean, morph: SpMorphState, onClosed: () -> Unit) {
    val closed by rememberUpdatedState(onClosed)
    PredictiveBackHandler(enabled) { events ->
        var lastP = morph.gestureProgress
        var lastT = System.nanoTime()
        var v = 0f
        try {
            events.collect { e ->
                val p = 1f - e.progress
                val t = System.nanoTime()
                val dt = (t - lastT) / 1e9f
                if (dt > 0.004f) { v = 0.6f * v + 0.4f * ((p - lastP) / dt); lastP = p; lastT = t }
                morph.track(p)
            }
            Diag.i("editor back: visible morph")
            morph.close(minOf(v, 0f)) { closed() }
        } catch (e: CancellationException) {
            morph.open(initialVelocity = maxOf(v, 0f))
            throw e
        }
    }
}

/** Contents of the morph-hosted panels the phone editor shows. */
internal class SpPhoneSlots(
    val canvas: @Composable () -> Unit,
    val status: @Composable () -> Unit,
    val empty: (@Composable () -> Unit)?,
    val materialList: @Composable (paper: Boolean) -> Unit,
    val panelContent: @Composable ColumnScope.(SpStage) -> Unit,
    val toolsContent: @Composable ColumnScope.() -> Unit,
)

/**
 * The phone editor body. [stage] is the open stage (null = panel folded). The material list
 * opens over the panel body when [materialsOpenForPaper] is non-null; the Android tools drawer
 * when [toolsOpen].
 */
@Composable
internal fun SpPhoneEditorBody(
    stage: SpStage?,
    onStage: (SpStage) -> Unit,
    onClosePanel: () -> Unit,
    onResetStage: (SpStage) -> Unit,
    tabsEnabled: Boolean,
    chromeHidden: Boolean,
    backEnabled: Boolean,
    reduceMotion: Boolean,
    reduceTransparency: Boolean,
    materialsOpenForPaper: Boolean?,
    materialOrigin: SpOrigin?,
    onMaterialsDone: () -> Unit,
    toolsOpen: Boolean,
    toolsTitle: String,
    toolsBack: (() -> Unit)?,
    onToolsClose: () -> Unit,
    onBack: () -> Unit,
    exportVisible: Boolean,
    exportEnabled: Boolean,
    onExport: () -> Unit,
    menuItems: () -> List<SpMenuItem>,
    slots: SpPhoneSlots,
    quickActions: SpQuickActions? = null,
    onMenuOrigin: (SpOrigin) -> Unit = {},
    onExportOrigin: (SpOrigin) -> Unit = {},
    backTitleRes:Int=R.string.sp_back_to_library,
    /**
     * Review 1.4.6 #2: a stage that edits more than one kind of data (片边 owns both the engine's
     * physical rebate and the per-photo paper override) names each reset it offers, so the menu
     * says exactly what it restores. null keeps the single "Reset This Stage" item.
     */
    stageResetItems: (SpStage) -> List<SpMenuItem>? = { null },
) {
    SpText.bind(LocalContext.current.resources)
    val simple = LocalEditorWorkspace.current?.simple == true
    val dockMetrics = rememberProcessDockMetrics(simple)
    val tabsHeight = dockMetrics.height
    val density = LocalDensity.current
    val overlayMorph = rememberSpMorphState(reduceMotion, menu = true)
    val overlay = remember(overlayMorph) { SpOverlayController(overlayMorph) }
    val panelMorph = rememberSpMorphState(reduceMotion)
    val materialsMorph = rememberSpMorphState(reduceMotion)
    val toolsMorph = rememberSpMorphState(reduceMotion)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tabOrigins = remember(simple) { arrayOfNulls<SpOrigin>(SpStage.entries.size) }
    // Independent reading positions. A short Simple panel must not clamp the
    // stored offset of the longer Pro panel with the same stage id.
    val panelScroll = remember {
        List(2) { List(SpStage.entries.size) { androidx.compose.foundation.ScrollState(0) } }
    }
    var menuOrigin by remember { mutableStateOf<SpOrigin?>(null) }
    var shownStage by remember { mutableStateOf(stage ?: SpStage.FILM) }
    var shownPaper by remember { mutableStateOf(materialsOpenForPaper ?: false) }
    // A deliberate drag belongs to that workspace. Short tools should not inherit
    // the last tall Pro inspection, or force a second crop of the visible canvas.
    var simpleFraction by rememberSaveable { mutableFloatStateOf(.39f) }
    var proFraction by rememberSaveable { mutableFloatStateOf(.38f) }
    val currentSimple by rememberUpdatedState(simple)
    fun fractionNow() = if (currentSimple) simpleFraction else proFraction
    // Material browsing needs enough room to read a complete card even at 2× type.
    // Temporarily grow to the permitted maximum; do not overwrite the user's
    // remembered Simple/Pro inspection height. The same progress drives canvas.
    val reduceMotionState = rememberUpdatedState(reduceMotion)
    fun materialPanelHeight(geo: SpPanelGeo): Float {
        val current = geo.height(fractionNow())
        val progress = if (reduceMotionState.value) {
            if (materialsMorph.isOpen) 1f else 0f
        } else materialsMorph.progress.value.coerceIn(0f,1f)
        return current + (geo.maxH-current)*progress
    }
    val currentClose by rememberUpdatedState(onClosePanel)
    val currentMaterialsDone by rememberUpdatedState(onMaterialsDone)
    val currentToolsClose by rememberUpdatedState(onToolsClose)
    fun reduceMotionNow() = reduceMotionState.value
    var panelGeometry by remember { mutableStateOf<SpPanelGeo?>(null) }

    // Layoutlib screenshots have no running effects: open what the arguments ask for at once.
    if (androidx.compose.ui.platform.LocalInspectionMode.current) {
        remember(stage, materialsOpenForPaper) {
            if (stage != null) { shownStage = stage; panelMorph.open() }
            if (materialsOpenForPaper != null) { shownPaper = materialsOpenForPaper; materialsMorph.open() }
            0
        }
    }
    LaunchedEffect(stage, simple) {
        if (stage != null) { shownStage = stage; panelMorph.open(tabOrigins[stage.ordinal]) }
        else if (panelMorph.isOpen) panelMorph.close()
    }
    LaunchedEffect(materialsOpenForPaper) {
        if (materialsOpenForPaper != null) { shownPaper = materialsOpenForPaper; materialsMorph.open(materialOrigin) }
        else if (materialsMorph.isOpen) materialsMorph.close()
    }
    LaunchedEffect(toolsOpen) {
        if (toolsOpen) toolsMorph.open(menuOrigin) else if (toolsMorph.isOpen) toolsMorph.close()
    }
    // Back: the top-most open thing folds first (menu > materials > tools > panel).
    SpMorphBack(backEnabled && panelMorph.isOpen && !materialsMorph.isOpen && !overlay.morph.isOpen, panelMorph) { currentClose() }
    SpMorphBack(backEnabled && materialsMorph.isOpen && !overlay.morph.isOpen, materialsMorph) { currentMaterialsDone() }
    SpMorphBack(backEnabled && toolsMorph.isOpen && toolsBack == null && !overlay.morph.isOpen, toolsMorph) { currentToolsClose() }
    if (toolsBack != null) androidx.activity.compose.BackHandler(backEnabled && toolsMorph.isOpen && !overlay.morph.isOpen) { toolsBack() }

    // Chrome fade for the tap-to-hide toggle, read in graphicsLayer only.
    val chromeAlpha = remember { Animatable(if (chromeHidden) 0f else 1f) }
    LaunchedEffect(chromeHidden, reduceMotion) {
        SpMotion.animateOpacity(chromeAlpha, if (chromeHidden) 0f else 1f, reduceMotion, 180)
    }
    // C03 fix: the chrome layers fill the screen, so a touch blocker on them also swallowed the
    // tap on the photo that should bring the chrome back (hidden forever). Hidden chrome is now
    // simply not placed once its fade has finished, so it takes no hit tests and the photo
    // underneath gets the tap again.
    val hiddenState = rememberUpdatedState(chromeHidden)
    val chrome = Modifier.graphicsLayer { alpha = chromeAlpha.value }.layout { m, c ->
        val pl = m.measure(c)
        layout(pl.width, pl.height) {
            if (!hiddenState.value || chromeAlpha.value > 0.01f) pl.place(0, 0)
        }
    }

    CompositionLocalProvider(LocalSpOverlay provides overlay, LocalSpReduceMotion provides reduceMotion) {
        // C05: height of the file-name / size / state lines under the top bar. The photo is
        // fitted below them, so an open panel no longer pushes the picture up over the text.
        val statusHeightPx = remember { androidx.compose.runtime.mutableIntStateOf(0) }
        // Height after the real safe-area insets, toolbar and tabs. Independent of
        // panel fraction, chart visibility, or the current file / progress text.
        val safeHeight = remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val toolbar = SpDesign.hitSize + 8.dp + SpTopBreathing
        val tabsZone = tabsHeight + SpDesign.gutter * 2
        val reserved = with(density) { toolbar.roundToPx() + tabsZone.roundToPx() }
        val workspacePx = (safeHeight.intValue - reserved).coerceAtLeast(0)
        StudioDockStack(
            modifier = Modifier.fillMaxSize().background(SpStyle.canvas),
            // The editor may host a SurfaceView/GLES image. Do not record the native image
            // into a Compose backdrop layer; the dock uses a local translucent material.
            enabled = false,
            scene = {
                // The inspector keeps its geometry while hidden. Give both toolbar
                // bands to the photo in a single measure, independent of the fade.
                Box(
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                        .windowInsetsPadding(SpTopInsets)
                        .onSizeChanged { safeHeight.intValue = it.height }
                        .padding(
                            top = if (chromeHidden) 0.dp else toolbar,
                            bottom = if (chromeHidden) 0.dp else tabsZone,
                        )
                        .layout { m, c ->
                            val inset = if (chromeHidden) 0f else panelGeometry?.let { gg ->
                                val progress = if (reduceMotionNow()) if (panelMorph.isOpen) 1f else 0f else panelMorph.progress.value
                                val toolsProgress = if (reduceMotionNow()) if (toolsMorph.isOpen) 1f else 0f else toolsMorph.progress.value
                                maxOf(gg.canvasInset(materialPanelHeight(gg), progress),
                                    gg.canvasInset(gg.maxH, toolsProgress))
                            } ?: 0f
                            val occupied = inset.roundToInt().coerceIn(0, c.maxHeight)
                            val top = (if (chromeHidden) 0 else statusHeightPx.intValue)
                                .coerceIn(0, (c.maxHeight - occupied).coerceAtLeast(0))
                            val pl = m.measure(c.copy(minHeight = 0, maxHeight = c.maxHeight - occupied - top))
                            layout(c.maxWidth, c.maxHeight) { pl.place(0, top) }
                        },
                ) {
                    CompositionLocalProvider(
                        LocalSpPhoneCanvas provides true,
                        LocalPhoneCaptionVisible provides !chromeHidden,
                    ) { slots.canvas() }
                }
                slots.empty?.let { e -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { e() } }
            },
            overlay = {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val secondaryWidth = (maxWidth * .36f).coerceIn(96.dp, 136.dp)
            val captionFits = maxWidth >= 352.dp * density.fontScale.coerceAtLeast(1f)
            Column(Modifier.fillMaxSize().then(chrome)) {
                SpEditorTopBar(
                    onBack = onBack, backTitleRes=backTitleRes, exportVisible = exportVisible, exportEnabled = exportEnabled, onExport = onExport,
                    actions = quickActions,
                    onMenu = { o -> overlay.showMenu(o, menuItems()) }, onMenuOrigin = { menuOrigin = it; onMenuOrigin(it) }, onExportOrigin = onExportOrigin,
                ) { secondaryDesk ->
                    val compact = workspacePx in 1 until with(density) { 256.dp.roundToPx() }
                    CompositionLocalProvider(
                        LocalCompactStatus provides compact,
                        LocalSpInlineStatus provides (captionFits && secondaryDesk == null),
                    ) {
                        val height = Modifier.onSizeChanged { statusHeightPx.intValue = it.height }
                        if (secondaryDesk == null) {
                            Box(height) { slots.status() }
                        } else {
                            Row(
                                height.fillMaxWidth().padding(end = SpDesign.gutter, bottom = if (compact) 4.dp else 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) { slots.status() }
                                DeskSwitch(secondaryDesk, width = if (compact) 80.dp else secondaryWidth)
                            }
                        }
                    }
                }
            }
            // Work area = inside the safe drawing insets (gesture bar, cut-outs).
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).then(chrome)) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Everything below that depends on the panel height reads the chosen fraction only in
                    // layout / draw lambdas (panelHeightPx()), so dragging the height re-lays out
                    // the panel without recomposing the editor (no per-frame recomposition).
                    val layout0 = SpPhoneLayout.of(maxWidth, maxHeight, .38f, showsPhotos = false, tabsHeight = tabsHeight)
                    val hPx = with(density) { maxHeight.toPx() }
                    val wPx = with(density) { maxWidth.toPx() }
                    val g = with(density) { SpDesign.gutter.toPx() }
                    val maxH = with(density) {
                        val maximum = layout0.maxPanelHeight.toPx()
                        if (workspacePx == 0) maximum else phonePanelLimit(maximum, workspacePx - statusHeightPx.intValue - g)
                    }
                    val panelBottomPx = with(density) { layout0.panelBottom.toPx() }
                    val floorPx = minOf(with(density) { 176.dp.toPx() }, maxH)
                    val chromePx = with(density) { SpPanelChromeHeight.toPx() }
                    val tabsZonePx = with(density) { tabsZone.toPx() }
                    val toolsRect = Rect(Offset(g, panelBottomPx - maxH), Size(wPx - 2 * g, maxH))
                    val minFraction = maxOf(0.25f, floorPx / hPx)
                    val maxFraction = maxOf(minFraction, minOf(SpDesign.panelMaxFraction, maxH / hPx))
                    // Same formula as SpPhoneLayout.of, in px, evaluated where it is read.
                    val geo by rememberUpdatedState(SpPanelGeo(hPx, wPx, g, maxH, panelBottomPx, floorPx, chromePx, minFraction, maxFraction, tabsZonePx))
                    androidx.compose.runtime.SideEffect { panelGeometry = geo }
                    fun panelHeightPx(): Float = materialPanelHeight(geo)
                    fun panelRect(): Rect {
                        val ph=panelHeightPx()
                        return Rect(Offset(geo.g,geo.panelBottomPx-ph),Size(geo.wPx-2*geo.g,ph))
                    }
                    val panelDrag = remember(panelMorph) {
                        SpPanelDrag(
                            panelMorph,
                            resize = { dy ->
                                val gg = geo
                                val f0 = fractionNow().coerceIn(gg.minFraction, gg.maxFraction)
                                val f1 = (f0 - dy / gg.h).coerceIn(gg.minFraction, gg.maxFraction)
                                if (currentSimple) simpleFraction = f1 else proFraction = f1
                                dy - (f0 - f1) * gg.h
                            },
                            dismissDistancePx = { geo.height(fractionNow()) },
                            onDismissed = { currentClose() },
                        )
                    }
                    val toolsDrag = remember(toolsMorph) {
                        SpPanelDrag(toolsMorph, resize = { it }, dismissDistancePx = { geo.maxH }, onDismissed = { currentToolsClose() })
                    }
                    // The material list folds back into its card on a pull past its top, instead of
                    // the pull reaching the panel and folding the whole panel (CODE_REVIEW #5).
                    val materialsDrag = remember(materialsMorph) {
                        SpPanelDrag(
                            materialsMorph, resize = { it },
                            dismissDistancePx = { panelHeightPx() - geo.chromePx },
                            onDismissed = { currentMaterialsDone() },
                        )
                    }
                    // The process panel.
                    SpMorphSurface(panelMorph, ::panelRect, with(density) { SpDesign.panelRadius.toPx() }, reduceTransparency) {
                        val title = when {
                            materialsMorph.isOpen -> spS(if (shownPaper) R.string.sp_choose_paper else R.string.sp_choose_film)
                            else -> spS(shownStage.labelOnDesk(simple))
                        }
                        SpFloatingPanel(
                            title = title,
                            stage = shownStage.takeUnless { materialsMorph.isOpen },
                            drag = if (materialsMorph.isOpen) materialsDrag else panelDrag,
                            actions = {
                                if (materialsMorph.isOpen) SpHeaderTextButton(spS(R.string.sp_done)) {
                                    materialsMorph.close { currentMaterialsDone() }
                                } else {
                                    // Stage reset also clears hidden controls. Keep that explicit Pro-only.
                                    if (!simple) {
                                        var actionsOrigin by remember { mutableStateOf<SpOrigin?>(null) }
                                        SpChromeButton(
                                            spS(R.string.sp_process_actions), SpGlyph.MENU,
                                            modifier = Modifier.spOriginOf({ actionsOrigin = it }),
                                        ) {
                                            actionsOrigin?.let { o ->
                                                overlay.showMenu(
                                                    o,
                                                    stageResetItems(shownStage)
                                                        ?: listOf(SpMenuItem(spS(R.string.sp_reset_this_stage)) { onResetStage(shownStage) }),
                                                )
                                            }
                                        }
                                    }
                                    SpChromeButton(spS(R.string.sp_collapse_panel), SpGlyph.CHEVRON_DOWN) {
                                        panelMorph.close { currentClose() }
                                    }
                                }
                            },
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                // Stage content cross-fades on a stage switch (.easeInOut 0.18, .id(stage).transition(.opacity)).
                                // C05: plus a short drift toward the side of the newly chosen tab
                                // (Reduce Motion switches immediately).
                                androidx.compose.animation.AnimatedContent(
                                    shownStage, label = "stage",
                                    transitionSpec = {
                                        if (reduceMotion) return@AnimatedContent (
                                            androidx.compose.animation.EnterTransition.None togetherWith
                                                androidx.compose.animation.ExitTransition.None
                                        ).using(null)
                                        val order = if (simple) simpleStages else SpStage.entries
                                        val sign = if (order.indexOf(targetState) > order.indexOf(initialState)) 1 else -1
                                        val dir = if (rtl) -sign else sign
                                        val drift = (androidx.compose.animation.slideInHorizontally(SpMotion.smooth028(IntOffset.VisibilityThreshold)) { w -> dir * w / 22 } +
                                            androidx.compose.animation.fadeIn(SpMotion.easeInOut(180))) togetherWith
                                            (androidx.compose.animation.slideOutHorizontally(SpMotion.smooth028(IntOffset.VisibilityThreshold)) { w -> -dir * w / 22 } +
                                                androidx.compose.animation.fadeOut(SpMotion.easeInOut(150)))
                                        drift.using(null)
                                    },
                                    modifier = Modifier.fillMaxSize().spBlockTouches(materialsMorph.isOpen).graphicsLayer {
                                        alpha = 1f - materialsMorph.progress.value.coerceIn(0f, 1f) * materialsMorph.fade.value
                                    },
                                ) { st ->
                                    Column(
                                        Modifier.fillMaxSize().spControlId(
                                            when (st) {
                                                SpStage.GEOMETRY -> "ar_composition_scroll"
                                                SpStage.FILM -> "ar_film_panel"
                                                else -> null
                                            },
                                        ).spIndexedScroll(panelScroll[if (simple) 0 else 1][st.ordinal])
                                            .padding(horizontal = SpDesign.contentInset)
                                            .padding(top = if (simple) 4.dp else 8.dp, bottom = SpDesign.contentInset),
                                    ) {
                                        // Android stage bodies must not fall back to black on dark glass.
                                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides SpStyle.primary) {
                                            slots.panelContent(this, st)
                                        }
                                    }
                                }
                                // The material browser grows out of the 当前胶片 / 当前相纸 card.
                                SpMorphSurface(
                                    materialsMorph,
                                    { Rect(Offset.Zero, Size(geo.wPx - 2 * geo.g, (panelHeightPx() - geo.chromePx).coerceAtLeast(1f))) },
                                    0f, reduceTransparency, flushWhenOpen = true,
                                ) {
                                    Box(Modifier.fillMaxSize().nestedScroll(materialsDrag.nestedScroll)) { slots.materialList(shownPaper) }
                                }
                            }
                        }
                    }

                    // The Android tools drawer (Argentroom-for-Android tools with no Silverphase screen).
                    SpMorphSurface(toolsMorph, { toolsRect }, with(density) { SpDesign.panelRadius.toPx() }, reduceTransparency) {
                        SpFloatingPanel(
                            title = toolsTitle,
                            drag = toolsDrag,
                            actions = {
                                if (toolsBack != null) SpHeaderTextButton(spS(R.string.sp_back), toolsBack)
                                SpChromeButton(spS(R.string.sp_collapse_panel), SpGlyph.CHEVRON_DOWN) { toolsMorph.close { currentToolsClose() } }
                            },
                        ) {
                            Column(
                                Modifier.fillMaxSize().spIndexedScroll()
                                    .padding(horizontal = SpDesign.contentInset).padding(top = 6.dp, bottom = SpDesign.contentInset),
                            ) {
                                CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides SpStyle.primary) {
                                    slots.toolsContent(this)
                                }
                            }
                        }
                    }

                    // A drag cannot outlive its hit map. Re-key the rail only (not the session).
                    androidx.compose.runtime.key(simple) {
                        SpProcessTabs(
                            stage = stage, enabled = tabsEnabled, reduceMotion = reduceMotion, metrics = dockMetrics,
                            onSelect = { st ->
                                // Re-selecting re-opens (iOS repeatedTap); a fold in progress reverses from where it is.
                                panelMorph.open(tabOrigins[st.ordinal]); shownStage = st; onStage(st)
                            },
                            onSegmentOrigin = { st, o -> tabOrigins[st.ordinal] = o; if (st == shownStage && !panelMorph.isOpen) panelMorph.origin = o },
                            modifier = Modifier.offset { IntOffset(0, layout0.tabsTop.roundToPx()) }
                                .padding(horizontal = SpDesign.gutter).helpSpot(LocalQuickHelp.current, HelpSpot.MODES),
                        )
                    }
                }
            }
            SpOverlayHost(overlay)
        }
            },
        )
    }
}

/** iOS emptyEditor: glyph, title, caption and the prominent 打开照片 button. */
@Composable
internal fun SpEmptyEditor(onOpen: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SpGlyphIcon(SpGlyph.PHOTO, SpStyle.secondary, Modifier.size(27.dp))
        Text(spS(R.string.sp_open_photo_to_start), style = SpDesign.panelTitle)
        Text(spS(R.string.sp_film_dev_print), style = SpDesign.caption, color = SpStyle.secondary)
        Box(
            Modifier.width(144.dp).height(SpDesign.hitSize).spPressable(onClick = onOpen).background(SpStyle.accent, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { Text(spS(R.string.sp_open_photo), style = SpDesign.selectedValue.copy(color = SpStyle.ink)) }
    }
}

/** Panel geometry of the phone work area, in px; [height] is SpPhoneLayout.of's panel height. */
internal data class SpPanelGeo(
    val h: Float, val wPx: Float, val g: Float, val maxH: Float, val panelBottomPx: Float,
    val floorPx: Float, val chromePx: Float, val minFraction: Float, val maxFraction: Float, val tabsZonePx: Float,
) {
    fun height(fraction: Float): Float = minOf(maxH, maxOf(floorPx, h * fraction.coerceIn(0.25f, 0.72f)))
    fun canvasInset(panelHeight: Float, progress: Float): Float =
        (h - tabsZonePx - (panelBottomPx - panelHeight) + g).coerceAtLeast(0f) *
            progress.coerceIn(0f, 1f)

    fun rect(fraction: Float): Rect {
        val ph = height(fraction)
        return Rect(Offset(g, panelBottomPx - ph), Size(wPx - 2 * g, ph))
    }
}
