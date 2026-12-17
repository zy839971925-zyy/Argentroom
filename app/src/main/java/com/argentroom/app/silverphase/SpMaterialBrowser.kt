/*
 * Argentroom — adaptive film / print contact sheet. GPL-3.0-or-later.
 * Bundled CC BY-SA packaging by default; optional in-memory proofs use the selected photo.
 * Only a deliberate, new stock selection changes the render state.
 */
package com.argentroom.app.silverphase

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.look.ContactFrames
import com.argentroom.app.look.LiveContact
import com.argentroom.app.look.LcPreset
import com.argentroom.app.look.SilverPrint
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.look.StockEntry

private const val DIRECT = "special.scan"
private const val DI = "special.di"

private data class BrowserItem(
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
) {
    val ctx = LocalContext.current
    var query by rememberSaveable(paper) { mutableStateOf("") }
    var searching by rememberSaveable(paper) { mutableStateOf(false) }
    var filter by rememberSaveable(paper) { mutableStateOf(SpMaterialFilter.ALL) }
    val catalog = remember(ctx, paper) {
        val stocks = if (paper) SpCatalog.papers(ctx) else SpCatalog.films(ctx)
        stocks.map { s ->
            val entry = StockCatalog.entry(ctx, s.id)
            val description = listOfNotNull(s.mediumAndSpeed(entry), s.balanceLabel(entry)).joinToString(" · ")
            BrowserItem(
                s.id, s.name, description, s.coverAsset, if (paper) SpGlyph.PHOTO else SpGlyph.FILM,
                s, entry, SpStockSearch(
                    s.id, s.name, s.speedLabel, s.isPaper, s.isPositive, s.isMonochrome, entry?.balance,
                    printFilm = entry?.kind == "print_film", motion = entry?.groupId == "motion_picture_negative",
                ),
            )
        }
    }
    // A preset is not a physical stock: never list it in speed, polarity or
    // illuminant filters, and never invent a vendor or spectral-accuracy grade.
    val lc = remember(catalog, paper) {
        if (paper || catalog.none { it.key == LcPreset.BASE && it.stock?.isPositive == true }) null
        else BrowserItem(
            LcPreset.CARD, spS(R.string.camera_drive_lc), spS(R.string.lab_lc_recipe), LC_ART, SpGlyph.FILM,
        )
    }
    val lcAllowed = lc != null && LcPreset.supported(host.state)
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
    val items = remember(catalog, words, filter, favorites, recent, offerDI, lc) {
        val matches = catalog.filter {
            filter.includes(checkNotNull(it.stock), favorites, recent, it.entry?.balance) &&
                checkNotNull(it.search).matches(words)
        }
        buildList {
            if (paper && filter == SpMaterialFilter.ALL && words.isEmpty()) {
                add(BrowserItem(
                    DIRECT, spS(R.string.sp_no_print_profile), spS(R.string.sp_scan_film_directly_sub),
                    SCAN_ART, SpGlyph.FILM,
                ))
                if (offerDI) add(BrowserItem(
                    DI, spS(R.string.sp_digital_intermediate), "Cineon Log", DI_ART, SpGlyph.FILM_STACK,
                ))
            }
            val showPreset = lc != null && when (filter) {
                SpMaterialFilter.ALL, SpMaterialFilter.EXPERIMENTAL -> true
                SpMaterialFilter.FAVORITES -> lc.key in favorites
                SpMaterialFilter.RECENT -> lc.key in recent
                else -> false
            }
            val results = if (showPreset && lcMatches(lc.title, words)) {
                matches.toMutableList().apply {
                    // First contact row in Lab, after all native profiles in All.
                    add(if (filter == SpMaterialFilter.EXPERIMENTAL) minOf(1, size) else size, lc)
                }
            } else matches
            addAll(if (filter == SpMaterialFilter.RECENT) results.sortedBy { recent.indexOf(it.key) } else results)
        }
    }
    val current = when {
        !paper && LcPreset.selected(host.state) -> LcPreset.CARD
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
            val eligible = remember(items, paper, slide, host.filmId, lcAllowed) {
                items.mapNotNullTo(mutableSetOf()) { item ->
                    if (item.key == LcPreset.CARD && lcAllowed) item.key
                    else item.stock?.id?.takeIf { !paper || (!slide && SilverPrint.canPair(host.filmId, it)) }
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
        val gap = 10.dp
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
                    SearchField(paper, query, items.size, { query = it }, ::closeSearch)
                } else {
                    CategoryButton(
                        filter, filters, items.size, Modifier.weight(1f),
                        showCount = showCategoryCount,
                        compactLab = categoryRoom < 100.dp * maxOf(1f, scale),
                    ) { filter = it }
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
            if (proofs != null) {
                Text(
                    spS(if (proofs.unavailable) R.string.studio_photo_paused else R.string.studio_photo_caption),
                    style = SpDesign.caption, color = SpStyle.secondary,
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
                    start = SpDesign.contentInset, end = SpDesign.contentInset, bottom = SpDesign.gutter, top = 2.dp,
                ),
            ) {
                itemsIndexed(items, key = { _, item -> item.key }, contentType = { _, _ -> "stock" }) { index, item ->
                    val stock = item.stock
                    val compatible = !paper || stock == null || SilverPrint.canPair(host.filmId, stock.id)
                    val active = current == item.key
                    val preset = item.key == LcPreset.CARD
                    val savedItem = stock != null || preset
                    val allowed = enabled && compatible && !(slide && stock != null) && (!preset || lcAllowed)
                    val motion = if (reduce) Modifier else Modifier.animateItem(
                        fadeInSpec = SpMotion.easeOut(160),
                        placementSpec = SpMotion.smooth028(IntOffset.VisibilityThreshold),
                        fadeOutSpec = SpMotion.easeOut(120),
                    )
                    MaterialTile(
                        item = item, sheet = sheet, stacked = stacked, artWidth = artWidth,
                        photo = if (allowed) proofs?.images?.get(item.key) else null,
                        detail = when {
                            preset && !lcAllowed -> spS(R.string.lab_filmic_inactive)
                            !compatible -> spS(R.string.sp_bw_paper_only)
                            else -> item.detail
                        },
                        active = active, favorite = savedItem && item.key in memory.favorites,
                        enabled = allowed, modifier = motion.spListEntrance(index, openedAt, reduce),
                        onFavorite = if (savedItem) ({ memory.toggleFavorite(item.key) }) else null,
                        onPick = {
                            if (allowed && !active) {
                                when (item.key) {
                                    DIRECT -> host.setPaper(null)
                                    DI -> host.setDigitalIntermediate()
                                    LcPreset.CARD -> {
                                        val base = SpCatalog.stock(ctx, LcPreset.BASE)
                                        if (base?.isPositive == true && LcPreset.supported(host.state)) {
                                            host.setFilm(base)
                                            host.state.scanFilm = true
                                            host.state.digitalIntermediate = false
                                            host.state.filmicLc = true
                                            memory.touch(item.key)
                                        }
                                    }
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
                        Text(spS(message), style = SpDesign.parameter, color = SpStyle.secondary)
                        SpTextAction(spS(R.string.studio_filter_clear), color = SpStyle.accent) {
                            filter = SpMaterialFilter.ALL
                            closeSearch()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryButton(
    filter: SpMaterialFilter,
    filters: List<SpMaterialFilter>,
    count: Int,
    modifier: Modifier,
    showCount: Boolean,
    compactLab: Boolean,
    select: (SpMaterialFilter) -> Unit,
) {
    val overlay = LocalSpOverlay.current
    var origin by remember { mutableStateOf<SpOrigin?>(null) }
    var menu by remember { mutableStateOf(false) }
    val reduce = LocalSpReduceMotion.current
    val description = spS(R.string.sp_material_category)
    val state = filter.title + ", " + spS(R.string.studio_shown_count, count)
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize)
                .spOriginOf({ origin = it }, radiusPx = 0f)
                .spPressable(pressedScale = .98f) {
                    val bounds = origin
                    if (overlay != null && bounds != null) {
                        overlay.showMenu(bounds, filters.map {
                            SpMenuItem(it.title, checked = it == filter) { select(it) }
                        })
                    } else menu = true
                }
                .semantics { contentDescription = description; stateDescription = state }
                .padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            AnimatedContent(
                targetState = filter, modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics {},
                transitionSpec = spSwapTransition(reduce), label = "materialCategory",
            ) {
                // The full explanation stays in the menu and accessibility state.
                val lab = it == SpMaterialFilter.EXPERIMENTAL
                Text(
                    when {
                        !lab -> it.title
                        compactLab -> spS(R.string.lab_compact)
                        else -> it.title.substringBefore(" · ")
                    },
                    style = SpDesign.sectionTitle, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SpGlyphIcon(SpGlyph.CHEVRON_DOWN, SpStyle.primary, Modifier.size(12.dp))
            if (showCount && LocalDensity.current.fontScale <= 1.3f) {
                Text(
                    count.toString(), style = SpDesign.label, color = SpStyle.secondary,
                    modifier = Modifier.clearAndSetSemantics {}.background(SpStyle.well, CircleShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        if (menu) DropdownMenu(true, { menu = false }, containerColor = SpStyle.menuSurface) {
            for (option in filters) DropdownMenuItem(
                text = { Text(option.title, color = SpStyle.primary, style = SpDesign.parameter) },
                leadingIcon = {
                    Box(Modifier.size(14.dp)) {
                        if (option == filter) SpGlyphIcon(SpGlyph.CHECK, SpStyle.primary, Modifier.size(14.dp))
                    }
                },
                onClick = { select(option); menu = false },
            )
        }
    }
}

@Composable
private fun RowScope.SearchField(
    paper: Boolean,
    query: String,
    count: Int,
    update: (String) -> Unit,
    close: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    SpChromeButton(spS(R.string.sp_done), SpGlyph.BACK, onClick = close)
    BasicTextField(
        query, update, singleLine = true, textStyle = SpDesign.parameter.copy(color = SpStyle.primary),
        cursorBrush = SolidColor(SpStyle.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }),
        modifier = Modifier.weight(1f).heightIn(min = SpDesign.hitSize)
            .focusRequester(focus).semantics { contentDescription = spS(R.string.sp_search_materials) },
        decorationBox = { input ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(
                    spS(if (paper) R.string.studio_search_paper else R.string.studio_search_film),
                    style = SpDesign.parameter, color = SpStyle.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                input()
            }
        },
    )
    val result = spS(R.string.studio_shown_count, count)
    Text(count.toString(), style = SpDesign.label, color = SpStyle.secondary,
        modifier = Modifier.padding(horizontal = 6.dp).clearAndSetSemantics { contentDescription = result })
    if (query.isNotEmpty()) SpChromeButton(spS(R.string.sp_clear_search), SpGlyph.CLOSE) {
        update("")
        focus.requestFocus()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun MaterialTile(
    item: BrowserItem,
    sheet: Boolean,
    stacked: Boolean,
    artWidth: Dp,
    photo: ImageBitmap?,
    detail: String,
    active: Boolean,
    favorite: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onFavorite: (() -> Unit)?,
    onPick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val studioTouch = rememberSpHaptics()
    val action = spS(if (favorite) R.string.sp_remove_favorite else R.string.sp_add_favorite)
    val description = spS(R.string.sp_item_desc, item.title, detail)
    val proofLabel = if (photo != null) spS(R.string.studio_photo_proof) else null
    // The complete negative/positive, speed and illuminant are always spoken. Use a
    // shorter second line for colour negatives when the artwork occupies a grid cell.
    val stock = item.stock
    val metadata = if (sheet && stock != null && stock.isFilm && !stock.isMonochrome && !stock.isPositive && !stock.isExperimental) {
        listOfNotNull(stock.speedLabel, stock.balanceLabel(item.entry)).joinToString(" · ").ifEmpty { detail }
    } else detail
    val target = Modifier.fillMaxWidth()
        .combinedClickable(
            interactionSource = press, indication = null, enabled = enabled, role = Role.RadioButton,
            onLongClickLabel = if (onFavorite != null) action else null, onLongClick = onFavorite,
            onClick = {
                if (!active && enabled) {
                    studioTouch.select()
                    onPick()
                }
            },
        )
        .semantics {
            contentDescription = description
            selected = active
            if (proofLabel != null) stateDescription = proofLabel
        }
        .testTag("material." + item.key)
    val cover: @Composable () -> Unit = {
        val artwork = if (sheet) Modifier.fillMaxWidth() else Modifier.width(artWidth)
        Box(artwork.aspectRatio(SpDesign.materialArtworkAspect)) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(7.dp))) {
                SpCover(item.cover, item.glyph, Modifier.fillMaxSize(), reqWidth = artWidth)
                if (photo != null) SpContactProof(photo)
            }
            // Put the tick in the frame, not over the first letters of a
            // manufacturer. The same corner works on a stacked large-type card.
            SelectedMark(active, Modifier.align(Alignment.TopStart).offset(x = (-7).dp, y = (-7).dp))
        }
    }
    val title: @Composable () -> Unit = {
        Text(
            item.title, style = SpDesign.sectionTitle.copy(lineBreak = LineBreak.Heading), color = if (enabled) SpStyle.primary else SpStyle.secondary,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
    val details: @Composable () -> Unit = {
        // The LAB cover already identifies the section. Keep the grade and
        // material on separate lines rather than breaking a word in the
        // middle. TalkBack still receives the full localized description.
        val grade = if ((sheet || stacked) && enabled && stock?.isExperimental == true) stock.evidence() else null
        if (grade != null && stock != null) {
            val medium = listOfNotNull(stock.mediumLabel(item.entry), stock.balanceLabel(item.entry))
            Text(grade, style = SpDesign.help, color = SpStyle.accent)
            Text(medium.joinToString(" · "), style = SpDesign.help, color = SpStyle.secondary)
        } else {
            val line = if (sheet && enabled && item.key == LcPreset.CARD)
                metadata.replaceFirst(" · ", "\n") else metadata
            Text(line, style = SpDesign.help.copy(lineBreak = LineBreak.Heading), color = SpStyle.secondary)
        }
    }

    Box(modifier.fillMaxWidth().spPressFeedback(press, enabled, .98f).spBrowserSelectionAnimated(active)) {
        Column(
            target.padding(8.dp).clearAndSetSemantics {},
            verticalArrangement = Arrangement.spacedBy(if (sheet) 7.dp else 4.dp),
        ) {
            when {
                sheet -> {
                    cover()
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 36.dp)
                            .padding(start = 2.dp, end = if (onFavorite != null) 39.dp else 2.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        title()
                        details()
                    }
                }
                stacked -> {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(end = if (onFavorite != null) 42.dp else 0.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { title() }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        cover()
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { details() }
                    }
                }
                else -> Row(
                    Modifier.fillMaxWidth().padding(end = if (onFavorite != null) 42.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    cover()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        title()
                        details()
                    }
                }
            }
        }
        // Independent 48dp sibling, not a nested clickable: the star never applies a look.
        if (onFavorite != null) {
            val label = spS(R.string.sp_item_desc, action, item.title)
            Box(
                Modifier.align(when {
                    sheet -> Alignment.BottomEnd
                    stacked -> Alignment.TopEnd
                    else -> Alignment.CenterEnd
                })
                    .size(SpDesign.hitSize).testTag("favorite." + item.key)
                    .semantics { contentDescription = label; toggleableState = ToggleableState(favorite) }
                    .spPressable(enabled = enabled, onClick = onFavorite),
                contentAlignment = Alignment.Center,
            ) {
                SpGlyphIcon(
                    if (favorite) SpGlyph.STAR_FILL else SpGlyph.STAR,
                    if (!enabled) SpStyle.muted else if (favorite) SpStyle.accent else SpStyle.secondary,
                    Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SelectedMark(active: Boolean, modifier: Modifier) {
    SpPopIn(active, modifier) {
        Box(Modifier.size(15.dp).background(SpStyle.accent, CircleShape), contentAlignment = Alignment.Center) {
            SpGlyphIcon(SpGlyph.CHECK, SpStyle.ink, Modifier.size(11.dp))
        }
    }
}

private fun lcMatches(title: String, words: List<String>): Boolean {
    if (words.isEmpty()) return true
    val fields = SpStockSearch.tokens(title) + listOf(
        "leica", "lcstandard", "filmic", "徕卡仿色", "film", "lab", "filmlab", "实验室", "preset", "预设",
    )
    return words.all { word -> word.isNotEmpty() && fields.any { word in it } }
}
