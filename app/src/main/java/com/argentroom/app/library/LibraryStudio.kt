/*
 * Argentroom for Android — Library light table. GPL-3.0-or-later.
 * Existing Silverphase packaging art: CC BY-SA 4.0, see license/ARTWORK.md.
 */
package com.argentroom.app.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpCover
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.SpectraIcons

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
    content: @Composable () -> Unit,
) {
    val glass = LocalStudioChrome.current.glass
    val colors = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.surface,
        floatingActionButton = floatingActionButton,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        Modifier.semantics(mergeDescendants = true) { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (home && glass) SpGlyphIcon(SpGlyph.APERTURE, colors.primary, Modifier.size(23.dp))
                        Text(
                            if (home) stringResource(R.string.app_name) else title,
                            style = if (glass) MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.5).sp)
                                else MaterialTheme.typography.titleLarge,
                            fontWeight = if (glass) FontWeight.SemiBold else FontWeight.Medium,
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
                    if (glass) Row(
                        Modifier.padding(end = 6.dp).spChromeSurface(radius = 24.dp),
                        verticalAlignment = Alignment.CenterVertically, content = actions,
                    ) else actions()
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
@Composable
internal fun StudioStart(
    onPickPhoto: () -> Unit,
    onPickFile: (() -> Unit)?,
    secondaryAction: String,
    onSecondaryAction: () -> Unit,
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes body: Int,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Reserve space outside the scroller. The FAB must never sit over the only way
        // to open a file, even on a small phone with display size and text enlarged.
        val clearFab = 80.dp
        val room = (maxHeight - clearFab).coerceAtLeast(0.dp)
        val compact = room < 420.dp || room < 460.dp * LocalDensity.current.fontScale
        val glass = LocalStudioChrome.current.glass
        Column(
            Modifier.widthIn(max = 448.dp).fillMaxWidth().padding(bottom = clearFab)
                .verticalScroll(rememberScrollState()).heightIn(min = room)
                .padding(horizontal = 24.dp, vertical = if (compact) 12.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!compact) {
                StudioStockFan()
                Spacer(Modifier.height(16.dp))
            }
            Text(
                stringResource(title),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(10.dp))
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
            Button(
                onClick = onPickPhoto,
                contentPadding = padding,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                colors = if (glass) ButtonDefaults.buttonColors(
                    containerColor = SpStyle.accent, contentColor = SpStyle.ink,
                ) else ButtonDefaults.buttonColors(),
            ) {
                Icon(SpectraIcons.OpenPhoto, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.studio_pick_photo), textAlign = TextAlign.Center)
            }
            onPickFile?.let { pick ->
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = pick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    contentPadding = padding,
                    colors = if (glass) ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = SpStyle.primary,
                    ) else ButtonDefaults.filledTonalButtonColors(),
                ) {
                    Icon(SpectraIcons.ImportRaw, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.studio_pick_file), textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = onSecondaryAction, modifier = Modifier.heightIn(min = SpDesign.hitSize)) {
                Text(secondaryAction, textAlign = TextAlign.Center)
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
        val coverWidth = maxWidth * 0.47f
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
