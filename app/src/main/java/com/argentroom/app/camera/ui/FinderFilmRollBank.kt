// SPDX-License-Identifier: GPL-3.0-or-later
// Film-roll mounting, favorites, search and remembered browsing position.
@file:JvmName("SpCameraControlsKt")
@file:JvmMultifileClass

package com.argentroom.app.camera

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.look.LcPreset
import com.argentroom.app.silverphase.LC_ART
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpCover
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStock
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.StockNoteButton
import com.argentroom.app.silverphase.StockNoteDialog
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.silverphase.spBrowserSelectionAnimated
import com.argentroom.app.silverphase.spPressable
import kotlin.math.max

@Composable
internal fun FilmButton(
    stock: SpStock?, open: Boolean, enabled: Boolean, rotation: Float,
    filmicLc: Boolean = false, onClick: () -> Unit,
) {
    val title = stringResource(R.string.spcam_choose_film)
    val name = stock?.name ?: stringResource(R.string.spcam_film_label)
    val face = if (filmicLc) LC_ART else stock?.coverAsset
    val caption = if (filmicLc) stringResource(R.string.camera_drive_lc) else name
    val chosen = if (filmicLc) caption + " · " + stringResource(R.string.camera_drive_lc_on) else caption
    Column(
        Modifier
            .widthIn(min = 64.dp, max = 104.dp)
            .clip(RoundedCornerShape(10.dp))
            .spPressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = title; stateDescription = chosen },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp, 44.dp), contentAlignment = Alignment.Center) {
            if (face != null) {
                CameraMemo(face, open, enabled, rotation)
            } else {
                SpGlyphIcon(SpGlyph.FILM, SpStyle.muted, Modifier.size(SpDesign.glyphSize).rotate(rotation))
            }
            if (filmicLc) {
                Text(
                    "LC", color = SpStyle.ink, fontWeight = FontWeight.Bold, fontSize = 9.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(4.dp))
                        .background(SpStyle.accent).padding(horizontal = 3.dp),
                )
            }
        }
        Text(
            caption, style = SpDesign.caption, color = SpStyle.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

internal val CameraCardLineStyle = androidx.compose.ui.text.style.LineHeightStyle(
    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
)
internal val CameraCardTitle = SpDesign.cardTitle.copy(
    lineHeight = 14.sp, lineHeightStyle = CameraCardLineStyle,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
)
internal val CameraCardCaption = SpDesign.caption.copy(
    lineHeight = 12.sp, lineHeightStyle = CameraCardLineStyle,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
)

/** Remember a *browsed* card, not the mounted emulsion. A removed favorite must
 * never accidentally resolve to the unrelated stock at its old numeric position. */
internal data class RollBankOrigin(val group:Int,val first:String,val next:String,val offset:Int) {
    companion object {
        val None=RollBankOrigin(0,"","",0)
        val Saver=androidx.compose.runtime.saveable.listSaver<RollBankOrigin,Any>(
            save={listOf(it.group,it.first,it.next,it.offset)},
            restore={RollBankOrigin(it[0] as Int,it[1] as String,it[2] as String,it[3] as Int)})
        fun capture(group:Int,list:LazyListState):RollBankOrigin {
            val visible=list.layoutInfo.visibleItemsInfo
            val start=list.firstVisibleItemIndex
            val first=visible.find{it.index==start}?.key as? String ?: return None
            return RollBankOrigin(group,first,visible.find{it.index==start+1}?.key as? String ?: "",
                list.firstVisibleItemScrollOffset)
        }
    }
}

@Composable
internal fun FilmStrip(
    films: List<SpStock>, selectedId: String, filmicLc: Boolean = false, enabled: Boolean = true,
    favorites: List<String> = emptyList(), recent: List<String> = emptyList(),
    onLook: (() -> Unit)? = null, onPick: (SpStock) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var starred by remember(ctx) { mutableStateOf(favorites) }
    androidx.compose.runtime.DisposableEffect(ctx) {
        val unsubscribe=com.argentroom.app.silverphase.SpMaterialMemory.watchFavorites(ctx) { starred=it }
        onDispose { unsubscribe() }
    }
    val toggleStar:(String)->Unit=remember(ctx) {{
        id -> com.argentroom.app.silverphase.SpMaterialMemory.toggleStoredFavorite(ctx,id); Unit
    }}
    var group by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(R.string.sp_filter_all) }
    var onlyStars by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val shownGroup = if (onlyStars) R.string.sp_filter_favorites else group
    var findRoll by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled) { if(!enabled)findRoll=false }
    val rail=rememberScrollState()
    val stockList=rememberLazyListState()
    var origin by androidx.compose.runtime.saveable.rememberSaveable(stateSaver=RollBankOrigin.Saver) {
        mutableStateOf(RollBankOrigin.None)
    }
    var pickedInSearch by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val groups = remember(films, starred, recent, onLook != null) {
        cameraRollBanks(films, starred, recent, onLook != null)
    }
    // A single always-visible star replaces the conditional off-screen tab.
    val tabs = remember(groups) {groups.keys.filter { it!=R.string.sp_filter_favorites }}
    val reduce = LocalSpReduceMotion.current
    val widths = remember(tabs) { mutableStateMapOf<Int, Int>() }
    var viewport by remember { mutableIntStateOf(0) }
    val gutter = with(LocalDensity.current) { 8.dp.roundToPx() }
    // A tap near an edge reveals only the missing part of the tab. Never
    // move the bank during a roll change, fling or finder gesture.
    LaunchedEffect(group, onlyStars, rail.maxValue, widths.toMap(), viewport) {
        if (onlyStars || group !in tabs || viewport <= 0 || widths.size != tabs.size || rail.maxValue !in 1 until Int.MAX_VALUE) {
            return@LaunchedEffect
        }
        val start = tabs.takeWhile { it != group }.sumOf { widths.getValue(it) }
        val span = (widths[group] ?: return@LaunchedEffect) + 2 * gutter
        val target = cameraTabOffset(rail.value, viewport, start, span)
        if (rail.value != target) {
            if (reduce) rail.scrollTo(target) else rail.animateScrollTo(target, SpMotion.easeOut(150))
        }
    }
    val studioTouch = rememberSpHaptics()
    val searching=findRoll && enabled
    com.argentroom.app.silverphase.SpSingleLivePane(searching,if(searching)1 else 0,reduce,
        distance=10.dp,contentModifier=Modifier.fillMaxWidth()) { showingSearch ->
        if (showingSearch) {
            CameraRollSearchPanel(films,if(filmicLc)LcPreset.CARD else selectedId,
                offerLook=onLook!=null && films.any{it.id==LcPreset.BASE && it.isPositive},
                favorites=starred,onlyStars=onlyStars,onFilter={onlyStars=!onlyStars},onStar=toggleStar,
                onDismiss={findRoll=false},onPick={pickedInSearch=it.id;onPick(it)},
                onLook=onLook?.let { pick -> {pickedInSearch=LcPreset.CARD;pick()} })
            return@SpSingleLivePane
        }
        Column {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
              Row(
                Modifier.weight(1f).onSizeChanged { viewport = it.width }.horizontalScroll(rail)
                    .padding(horizontal = 8.dp),
              ) {
                for (id in tabs) {
                    val active = id == shownGroup
                    val length = animateFloatAsState(
                        if (active) 1f else 0f,
                        if (reduce) SpMotion.snap() else SpMotion.easeOut(175),
                        label = "bankIndex",
                    )
                    val accent = if (enabled) SpStyle.accent else SpStyle.muted
                    Box(
                        Modifier.widthIn(min = SpDesign.hitSize).heightIn(min = SpDesign.hitSize)
                            .onSizeChanged { widths[id] = it.width }
                            .spPressable(enabled = enabled, role = Role.Tab) {
                                if (!active) {
                                    group = id
                                    origin=RollBankOrigin.None; pickedInSearch=null
                                    onlyStars = false
                                    studioTouch.select()
                                }
                            }
                            .semantics { selected = active }
                            .drawBehind {
                                val radius = 10.dp.toPx() * length.value
                                val y = size.height - 3.dp.toPx()
                                if (radius > 0f) drawLine(
                                    accent, Offset(center.x - radius, y), Offset(center.x + radius, y),
                                    2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                            }.padding(horizontal = 11.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(id), style = SpDesign.label,
                            color = if (active) accent else if (enabled) SpStyle.secondaryText else SpStyle.muted,
                        )
                    }
                }
              }
              FavoriteRollFilter(onlyStars, enabled) {
                  origin=RollBankOrigin.None; pickedInSearch=null
                  onlyStars = !onlyStars
                  studioTouch.select()
              }
              SpChromeButton(stringResource(R.string.camera_roll_search_title), SpGlyph.SEARCH,
                  enabled = enabled, tint = if (enabled) SpStyle.secondaryText else SpStyle.muted) {
                  origin=RollBankOrigin.capture(shownGroup,stockList); pickedInSearch=null
                  studioTouch.select(); findRoll = true
              }
            }
            val bank = groups[shownGroup] ?: CameraRollBank(if(onlyStars) emptyList() else films)
            if(onlyStars && bank.films.isEmpty() && bank.look<0) Text(
                stringResource(R.string.studio_no_favorites),style=SpDesign.help,color=SpStyle.secondaryText,
                modifier=Modifier.padding(horizontal=16.dp,vertical=12.dp),
            ) else FilmBank(
                bank.films, if (filmicLc) LcPreset.CARD else selectedId,
                enabled, bank.look, onLook, onPick, starred, toggleStar, shownGroup,
                state=stockList,origin=origin.takeIf{it.group==shownGroup},revealId=pickedInSearch,
            )
        }
    }
}

@Composable
internal fun FavoriteRollFilter(onlyStars:Boolean,enabled:Boolean,onClick:()->Unit) {
    SpChromeButton(stringResource(if(onlyStars) R.string.studio_show_all else R.string.studio_show_favorites),
        if(onlyStars) SpGlyph.STAR_FILL else SpGlyph.STAR,
        Modifier.testTag("camera.roll.filter.favorites").semantics {
            toggleableState=androidx.compose.ui.state.ToggleableState(onlyStars)
        },selected=onlyStars,enabled=enabled,onClick=onClick)
}

@Composable
internal fun FilmBank(
    films: List<SpStock>, selectedId: String, enabled: Boolean, lcIndex: Int,
    onLook: (() -> Unit)?, onPick: (SpStock) -> Unit,
    favorites:List<String> = emptyList(), onStar:((String)->Unit)?=null, bankKey:Any?=null,
    state:LazyListState=rememberLazyListState(),origin:RollBankOrigin?=null,revealId:String?=null,
) {
    // Make the stock identity legible (Velvia 100 vs 100F etc.). Let the
    // title wrap and give larger type more width instead of truncating the model.
    val cardWidth=104.dp * LocalDensity.current.fontScale.coerceIn(1f,1.64f)
    var noteId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    noteId?.let { id -> films.firstOrNull { it.id == id }?.let { StockNoteDialog(it) { noteId = null } } }
    val rows = remember(films, lcIndex) {
        buildList<SpStock?> {
            addAll(films)
            // A key for the UI only, never an invented spectral stock.
            if (lcIndex >= 0) add(lcIndex, null)
        }
    }
    LaunchedEffect(bankKey, rows.isEmpty()) {
        if(rows.isEmpty()) return@LaunchedEffect
        fun index(id:String?)=if(id.isNullOrEmpty()) -1 else rows.indexOfFirst { (it?.id ?: LcPreset.CARD)==id }
        val picked=index(revealId)
        val first=index(origin?.first)
        val neighbor=index(origin?.next)
        when {
            picked>=0 -> state.scrollToItem((picked-1).coerceAtLeast(0))
            first>=0 -> state.scrollToItem(first,origin?.offset ?: 0)
            neighbor>=0 -> state.scrollToItem(neighbor)
            else -> state.scrollToItem((index(selectedId)-1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().heightIn(min = SpDesign.cardHeight + 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        items(rows, key = { it?.id ?: LcPreset.CARD }) { stock ->
            val selected = (stock?.id ?: LcPreset.CARD) == selectedId
            val title = stock?.name ?: stringResource(R.string.camera_drive_lc)
            val label = stock?.name ?: stringResource(R.string.lab_filmic)
            val caption = if (stock == null) "Provia 100F · LC"
                else stock.speedLabel ?: if (stock.isExperimental) "Film Lab" else ""
            val note = if (stock == null) stringResource(R.string.lab_lc_recipe) else caption
            Row(Modifier.spBrowserSelectionAnimated(selected), verticalAlignment = Alignment.CenterVertically) {
              Column(
                Modifier
                    .width(cardWidth)
                    .heightIn(min = SpDesign.cardHeight)
                    .then(androidx.compose.ui.Modifier.testTag("camera.roll.${stock?.id ?: LcPreset.CARD}"))
                    .spPressable(enabled = enabled, role = Role.RadioButton) {
                        if (!selected) {
                            if (stock == null) onLook?.invoke() else onPick(stock)
                        }
                    }
                    .semantics {
                        contentDescription = label
                        this.selected = selected
                        if (note.isNotEmpty()) stateDescription = note
                    }
                    .padding(SpDesign.cardInset),
            ) {
                SpCover(
                    stock?.coverAsset ?: LC_ART, SpGlyph.FILM,
                    Modifier.fillMaxWidth().height(SpDesign.artworkHeight).clip(RoundedCornerShape(SpDesign.artworkRadius)),
                    reqWidth = 96.dp,
                )
                Text(
                    title, style = CameraCardTitle,
                    modifier = Modifier.padding(top = 4.dp).fillMaxWidth(),
                )
                Text(
                    caption, style = CameraCardCaption, color = SpStyle.secondaryText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                    modifier = Modifier.fillMaxWidth(),
                )
              }
              Column(horizontalAlignment=Alignment.CenterHorizontally) {
                if (onStar != null) {
                    val id=stock?.id ?: LcPreset.CARD
                    val favored=id in favorites
                    val action=stringResource(if(favored) R.string.sp_remove_favorite else R.string.sp_add_favorite)
                    SpChromeButton("$action · $label",if(favored)SpGlyph.STAR_FILL else SpGlyph.STAR,
                        Modifier.testTag("camera.roll.star.$id").semantics {
                            toggleableState=androidx.compose.ui.state.ToggleableState(favored)
                        },selected=favored,enabled=enabled,glyphSize=18.dp) { onStar(id) }
                }
                if (stock != null) StockNoteButton(stock) { noteId = stock.id }
              }
            }
        }
    }
}
