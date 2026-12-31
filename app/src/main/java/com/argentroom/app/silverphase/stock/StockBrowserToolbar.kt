/*
 * Argentroom — adaptive film / print contact sheet. GPL-3.0-or-later.
 * Bundled CC BY-SA packaging by default; optional in-memory proofs use the selected photo.
 * Only a deliberate, new stock selection changes the render state.
 */
package com.argentroom.app.silverphase

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.R

@Composable
internal fun StockFilterButton(
    filter: SpMaterialFilter,
    filters: List<SpMaterialFilter>,
    count: Int,
    modifier: Modifier,
    showCount: Boolean,
    compactLab: Boolean,
    select: (SpMaterialFilter) -> Unit,
) {
    val tones = LocalStockDeskTones.current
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
                    style = SpDesign.sectionTitle, color = tones.primary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SpGlyphIcon(SpGlyph.CHEVRON_DOWN, tones.primary, Modifier.size(12.dp))
            if (showCount && LocalDensity.current.fontScale <= 1.3f) {
                Text(
                    count.toString(), style = SpDesign.label, color = tones.secondary,
                    modifier = Modifier.clearAndSetSemantics {}.background(tones.well, CircleShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        if (menu) DropdownMenu(true, { menu = false }, containerColor = tones.menu) {
            for (option in filters) DropdownMenuItem(
                text = { Text(option.title, color = tones.primary, style = SpDesign.parameter) },
                leadingIcon = {
                    Box(Modifier.size(14.dp)) {
                        if (option == filter) SpGlyphIcon(SpGlyph.CHECK, tones.primary, Modifier.size(14.dp))
                    }
                },
                onClick = { select(option); menu = false },
            )
        }
    }
}

@Composable
internal fun RowScope.StockSearchField(
    paper: Boolean,
    query: String,
    count: Int,
    update: (String) -> Unit,
    close: () -> Unit,
) {
    val tones = LocalStockDeskTones.current
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    SpChromeButton(spS(R.string.sp_done), SpGlyph.BACK, onClick = close)
    BasicTextField(
        query, update, singleLine = true, textStyle = SpDesign.parameter.copy(color = tones.primary),
        cursorBrush = SolidColor(tones.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }),
        modifier = Modifier.weight(1f).heightIn(min = SpDesign.hitSize)
            .focusRequester(focus).semantics { contentDescription = spS(R.string.sp_search_materials) },
        decorationBox = { input ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(
                    spS(if (paper) R.string.studio_search_paper else R.string.studio_search_film),
                    style = SpDesign.parameter, color = tones.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                input()
            }
        },
    )
    val result = spS(R.string.studio_shown_count, count)
    Text(count.toString(), style = SpDesign.label, color = tones.secondary,
        modifier = Modifier.padding(horizontal = 6.dp).clearAndSetSemantics { contentDescription = result })
    if (query.isNotEmpty()) SpChromeButton(spS(R.string.sp_clear_search), SpGlyph.CLOSE) {
        update("")
        focus.requestFocus()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
