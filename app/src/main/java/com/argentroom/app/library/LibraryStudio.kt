/*
 * Argentroom for Android — Library light table. GPL-3.0-or-later.
 * Existing Silverphase packaging art: CC BY-SA 4.0, see license/ARTWORK.md.
 */
package com.argentroom.app.library

import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.staticCompositionLocalOf
import com.argentroom.app.ui.StudioButton
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.homeRailHeight
import com.argentroom.app.silverphase.studioFrostedDock
import com.argentroom.app.silverphase.SpCover
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.silverphase.spPressFeedback
import com.argentroom.app.ui.SpectraIcons

internal val LocalLibraryDockClearance = staticCompositionLocalOf { 0.dp }
/** Actual floating home dock footprint, measured inside the safe content area. */
internal val LocalLibraryHomeDockHeight = staticCompositionLocalOf<Dp?> { null }

@Composable
internal fun libraryGridBottomPadding(): Dp =
    LocalLibraryHomeDockHeight.current?.let { it + 12.dp }
        ?: (96.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
            LocalLibraryDockClearance.current)

@Composable
internal fun libraryActionClearance(): Dp =
    LocalLibraryHomeDockHeight.current ?: (80.dp + LocalLibraryDockClearance.current)

/**
 * The photographer's three destinations are one capsule; the shutter shortcut is an
 * independent round action. Both share the same material, elevation and outer height,
 * without an enclosing second pill. The parent owns safe-area and final-row clearance.
 */
@Composable
internal fun libraryTabOptions(): List<Pair<LibraryTab, String>> = listOf(
    LibraryTab.GALLERY to stringResource(R.string.library_tab_gallery),
    LibraryTab.ALBUMS to stringResource(R.string.library_tab_albums),
    LibraryTab.FOLDER to stringResource(R.string.library_tab_folder),
)

@Composable
internal fun libraryDockLabelStyle(): TextStyle = SpDesign.dockLabel

internal val LibraryDockBottomInset = 10.dp

@Composable
internal fun LibraryHomeBar(
    tab: LibraryTab,
    onTab: (LibraryTab) -> Unit,
    onOpenCamera: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val labels = libraryTabOptions()
    val labelStyle = libraryDockLabelStyle()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // Use precisely the same metrics as the rail, including the Android user's text scale.
    // A Row with intrinsic height cannot be used here: the rail uses BoxWithConstraints.
    val textHeight = with(density) {
        labels.maxOf { (_, label) -> measurer.measure(label, labelStyle, maxLines = 1).size.height }.toDp()
    }
    val height = homeRailHeight(textHeight)
    val pill = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier.widthIn(max = 416.dp).fillMaxWidth().spControlId("ar_library_home_group"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.weight(1f).spControlId("ar_library_home_surface"),
            shape = pill,
            color = Color.Transparent,
            shadowElevation = 4.dp,
        ) {
            // Each capsule samples its own background; no enclosing translucent pill.
            Box(Modifier.clip(pill).studioFrostedDock()) {
                LibraryTabs(
                    tab, onTab,
                    modifier = Modifier.spControlId("ar_library_bottom_dock"),
                    homeNavigation = true,
                )
            }
        }
        if (onOpenCamera != null) {
            val touch = rememberSpHaptics()
            val press = remember { MutableInteractionSource() }
            val description = stringResource(R.string.spcam_entry)
            Surface(
                onClick = { touch.select(); onOpenCamera() },
                modifier = Modifier.size(height).spPressFeedback(press, pressedScale = .946f).spControlId("ar_library_camera")
                    .semantics { role = Role.Button; contentDescription = description },
                shape = pill,
                color = Color.Transparent,
                contentColor = colors.onSurface,
                shadowElevation = 4.dp,
                interactionSource = press,
            ) {
                Box(
                    Modifier.fillMaxSize().clip(pill).studioFrostedDock(),
                    contentAlignment = Alignment.Center,
                ) {
                    SpGlyphIcon(
                        SpGlyph.CAMERA, colors.onSurface,
                        Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}

/**
 * Keep the home bar to one line. Browsing controls belong beside the search field, not in a
 * six-action top bar that crowds out the title and the way back to a photo in progress.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryStudioScaffold(
    title: String,
    home: Boolean,
    closeNavigation: Boolean,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    floatingActionButton: @Composable () -> Unit,
    snackbarHost: @Composable () -> Unit,
    dockClearance: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.surface,
        floatingActionButton = if (dockClearance > 0.dp) {
            { Box(Modifier.padding(bottom = dockClearance)) { floatingActionButton() } }
        } else floatingActionButton,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        Modifier.semantics(mergeDescendants = true) { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (home && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 360)
                            SpGlyphIcon(SpGlyph.APERTURE, colors.primary, Modifier.size(21.dp))
                        Text(
                            if (home) stringResource(R.string.app_name) else title,
                            style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-.55).sp),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    if (closeNavigation) IconButton(onClick = onBack) {
                        Icon(SpectraIcons.Cancel, contentDescription = stringResource(R.string.screen_close))
                    }
                },
                actions = {
                    // Actions supply their own shared glass outline. A second
                    // backing here would fill the gaps even when fingers lift.
                    Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
            )
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) { content() }
    }
}

/**
 * The picker is always available, even if gallery access was declined or revoked. The last
 * button is the only entry that asks for wider access (or for a SAF folder in the Folder tab).
 * On short windows, lose the illustration before compromising a button or its copy. Scroll is
 * deliberately outside the minimum height, so a large type size can grow beyond the viewport.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioStart(
    onPickPhoto: () -> Unit,
    onPickFile: (() -> Unit)?,
    secondaryAction: String,
    onSecondaryAction: () -> Unit,
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes body: Int,
    onOpenArchive:(()->Unit)?=null,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Reserve space outside the scroller. The FAB must never sit over the only way
        // to open a file, even on a small phone with display size and text enlarged.
        val clearFab = libraryActionClearance()
        val room = (maxHeight - clearFab).coerceAtLeast(0.dp)
        val compact = room < 420.dp || room < 460.dp * LocalDensity.current.fontScale
        Column(
            Modifier.widthIn(max = 432.dp).fillMaxWidth().padding(bottom = clearFab)
                .verticalScroll(rememberScrollState()).heightIn(min = room)
                .padding(horizontal = 24.dp, vertical = if (compact) 12.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!compact) {
                StudioStockFan()
                Spacer(Modifier.height(20.dp))
            }
            Text(
                stringResource(title),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(body),
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(if (compact) 18.dp else 28.dp))
            // Give compact screens the label width before wrapping a
            // single final character. Keep the full-height hit areas.
            val padding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                else ButtonDefaults.ContentPadding
            StudioButton(
                onClick = onPickPhoto,
                contentPadding = padding,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            ) {
                Icon(SpectraIcons.OpenPhoto, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.studio_pick_photo), textAlign = TextAlign.Center)
            }
            onPickFile?.let { pick ->
                Spacer(Modifier.height(8.dp))
                StudioButton(
                    onClick = pick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    contentPadding = padding, primary = false,
                ) {
                    Icon(SpectraIcons.ImportRaw, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.studio_pick_file), textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(8.dp))
            if(onOpenArchive==null){
                TextButton(onClick=onSecondaryAction,modifier=Modifier.heightIn(min=SpDesign.hitSize)){
                    Text(secondaryAction,textAlign=TextAlign.Center)
                }
            }else{
                // The private camera roll never depends on gallery permission.
                // Native wraps preserve separate targets with long labels or
                // 2x type, while the usual portrait uses one quiet action row.
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterHorizontally),
                    maxItemsInEachRow=2){
                    TextButton(onClick=onSecondaryAction,modifier=Modifier.heightIn(min=SpDesign.hitSize)){
                        Text(secondaryAction,textAlign=TextAlign.Center)
                    }
                    TextButton(onClick=onOpenArchive,modifier=Modifier.heightIn(min=SpDesign.hitSize)
                        .spControlId("ar_library_start_archive")){
                        Icon(SpectraIcons.StageFilm,contentDescription=null,modifier=Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.camera_archive_title),textAlign=TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** One entrance, no timer or rendering pipeline: cached, downsampled package covers only. */
@Composable
private fun StudioStockFan() {
    val reduce = LocalSpReduceMotion.current
    val open = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(reduce) {
        if (reduce) open.snapTo(1f) else open.animateTo(1f, SpMotion.smooth030(0.001f))
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(2.2f).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        val coverWidth = maxWidth * .44f
        val shape = RoundedCornerShape(8.dp)
        val accent = MaterialTheme.colorScheme.primary
        val tick = MaterialTheme.colorScheme.onSurface.copy(alpha = .28f)
        val glow = remember(accent) { Brush.radialGradient(listOf(accent.copy(alpha = .17f), Color.Transparent)) }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(glow)
            // The registration marks are decorative. They never receive pointer input.
            for (i in -6..6) {
                val x = center.x + size.width * i / 14f
                val h = if (i % 3 == 0) 6.dp.toPx() else 3.dp.toPx()
                drawLine(
                    if (i == 0) accent else tick,
                    Offset(x, size.height - h), Offset(x, size.height), strokeWidth = 1.dp.toPx(),
                )
            }
        }
        @Composable
        fun Cover(asset: String, side: Int) {
            SpCover(
                "silverphase/covers/$asset.webp", SpGlyph.FILM,
                Modifier.width(coverWidth).aspectRatio(SpDesign.materialArtworkAspect)
                    .graphicsLayer {
                        val t = if (reduce) 1f else open.value
                        translationX = size.width * .47f * side * t
                        translationY = if (side == 0) -3.dp.toPx() else 1.dp.toPx()
                        rotationZ = 12f * side * t
                        scaleX = if (side == 0) 1f else .9f
                        scaleY = scaleX
                        this.shape = shape
                        shadowElevation = (if (side == 0) 16.dp else 8.dp).toPx()
                    }
                    .clip(shape).border(1.dp, SpStyle.primary.copy(alpha = .17f), shape),
                reqWidth = coverWidth,
            )
        }
        Cover("kodak_gold_200", -1)
        Cover("fujifilm_c200", 1)
        Cover("cinestill_800t", 0)
    }
}
