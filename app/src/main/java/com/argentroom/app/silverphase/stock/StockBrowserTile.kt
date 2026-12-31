/*
 * Argentroom — adaptive film / print contact sheet. GPL-3.0-or-later.
 * Bundled CC BY-SA packaging by default; optional in-memory proofs use the selected photo.
 * Only a deliberate, new stock selection changes the render state.
 */
package com.argentroom.app.silverphase

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R

@Composable
internal fun StockBrowserTile(
    item: StockBrowserEntry,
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
    onInfo: (() -> Unit)?,
    onPick: () -> Unit,
) {
    val tones = LocalStockDeskTones.current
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
            item.title, style = SpDesign.sectionTitle.copy(lineBreak = LineBreak.Heading, lineHeight = 18.sp), color = if (enabled) tones.primary else tones.secondary,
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
            Text(grade, style = SpDesign.help, color = tones.accent)
            Text(medium.joinToString(" · "), style = SpDesign.help, color = tones.secondary)
        } else {
            Text(metadata, style = SpDesign.help.copy(lineBreak = LineBreak.Heading), color = tones.secondary)
        }
    }

    Column(modifier.fillMaxWidth().spPressFeedback(press, enabled, .98f).spBrowserSelectionAnimated(active, ink = tones.primary, accent = tones.accent)) {
      // Grid actions sit below the artwork; in a list the rail sits beside the metadata.
      // No badge covers the printed label. The horizontal grid footer shares space with the star.
        val star: @Composable () -> Unit = {
            if (onFavorite != null) {
                val label = spS(R.string.sp_item_desc, action, item.title)
                Box(
                    Modifier.size(SpDesign.hitSize).testTag("favorite." + item.key)
                        .semantics { contentDescription = label; toggleableState = ToggleableState(favorite) }
                        .spPressable(enabled = enabled, onClick = onFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    SpGlyphIcon(
                        if (favorite) SpGlyph.STAR_FILL else SpGlyph.STAR,
                        if (!enabled) tones.muted else if (favorite) tones.accent else tones.secondary,
                        Modifier.size(18.dp),
                    )
                }
            }
        }
      Box(Modifier.fillMaxWidth().then(if (onInfo != null && !sheet) Modifier.heightIn(min = SpDesign.hitSize * 2) else Modifier)) {
        Column(
            target.padding(8.dp).clearAndSetSemantics {},
            verticalArrangement = Arrangement.spacedBy(if (sheet) 8.dp else 4.dp),
        ) {
            when {
                sheet -> {
                    cover()
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 36.dp)
                            .padding(start = 2.dp, end = 2.dp),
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
                    Row(Modifier.padding(end = if (onInfo != null) 42.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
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
        if (!sheet) {
            Column(Modifier.align(Alignment.CenterEnd), horizontalAlignment = Alignment.CenterHorizontally) {
                star()
                if (stock != null && onInfo != null) StockNoteButton(stock, onClick = onInfo)
            }
        }
      }
      if (sheet && (onInfo != null || onFavorite != null)) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp),
              horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              if (stock != null && onInfo != null) StockNoteButton(stock, onClick = onInfo) else Spacer(Modifier.size(SpDesign.hitSize))
              star()
          }
      }
    }
}

@Composable
private fun SelectedMark(active: Boolean, modifier: Modifier) {
    val tones = LocalStockDeskTones.current
    SpPopIn(active, modifier) {
        Box(Modifier.size(15.dp).background(tones.accent, CircleShape), contentAlignment = Alignment.Center) {
            SpGlyphIcon(SpGlyph.CHECK, tones.onAccent, Modifier.size(11.dp))
        }
    }
}
