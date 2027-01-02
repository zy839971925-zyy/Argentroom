/*
 * Argentroom for Android -- the Library grid, its day headers and cells (split from LibraryScreen.kt for #273). GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.library

import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.ui.*
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.heightIn
import com.argentroom.app.silverphase.spSwapTransition
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpFlourish
import com.argentroom.app.silverphase.spDevelopIn
import com.argentroom.app.silverphase.SpPopIn
import com.argentroom.app.silverphase.spShimmer
import com.argentroom.app.silverphase.spPressFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val GRID_GAP = 2.dp
private val GRID_SIDE = 6.dp
private val JUSTIFIED_ROW_HEIGHT = 128.dp
private val SQUARE_MIN_CELL = 104.dp


/** A gap is not a frame, particularly for the initiating long press. Logical
 * x mirrors with the actual row in RTL. A drag across spacing keeps its last
 * real frame; a press beginning on the spacing cannot create a phantom anchor. */
internal fun libraryFrameIndexAtX(x: Float, side: Float, gap: Float, widths: List<Float>): Int {
    var left = side
    for ((index, width) in widths.withIndex()) {
        if (x >= left && x < left + width) return index
        left += width + gap
    }
    return -1
}

/** Keep the old comfortable maximum edge speed (~64dp / 48ms), but express
 * it per second so a 60/90/120Hz display traverses the same distance. Large
 * held positions beyond the viewport don't accelerate without a bound. */
internal fun libraryDragEdgeVelocity(
    y: Float?, thresholdPx: Float, heightPx: Float, canBack: Boolean, canForward: Boolean,
): Float {
    if (y == null || !y.isFinite() || !thresholdPx.isFinite() ||
        !heightPx.isFinite() || thresholdPx <= 0f || heightPx <= 0f) return 0f
    val edge = minOf(thresholdPx, heightPx * .5f)
    val distance = when {
        y < edge && canBack -> -(edge - y).coerceIn(0f, edge)
        y > heightPx - edge && canForward -> (y - (heightPx - edge)).coerceIn(0f, edge)
        else -> 0f
    }
    return distance / .048f
}

internal fun libraryDragFrameDelta(velocityPxSec: Float, elapsedNanos: Long): Float =
    velocityPxSec * (elapsedNanos.coerceIn(0L, 50_000_000L) / 1_000_000_000f)

/** A browse-only viewport survives a missing query result without retaining
 * old interactive rows. The owning screen scopes it to the query and actual
 * gallery access/folder/album; it is not a saved photo URI or grant. */
internal class LibraryGridViewport(val scroll: LazyListState) {
    var placed by mutableStateOf(false)
}

@Composable
internal fun rememberLibraryGridViewport(query: LibraryQuery, sourceScope: Any? = null): LibraryGridViewport =
    key(query.copy(view = LibraryView.JUSTIFIED), sourceScope) {
        val scroll = rememberLazyListState()
        remember(scroll) { LibraryGridViewport(scroll) }
    }

internal fun galleryViewportScope(access: GalleryAccess, rows: List<LibraryEntry>, query: LibraryQuery): Any =
    if (access == GalleryAccess.FULL) access else LibraryProjectionKey(rows,query)

/**
 * The frames as one LazyColumn: sticky day headers when sorted by date, and under each either
 * justified rows (the photo-book look of the Pen board) or the square grid. Rows are packed
 * on a background dispatcher for large folders; each day uses a single lazy row interval.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryGrid(
    entries: List<LibraryEntry>,
    query: LibraryQuery,
    aspects: Map<String, Float>,
    currentUri: String?,
    selection: Set<String>,
    onOpen: (Uri) -> Unit,
    onToggleSelected: (String) -> Unit,
    onSelectRange: (anchor: String, to: String, base: Set<String>) -> Unit = { _, _, _ -> },
    onToggleDay: (List<String>) -> Unit = {},
    viewport: LibraryGridViewport? = null,
) {
    val selecting = selection.isNotEmpty()
    val browsing = viewport ?: rememberLibraryGridViewport(query)
    val listState = browsing.scroll
    val currentSelection by rememberUpdatedState(selection)
    val currentRange by rememberUpdatedState(onSelectRange)
    val haptics by rememberUpdatedState(rememberSpHaptics())
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(density) { (maxWidth - GRID_SIDE * 2).toPx() }
        val gapPx = with(density) { GRID_GAP.toPx() }
        val rowPx = with(density) { JUSTIFIED_ROW_HEIGHT.toPx() }
        val minCellPx = with(density) { SQUARE_MIN_CELL.toPx() }
        val zone = remember { java.util.TimeZone.getDefault() }
        val layoutAspects = gridAspects(query.view, aspects)
        val request = remember(entries, query.sort, query.view, layoutAspects, widthPx, gapPx, rowPx, minCellPx, zone) {
            LibraryLayoutRequest(entries, query.sort, query.view, layoutAspects, zone, widthPx, gapPx, rowPx, minCellPx)
        }
        val immediate = remember(request) { if (entries.size <= 2048) request.pack() else null }
        var completed by remember { mutableStateOf<CompletedLibraryLayout?>(null) }
        LaunchedEffect(request) {
            // Cancel promptly when the user changes folder, filter, orientation or
            // the next aspect snapshot arrives. Only complete immutable layouts
            // reach the UI, and one pending pack never queues a second pack.
            val snapshot = immediate ?: withContext(Dispatchers.Default) {
                request.pack { coroutineContext.ensureActive() }
            }
            coroutineContext.ensureActive()
            completed = CompletedLibraryLayout(request, snapshot)
        }
        val snapshot = immediate ?: completed?.takeIf { request.canShowPrevious(it.request) }?.snapshot
        if (snapshot == null) {
            // Do not measure an empty LazyColumn and reset its saved scroll
            // position while source/query layout is unavailable. It must not
            // offer old hit targets. Aspect-only reflow can still display the
            // same proven rows with the previous packing.
            LibraryQueryPending(Modifier.fillMaxSize())
            return@BoxWithConstraints
        }
        val lines = snapshot.lines
        val intervals = snapshot.intervals
        // Find the user's place in the shoot: scroll to the frame open in the editor, once per
        // visit, so a Refresh or a reflow does not yank the list back.
        LaunchedEffect(lines, currentUri) {
            if (browsing.placed || currentUri == null) return@LaunchedEffect
            val index = lines.indexOfFirst { line ->
                line is LibraryLine.Frames && line.row.entries.any { it.documentUri == currentUri }
            }
            if (index < 0) return@LaunchedEffect
            listState.scrollToItem(index)
            browsing.placed = true
        }
        val sidePx = with(density) { GRID_SIDE.toPx() }
        val edgePx = with(density) { 64.dp.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val currentLines by rememberUpdatedState(lines)
        // The frame under a point of the list, from the laid-out rows: no per-cell modifiers.
        // Rows lay out from the right in RTL, so the hit test reads x from that edge there.
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val listWidthPx = with(density) { maxWidth.toPx() }
        val frameAt by rememberUpdatedState<(Offset) -> String?> { raw ->
            val pos = if (rtl) Offset(listWidthPx - raw.x, raw.y) else raw
            listState.layoutInfo.visibleItemsInfo
                .firstOrNull { pos.y >= it.offset && pos.y < it.offset + it.size }
                ?.let { item -> visibleLibraryRow(currentLines, item.index, item.key) }
                ?.let { row ->
                    row.entries.getOrNull(libraryFrameIndexAtX(
                        pos.x, sidePx, gapPx, row.widths,
                    ))?.documentUri
                }
        }
        // Drag-select (Photos style): hold a frame, then drag across others. The hold itself is
        // the cell's own long-press (which selects the frame, and stays the TalkBack action);
        // this layer only watches, in the Initial pass so it sees the touch before the cell, and
        // takes over the gesture once the hold has lasted long enough. A move before that is a
        // scroll and is left alone. Near the top or bottom edge the list scrolls along.
        var dragPointer by remember { mutableStateOf<Offset?>(null) }
        var dragAnchor by remember { mutableStateOf<String?>(null) }
        var dragBase by remember { mutableStateOf<Set<String>?>(null) }
        var dragLast by remember { mutableStateOf<String?>(null) }
        val dragTo by rememberUpdatedState<(Offset) -> Unit> { pos ->
            val anchor = dragAnchor
            val target = frameAt(pos)
            if (anchor != null && target != null && target != dragLast) {
                if (dragBase == null) dragBase = currentSelection
                dragLast = target
                currentRange(anchor, target, dragBase ?: emptySet())
            }
        }
        fun edgeVelocity() = libraryDragEdgeVelocity(
            dragPointer?.y, edgePx, heightPx,
            listState.canScrollBackward, listState.canScrollForward,
        )
        // Recompose only when entering/leaving an edge (not every pointer
        // sample). Idle/middle drags and a list's reached boundary need no
        // frame work. The scroll mutation follows the display's real clock.
        val edgeDirection by remember(listState, edgePx, heightPx) {
            derivedStateOf { edgeVelocity().compareTo(0f) }
        }
        LaunchedEffect(edgeDirection, listState, edgePx, heightPx) {
            if (edgeDirection == 0) return@LaunchedEffect
            listState.scroll(MutatePriority.UserInput) {
                var previous = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val velocity = edgeVelocity()
                    if (velocity == 0f) break
                    val delta = libraryDragFrameDelta(velocity, now - previous)
                    previous = now
                    if (delta != 0f && scrollBy(delta) != 0f) {
                        dragPointer?.let(dragTo)
                    }
                }
            }
        }
        // Where the grid sits on screen. A hold that starts select mode swaps the tab row for
        // the selection bar, which moves the grid under a still finger; measured in the grid's
        // own coordinates that reads as a drag. Movement is therefore judged on screen.
        val gridCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
        val onScreen: (Offset) -> Offset = { pos ->
            gridCoords[0]?.takeIf { it.isAttached }?.localToRoot(pos) ?: pos
        }
        val dragSelect = Modifier.pointerInput(browsing, rtl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val start = frameAt(down.position) ?: return@awaitEachGesture
                // Times out (null) when the finger stayed down and still for the long-press
                // timeout; anything else (a lift, a move past slop) ends the wait early.
                val endedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    var ended = false
                    while (!ended) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        ended = event.changes.count { it.pressed } > 1 ||
                            change == null || !change.pressed ||
                            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                    }
                    true
                }
                if (endedEarly != null) return@awaitEachGesture
                // The grid can still be settling under a still finger (rows re-justify as photo
                // shapes load, right after a launch), so the frame under the finger may no longer
                // be the one first touched. The anchor stays the touched frame (its cell keeps the
                // gesture and its long-press is what selected it), and the range extends only once
                // the finger itself has moved: a layout shift alone must not turn the hold into a
                // range across several photos.
                val anchorAt = onScreen(currentEvent.changes.firstOrNull { it.id == down.id }?.position ?: down.position)
                var moved = false
                dragAnchor = start
                dragLast = start
                dragBase = null
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // A second finger cancels drag-select instead of making
                        // the first pointer continue selecting under a pinch.
                        if (event.changes.count { it.pressed } > 1) break
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        if (!moved) {
                            moved = (onScreen(change.position) - anchorAt).getDistance() > viewConfiguration.touchSlop
                            if (!moved) continue
                        }
                        dragPointer = change.position
                        val before = dragLast
                        dragTo(change.position)
                        if (dragLast != before) haptics.tick(major = true)
                    }
                } finally {
                    dragPointer = null
                    dragAnchor = null
                    dragBase = null
                    dragLast = null
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("ar_library_grid")
                .onGloballyPositioned { gridCoords[0] = it }
                .then(dragSelect),
            contentPadding = PaddingValues(
                start = GRID_SIDE,
                end = GRID_SIDE,
                // Room under the last row for the Open photo button.
                bottom = libraryGridBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(GRID_GAP),
        ) {
            intervals.forEach { interval ->
                when (interval) {
                    is LibraryInterval.Header -> stickyHeader(key = interval.line.key, contentType = "header") {
                        val line = interval.line
                        LibraryDayHeader(
                            line.section,
                            selecting = selecting,
                            daySelected = line.section.entries.all { it.documentUri in selection },
                            onToggleDay = { onToggleDay(line.section.entries.map { it.documentUri }) },
                        )
                    }
                    is LibraryInterval.Frames -> items(
                        count = interval.count,
                        key = { index -> lines[interval.start + index].key },
                        contentType = { "row" },
                    ) { index ->
                        val line = lines[interval.start + index] as LibraryLine.Frames
                        Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                            line.row.entries.forEachIndexed { i, entry ->
                                val w = with(density) { line.row.widths[i].toDp() }
                                val h = with(density) { line.row.height.toDp() }
                                // Keyed by file: a row named by its first frame can change its later
                                // frames on a filter or reflow, and a cell's thumbnail state must
                                // never carry over to a different file.
                                key(entry.documentUri) {
                                LibraryCell(
                                    entry,
                                    current = entry.documentUri == currentUri,
                                    selected = entry.documentUri in selection,
                                    selecting = selecting,
                                    modifier = Modifier.size(w, h),
                                    // Long-press starts selecting (as in Photos and Files); while
                                    // selecting, a tap toggles instead of opening.
                                    onClick = {
                                        if (selecting) onToggleSelected(entry.documentUri) else onOpen(Uri.parse(entry.documentUri))
                                    },
                                    onLongClick = { onToggleSelected(entry.documentUri) },
                                )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val CELL_SHAPE = RoundedCornerShape(CELL_CORNER)

/**
 * A sticky day header: Today, Yesterday, or the date (with the year only when it is not this
 * year), and how many frames the day holds. Opaque, so rows scroll under it cleanly.
 */
@Composable
private fun LibraryDayHeader(
    section: LibrarySection,
    selecting: Boolean = false,
    daySelected: Boolean = false,
    onToggleDay: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val zone = remember { java.util.TimeZone.getDefault() }
    val today = remember { localEpochDay(System.currentTimeMillis(), zone) }
    val firstMs = section.entries.firstOrNull()?.modifiedMs ?: 0L
    val label = when {
        section.undated || section.epochDay == null -> stringResource(R.string.library_day_undated)
        section.epochDay == today -> stringResource(R.string.library_day_today)
        section.epochDay == today - 1 -> stringResource(R.string.library_day_yesterday)
        else -> remember(ctx, section.epochDay, firstMs, zone) {
            val thisYear = java.util.Calendar.getInstance(zone).get(java.util.Calendar.YEAR)
            val year = java.util.Calendar.getInstance(zone).apply { timeInMillis = firstMs }.get(java.util.Calendar.YEAR)
            var flags = android.text.format.DateUtils.FORMAT_SHOW_DATE or
                android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY or
                android.text.format.DateUtils.FORMAT_ABBREV_ALL
            flags = flags or if (year == thisYear) {
                android.text.format.DateUtils.FORMAT_NO_YEAR
            } else {
                android.text.format.DateUtils.FORMAT_SHOW_YEAR
            }
            android.text.format.DateUtils.formatDateTime(ctx, firstMs, flags)
        }
    }
    val count = section.entries.size
    val reduceMotion = LocalSpReduceMotion.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            .heightIn(min = 36.dp)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        AnimatedContent(
            targetState = selecting to daySelected,
            transitionSpec = spSwapTransition(reduceMotion),
            label = "libraryDayAction",
        ) { (isSelecting, isDaySelected) ->
            if (isSelecting) {
                TextButton(
                    onClick = onToggleDay,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 36.dp),
                ) {
                    Text(stringResource(if (isDaySelected) R.string.library_clear_day else R.string.library_select_day))
                }
            } else {
                Text(
                    pluralStringResource(R.plurals.library_day_count, count, count),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryCell(
    entry: LibraryEntry,
    current: Boolean,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier.aspectRatio(1f),
) {
    val description = if (entry.edited) {
        stringResource(R.string.library_cell_edited_desc, entry.name)
    } else {
        entry.name
    }
    val selectLabel = stringResource(R.string.library_select_action)
    val thumb = rememberLibraryThumbnail(entry.browseFrame())
    val image = remember(thumb) { thumb?.asImageBitmap() }
    val reduceMotion = LocalSpReduceMotion.current
    // Develop-in only for a thumbnail that arrives while this cell is on screen; a cached one
    // (scrolling back, returning from the editor) shows at once.
    val develop = remember { androidx.compose.animation.core.Animatable(if (image == null && !reduceMotion) 0f else 1f) }
    LaunchedEffect(image != null, reduceMotion) {
        if (image != null && develop.value < 1f) {
            if (reduceMotion) develop.snapTo(1f)
            else develop.animateTo(1f, androidx.compose.animation.core.tween(SpFlourish.DEVELOP_MS, easing = SpMotion.EaseOut))
        }
    }
    val press = remember { MutableInteractionSource() }
    val studioTouch = rememberSpHaptics()
    // One progress per visible cell, retained across leaving selection
    // mode. The first selection and final deselection now share the same
    // reversible spring, instead of constructing/removing a Dp animation at
    // the destination. Already-selected cells entering the viewport start
    // settled. Frame reads stay in layout/layer, not composition.
    val selectionProgress = remember { Animatable(if (selected) 1f else 0f) }
    LaunchedEffect(selected, reduceMotion) {
        val target = if (selected) 1f else 0f
        if (reduceMotion) selectionProgress.snapTo(target)
        else if (selectionProgress.value != target) {
            selectionProgress.animateTo(target, SpMotion.smooth028(0.001f))
        }
    }
    val returning by remember(selectionProgress) {
        derivedStateOf { selectionProgress.value > 0f }
    }
    val liveProgress: () -> Float = {
        if (reduceMotion) { if (selected) 1f else 0f }
        else selectionProgress.value.coerceIn(0f, 1f)
    }
    val movingFrame = selected || returning
    val frameShape = if (movingFrame) Modifier
        .layout { measurable, constraints ->
            // Keep the outer cell and its 48dp+ input target completely fixed.
            // Only the image + badges are remeasured; typography is not scaled.
            val limit = (minOf(constraints.maxWidth, constraints.maxHeight) - 1).coerceAtLeast(0) / 2
            val inset = (10.dp * liveProgress()).roundToPx().coerceIn(0, limit)
            val child = measurable.measure(constraints.offset(-2 * inset, -2 * inset))
            layout(child.width + 2 * inset, child.height + 2 * inset) {
                child.placeRelative(inset, inset)
            }
        }
        .graphicsLayer {
            shape = RoundedCornerShape(CELL_CORNER + (16.dp - CELL_CORNER) * liveProgress())
            clip = true
        }
    else Modifier.clip(CELL_SHAPE)
    Box(
        modifier
            .spPressFeedback(press)
            .clip(CELL_SHAPE)
            .combinedClickable(
                interactionSource = press, indication = null,
                onClick = { if (selecting) studioTouch.select(); onClick() },
                onLongClick = onLongClick, onLongClickLabel = selectLabel,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = description
                this.selected = selected || current
            },
    ) {
    Box(
        Modifier
            .fillMaxSize()
            .then(frameShape)
            .testTag("ar_library_cell_frame")
            .then(
                if (current && !selecting && !movingFrame) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CELL_SHAPE)
                } else {
                    Modifier
                },
            )
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().spDevelopIn { develop.value },
            )
        } ?: Box(
            Modifier.fillMaxSize().spShimmer(MaterialTheme.colorScheme.onSurface.copy(alpha = .07f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                SpectraIcons.SourceImage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp),
            )
        }
        if (entry.isRaw) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
            ) {
                Text(
                    stringResource(R.string.library_badge_raw),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        if (entry.edited) {
            // Mirrors the RAW badge in the opposite corner: a saved edit reopens with the photo.
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            ) {
                Text(
                    stringResource(R.string.library_badge_edited),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
        if (selecting) {
            // Bottom-start, clear of the RAW and Edited badges along the top.
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                // A light ring alone vanishes on a bright photo and leaves only the grey fill,
                // which reads as a different state; a dark hairline outside it keeps the empty
                // circle visible on any thumbnail. The filled mark pops over the ring.
                Box(
                    Modifier.fillMaxSize()
                        .background(SpektraBrand.scrim.copy(alpha = 0.3f))
                        .border(1.dp, SpektraBrand.scrim.copy(alpha = 0.6f), CircleShape)
                        .padding(1.dp)
                        .border(2.dp, SpektraBrand.onCanvas, CircleShape),
                )
                SpPopIn(selected) {
                    Box(
                        Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            SpectraIcons.Confirm,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
