/*
 * Argentroom — one-handed, photo-first controls. GPL-3.0-or-later.
 * These dispatch the editor's existing actions; no second history or render state.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.glassPalette
import com.argentroom.app.ui.LiquidToolbarRow
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.editor.ReferenceViewAccess
import com.argentroom.app.editor.HoldIconButton
import com.argentroom.app.settings.HelpSpot
import com.argentroom.app.settings.LocalQuickHelp
import com.argentroom.app.settings.helpSpot
import com.argentroom.app.ui.SpectraIcons

internal class SpQuickActions(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val compareEnabled: Boolean,
    val comparing: Boolean,
    val onUndo: () -> Unit,
    val onRedo: () -> Unit,
    val onHistory: (() -> Unit)?,
    val onCompare: () -> Unit,
    val onPeekOriginal: (Boolean) -> Unit,
    val beforeIncludesArtisticBalance:Boolean=false,
    val reference: ReferenceViewAccess? = null,
)

/** Compare always wins if space is tight. The complete menu is still available at every width. */
@Composable
internal fun SpQuickActionStrip(actions: SpQuickActions, slots: Int) {
    if (slots < 1) return
    val palette = glassPalette()
    val help = LocalQuickHelp.current
    val size = SpDesign.hitSize
    val reduce = LocalSpReduceMotion.current
    val selected = actions.compareEnabled && actions.comparing
    val referenceShowing = actions.reference?.showing == true
    val marker = animateColorAsState(
        palette.accent.copy(alpha = if (selected || referenceShowing) .18f else 0f),
        if (reduce) SpMotion.snap() else SpMotion.easeOut(180), label = "compareMarker",
    )
    LiquidToolbarRow(
        fallbackSurface = Modifier.spChromeSurface(shape = CircleShape),
        alignment = Alignment.CenterVertically,
    ) {
        if (slots >= 2) {
            val undo = spS(R.string.sp_undo)
            val undoModifier = Modifier.size(size).helpSpot(help, HelpSpot.UNDO)
            val undoIcon: @Composable () -> Unit = {
                Icon(
                    SpectraIcons.Undo, undo, modifier = Modifier.size(21.dp),
                    tint = if (actions.canUndo) palette.ink else palette.ink.copy(alpha = .38f),
                )
            }
            // A touched crop may still be the very first edit. In that case there is no
            // history to jump through yet; a tap can still discard the uncommitted crop.
            if (actions.onHistory != null && actions.canUndo) {
                HoldIconButton(
                    onClick = actions.onUndo, onHoldStart = actions.onHistory,
                    holdLabel = spS(R.string.sp_edit_history), modifier = undoModifier,
                    content = undoIcon,
                )
            } else {
                Box(
                    undoModifier.spPressable(enabled = actions.canUndo, onClick = actions.onUndo),
                    contentAlignment = Alignment.Center,
                ) { undoIcon() }
            }
        }
        if (slots >= 3) {
            Box(
                Modifier.size(size).spPressable(enabled = actions.canRedo, onClick = actions.onRedo),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    SpectraIcons.Redo, spS(R.string.sp_redo), modifier = Modifier.size(21.dp),
                    tint = if (actions.canRedo) palette.ink else palette.ink.copy(alpha = .38f),
                )
            }
        }
        val compare = spS(if(actions.beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_compare_label else R.string.sp_compare_original)
        val returnLabel = actions.reference?.action(actions.beforeIncludesArtisticBalance, selected)
        val sourceState = actions.reference?.description(actions.beforeIncludesArtisticBalance, selected)
        HoldIconButton(
            onClick = { if (referenceShowing) actions.reference?.clear() else actions.onCompare() },
            onHoldStart = { actions.onPeekOriginal(true) },
            onHoldEnd = { actions.onPeekOriginal(false) },
            onAccessibleHold = actions.reference?.let { it::toggle },
            holdLabel = returnLabel ?: spS(if(actions.beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_hold_label else R.string.studio_hold_original),
            enabled = actions.compareEnabled,
            modifier = Modifier.size(size).helpSpot(help, HelpSpot.COMPARE).semantics {
                contentDescription = if (referenceShowing) returnLabel ?: compare else compare
                if (sourceState != null) stateDescription = sourceState
                toggleableState = ToggleableState(selected)
            },
        ) {
            Box(
                Modifier.size(36.dp).drawBehind { drawCircle(marker.value) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (referenceShowing) SpectraIcons.Cancel else SpectraIcons.Compare, contentDescription = null, modifier = Modifier.size(22.dp),
                    tint = when {
                        !actions.compareEnabled -> palette.ink.copy(alpha = .38f)
                        selected || referenceShowing -> palette.accent
                        else -> palette.ink
                    },
                )
            }
        }
    }
}
