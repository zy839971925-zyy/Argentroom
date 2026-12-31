/*
 * Argentroom — adaptive film / print contact sheet. GPL-3.0-or-later.
 * Bundled CC BY-SA packaging by default; optional in-memory proofs use the selected photo.
 * Only a deliberate, new stock selection changes the render state.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.LiquidToolbarRow
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.look.ContactFrames
import com.argentroom.app.look.LiveContact
import com.argentroom.app.look.SilverPrint
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.look.StockEntry

private const val DIRECT = "special.scan"
private const val DI = "special.di"

internal data class StockBrowserEntry(
    val key: String,
    val title: String,
    val detail: String,
    val cover: String,
    val glyph: SpGlyph,
    val stock: SpStock? = null,
    val entry: StockEntry? = null,
    val search: SpStockSearch? = null,
)

@Composable
internal fun SpMaterialList(
    host: SpEditorHost,
    paper: Boolean,
    memory: SpMaterialMemory,
    enabled: Boolean,
    contact: LiveContact? = null,
) = StockDeskAppearance {
    StockBrowserContent(host, paper, memory, enabled, contact)
}

@Composable
private fun StockBrowserContent(host: SpEditorHost, paper: Boolean, memory: SpMaterialMemory,
    enabled: Boolean, contact: LiveContact?) {
    val tones = LocalStockDeskTones.current
    val ctx = LocalContext.current
    androidx.compose.runtime.DisposableEffect(memory) {
        val unsubscribe=memory.observeFavorites()
        onDispose { unsubscribe() }
    }
    var noteId by rememberSaveable(paper) { mutableStateOf<String?>(null) }
    noteId?.let { id -> SpCatalog.stock(ctx, id)?.let { StockNoteDialog(it) { noteId = null } } }
    var query by rememberSaveable(paper) { mutableStateOf("") }
    var searching by rememberSaveable(paper) { mutableStateOf(false) }
    var filter by rememberSaveable(paper) { mutableStateOf(SpMaterialFilter.ALL) }
    val catalog = remember(ctx, paper) {
        val stocks = if (paper) SpCatalog.papers(ctx) else SpCatalog.films(ctx)
        stocks.map { s ->
            val entry = StockCatalog.entry(ctx, s.id)
            val description = listOfNotNull(s.mediumAndSpeed(entry), s.balanceLabel(entry)).joinToString(" · ")
            StockBrowserEntry(
                s.id, s.name, description, s.coverAsset, if (paper) SpGlyph.PHOTO else SpGlyph.FILM,
                s, entry, SpStockSearch(
                    s.id, s.name, s.speedLabel, s.isPaper, s.isPositive, s.isMonochrome, entry?.balance,
                    printFilm = entry?.kind == "print_film", motion = entry?.groupId == "motion_picture_negative",
                ),
            )
        }
    }
    val filters = remember(paper, catalog) {
        if (paper) listOf(
            SpMaterialFilter.ALL, SpMaterialFilter.EXPERIMENTAL, SpMaterialFilter.MONOCHROME,
            SpMaterialFilter.FAVORITES, SpMaterialFilter.RECENT,
        ) else SpMaterialFilter.entries.filter { it != SpMaterialFilter.EXPERIMENTAL || catalog.any { s -> s.stock?.isExperimental == true } }
    }
    val words = remember(query) { SpStockSearch.tokens(query) }
    val favorites = if (filter == SpMaterialFilter.FAVORITES) memory.favorites.toList() else emptyList()
    val recent = if (filter == SpMaterialFilter.RECENT) memory.recent.toList() else emptyList()
    val offerDI = paper && host.digitalIntermediateAvailable
    val items = remember(catalog, words, filter, favorites, recent, offerDI) {
        val matches = catalog.filter {
            filter.includes(checkNotNull(it.stock), favorites, recent, it.entry?.balance) &&
                checkNotNull(it.search).matches(words)
        }
        buildList {
            if (paper && filter == SpMaterialFilter.ALL && words.isEmpty()) {
                add(StockBrowserEntry(
                    DIRECT, spS(R.string.sp_no_print_profile), spS(R.string.sp_scan_film_directly_sub),
                    SCAN_ART, SpGlyph.FILM,
                ))
                if (offerDI) add(StockBrowserEntry(
                    DI, spS(R.string.sp_digital_intermediate), "Cineon Log", DI_ART, SpGlyph.FILM_STACK,
                ))
            }
            addAll(if (filter == SpMaterialFilter.RECENT) matches.sortedBy { recent.indexOf(it.key) } else matches)
        }
    }
    val current = when {
        // An older combination must not mark a plain emulsion selected:
        // tapping that very emulsion is how to remove the old display grade.
        !paper && host.state.filmicLc -> ""
        !paper -> host.filmId
        host.scanFilm -> DIRECT
        host.digitalIntermediate -> DI
        else -> host.printId
    }
    val slide = paper && SpCatalog.stock(ctx, host.filmId)?.isPositive == true
    val grid = rememberLazyGridState()
    // Not saveable: every new photo or picker visit starts with packaging only.
    var photo by remember(paper, contact?.uri, slide) { mutableStateOf(false) }
    val proofs = if (photo && contact != null && !slide) {
        if (!enabled) ContactFrames(unavailable = true) else {
            val eligible = remember(items, paper, slide, host.filmId) {
                items.mapNotNullTo(mutableSetOf()) { item ->
                    item.stock?.id?.takeIf { !paper || (!slide && SilverPrint.canPair(host.filmId, it)) }
                }
            }
            contactProofs(contact, current, eligible, grid)
        }
    } else null
    val reduce = LocalSpReduceMotion.current
    val openedAt = remember { android.os.SystemClock.uptimeMillis() }
    val focus = LocalFocusManager.current
    fun closeSearch() {
        focus.clearFocus()
        searching = false
        query = ""
    }
    BackHandler(searching) { closeSearch() }

    BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = SpDesign.cardInset)) {
        val gap = 8.dp
        val width = maxWidth - SpDesign.contentInset * 2
        val scale = LocalDensity.current.fontScale
        val columns = ((width + gap) / (maxOf(140.dp, 114.dp * scale) + gap)).toInt()
        val canGrid = columns >= 2
        val categoryWidth = maxWidth - SpDesign.gutter * 2 - SpDesign.hitSize * (if (canGrid) 4 else 3)
        val sideRoom = categoryWidth + if (contact == null || slide) SpDesign.hitSize else 0.dp
        // The badge is a fixed icon. Reserve a useful menu hit area first;
        // exceptionally narrow split screens still have the Lab menu entry.
        val showLab = sideRoom >= 76.dp + SpDesign.hitSize
        val categoryRoom = sideRoom - if (showLab) SpDesign.hitSize else 0.dp
        val showCategoryCount = categoryRoom >= 124.dp * maxOf(1f, scale)
        val sheet = canGrid && memory.contactSheet
        val count = if (sheet) columns else 1
        val stacked = !sheet && width < 190.dp + 104.dp * scale
        // At 320 dp / large text the picture used to crowd the first
        // LAB card until its white balance disappeared below the fold.
        // Give the two short label lines priority over the artwork.
        val artWidth = when {
            sheet -> (width - gap * (count - 1)) / count - 16.dp
            stacked -> (width - 16.dp - gap - 92.dp * scale).coerceIn(72.dp, 112.dp)
            else -> 112.dp
        }

        // Opening on DI or direct scan should reveal that workflow, not the dormant paper.
        // A search starts from the top. An ordinary tap never scrolls the image away.
        LaunchedEffect(paper, filter, words, count) {
            val index = if (words.isEmpty()) items.indexOfFirst { it.key == current } else -1
            grid.scrollToItem(maxOf(0, index / count * count))
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize).padding(horizontal = SpDesign.gutter),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (searching) {
                    StockSearchField(paper, query, items.size, { query = it }, ::closeSearch)
                } else {
                    StockFilterButton(
                        filter, filters, items.size, Modifier.weight(1f),
                        showCount = showCategoryCount,
                        compactLab = categoryRoom < 100.dp * maxOf(1f, scale),
                    ) { filter = it }
                    LiquidToolbarRow(alignment = Alignment.CenterVertically) {
                        if (showLab) SpLabSwitch(filter == SpMaterialFilter.EXPERIMENTAL, Modifier.size(SpDesign.hitSize)) {
                            filter = if (filter == SpMaterialFilter.EXPERIMENTAL) SpMaterialFilter.ALL
                                     else SpMaterialFilter.EXPERIMENTAL
                        }
                        if (contact != null && !slide) SpChromeButton(
                            spS(if (photo) R.string.studio_show_boxes else R.string.studio_show_photo),
                            SpGlyph.PHOTO, selected = photo, enabled = photo || enabled,
                            modifier = Modifier.testTag("materials.photo-toggle")
                                .semantics { toggleableState = ToggleableState(photo) },
                        ) { photo = !photo }
                        val starred = filter == SpMaterialFilter.FAVORITES
                        SpChromeButton(
                            spS(if (starred) R.string.studio_show_all else R.string.studio_show_favorites),
                            if (starred) SpGlyph.STAR_FILL else SpGlyph.STAR, selected = starred,
                        ) { filter = if (starred) SpMaterialFilter.ALL else SpMaterialFilter.FAVORITES }
                        if (canGrid) SpChromeButton(
                            spS(if (sheet) R.string.studio_list_view else R.string.studio_sheet_view),
                            if (sheet) SpGlyph.LIST else SpGlyph.GRID, onClick = memory::toggleView,
                        )
                        SpChromeButton(spS(R.string.sp_search_materials), SpGlyph.SEARCH) { searching = true }
                    }
                }
            }
            if (proofs != null) {
                if (!paper && contact != null) {
                    val names = remember(items) { items.associate { it.key to it.title } }
                    val visible by remember(grid) { derivedStateOf {
                        val window = grid.layoutInfo
                        window.visibleItemsInfo.filter {
                            it.offset.y < window.viewportEndOffset && it.offset.y + it.size.height > window.viewportStartOffset
                        }.mapNotNull { it.key as? String }
                    } }
                    val plates = remember(proofs, names, visible, current) {
                        val ordered = visible.sortedBy { if (it == current) 0 else 1 }
                        val labels = ordered.mapNotNull { id -> names[id]?.let { id to it } }.toMap()
                        proofPlates(labels, proofs)
                    }
                    StudioProofTableEntry(plates, contact.revision, current, enabled && !grid.isScrollInProgress, contact::canUseNow) { id ->
                        val picked = catalog.firstOrNull { it.key == id }?.stock
                        if (picked != null) {
                            host.state.filmicLc = false
                            host.setFilm(picked)
                            memory.touch(picked.id)
                        }
                    }
                }
                Text(
                    spS(if (proofs.unavailable) R.string.studio_photo_paused else R.string.studio_photo_caption),
                    style = SpDesign.caption, color = tones.secondary,
                    modifier = Modifier.padding(horizontal = SpDesign.contentInset, vertical = 3.dp)
                        .testTag("materials.photo-caption"),
                )
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(count),
                state = grid,
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .testTag(if (sheet) "materials.contact-sheet" else "materials.vertical-list"),
                verticalArrangement = Arrangement.spacedBy(gap),
                horizontalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(
                    start = SpDesign.contentInset, end = SpDesign.contentInset, bottom = SpDesign.contentInset, top = 6.dp,
                ),
            ) {
                itemsIndexed(items, key = { _, item -> item.key }, contentType = { _, _ -> "stock" }) { index, item ->
                    val stock = item.stock
                    val compatible = !paper || stock == null || SilverPrint.canPair(host.filmId, stock.id)
                    val active = current == item.key
                    val savedItem = stock != null
                    val allowed = enabled && compatible && !(slide && stock != null)
                    val motion = if (reduce) Modifier else Modifier.animateItem(
                        fadeInSpec = SpMotion.easeOut(160),
                        placementSpec = SpMotion.smooth028(IntOffset.VisibilityThreshold),
                        fadeOutSpec = SpMotion.easeOut(120),
                    )
                    StockBrowserTile(
                        item = item, sheet = sheet, stacked = stacked, artWidth = artWidth,
                        photo = if (allowed) proofs?.images?.get(item.key) else null,
                        detail = when {
                            !compatible -> spS(R.string.sp_bw_paper_only)
                            else -> item.detail
                        },
                        active = active, favorite = savedItem && item.key in memory.favorites,
                        enabled = allowed, modifier = motion.spListEntrance(index, openedAt, reduce),
                        onInfo = if (stock != null) ({ noteId = stock.id }) else null,
                        onFavorite = if (savedItem) ({ memory.toggleFavorite(item.key) }) else null,
                        onPick = {
                            if (allowed && !active) {
                                when (item.key) {
                                    DIRECT -> host.setPaper(null)
                                    DI -> host.setDigitalIntermediate()
                                    else -> {
                                        val picked = checkNotNull(stock)
                                        if (paper) host.setPaper(picked) else {
                                            host.state.filmicLc = false
                                            host.setFilm(picked)
                                        }
                                        memory.touch(picked.id)
                                    }
                                }
                            }
                        },
                    )
                }
                if (items.isEmpty()) item("empty", span = { GridItemSpan(maxLineSpan) }) {
                    val message = when {
                        query.isNotBlank() -> R.string.sp_no_materials_match
                        filter == SpMaterialFilter.FAVORITES -> R.string.studio_no_favorites
                        filter == SpMaterialFilter.RECENT -> R.string.studio_no_recents
                        else -> R.string.sp_no_materials_match
                    }
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(spS(message), style = SpDesign.parameter, color = tones.secondary)
                        SpTextAction(spS(R.string.studio_filter_clear), color = tones.accent) {
                            filter = SpMaterialFilter.ALL
                            closeSearch()
                        }
                    }
                }
            }
        }
    }
}
