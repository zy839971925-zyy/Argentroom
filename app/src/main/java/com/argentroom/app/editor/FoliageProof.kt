// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.editor

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.LiveContact
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.SilverPrint
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpCatalog
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpEditorHost
import com.argentroom.app.silverphase.SpHaptics
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpPaperPhoto
import com.argentroom.app.silverphase.SpStock
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable
import org.json.JSONObject

/**
 * The book is an index of real print choices, NOT a colour transform. It is
 * never consulted by an import, stock change, recipe, preview or export. Only
 * an explicit tap in the visible paper panel can change the selected medium.
 */
internal object FoliageBook {
    data class Pairing(val film: String, val base: SpStock, val alternative: SpStock)

    @Volatile private var cached: Map<String, Map<String, String>>? = null

    fun read(ctx: Context): Map<String, Map<String, String>> = cached ?: synchronized(this) {
        cached ?: runCatching {
            val root = ctx.assets.open("silverphase/foliage_proofs.json").bufferedReader().use {
                JSONObject(it.readText())
            }
            require(root.getString("schema") == "foliage-v1")
            val films = root.getJSONObject("films")
            films.keys().asSequence().associateWith { id ->
                val row = films.getJSONObject(id)
                row.keys().asSequence().associateWith { key -> row.getString(key) }
            }
        }.getOrDefault(emptyMap()).also { cached = it }
    }

    fun lookup(ctx: Context, s: ParamsState): Pairing? {
        if (s.scanFilm || s.digitalIntermediate) return null
        val intent = when (ColourIntent.read(s)) {
            ColourIntent.CLASSIC -> "classic"
            ColourIntent.BALANCED -> "balanced"
            ColourIntent.STUDIO -> "studio"
            ColourIntent.EXPERIMENT -> "observer"
            null -> return null
        }
        val film = s.filmProfile
        val row = read(ctx)[film] ?: return null
        val target = row["stock"] ?: return null
        val alternate = row[if (s.extendedDynamicRange) intent + "_edr" else intent] ?: return null
        if (target == alternate || (s.printProfile != target && s.printProfile != alternate)) return null
        // Don't offer a chart-derived comparison when the selected filtration
        // or a custom spectral reconstruction would invalidate its premise.
        if (s.printIlluminant != PARAM_DEFAULTS.printIlluminant ||
            s.printYFilterShift != 0f || s.printMFilterShift != 0f ||
            !s.adaptationWindow || s.adaptationSurface || s.spectralGaussianBlur > 0f ||
            s.balanceToFilmStock && StockCatalog.entry(ctx, film)?.balance == "tungsten"
        ) return null
        val negative = SpCatalog.stock(ctx, film) ?: return null
        if (!negative.isFilm || negative.isPositive || negative.isMonochrome || negative.targetPrint != target)
            return null
        fun medium(id: String) = SpCatalog.stock(ctx, id)?.takeIf {
            it.isPaper && !it.isMonochrome && !it.isExperimental && SilverPrint.canPair(film, it.id)
        }
        return Pairing(film, medium(target) ?: return null, medium(alternate) ?: return null)
    }
}

@Composable
internal fun PhoneFoliageProof(host: SpEditorHost, contact: (@Composable () -> LiveContact?)? = null) {
    FoliageProof(host.state, host.enabled, darkroom = true, contact = contact) { host.setPaper(it) }
}

/** Starts folded so a trial never pushes the ordinary print controls off the panel. */
@Composable
internal fun FoliageProof(
    state: ParamsState,
    enabled: Boolean = true,
    darkroom: Boolean = false,
    contact: (@Composable () -> LiveContact?)? = null,
    onPick: (SpStock) -> Unit,
) {
    val ctx = LocalContext.current
    val pair = FoliageBook.lookup(ctx, state) ?: return
    var open by remember(pair) { mutableStateOf(false) }
    val view = LocalView.current
    val reduce = LocalSpReduceMotion.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val primary = if (darkroom) SpStyle.primary else colors.onSurface
    val quiet = if (darkroom) SpStyle.secondaryText else colors.onSurfaceVariant
    val base = if (darkroom) SpStyle.well else colors.surfaceContainerHigh
    val focus = if (darkroom) SpStyle.accent else colors.primaryContainer
    val selectedInk = if (darkroom) SpStyle.canvas else colors.onPrimaryContainer
    val disclosure = stringResource(if (open) R.string.lab_proof_hide else R.string.lab_proof_show)
    Column(Modifier.fillMaxWidth().alpha(if (enabled) 1f else .45f)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize)
                .testTag("paper.proof").semantics { stateDescription = disclosure }
                .spPressable(enabled) {
                    open = !open
                    SpHaptics.select(view)
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.lab_proof_title), Modifier.weight(1f), style = type.labelLarge, color = primary)
            Text(disclosure, Modifier.clearAndSetSemantics {}, style = type.labelMedium, color = quiet)
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(if (reduce) SpMotion.snap() else SpMotion.smooth028(), expandFrom = Alignment.Top) +
                fadeIn(if (reduce) SpMotion.snap() else SpMotion.easeOut(140)),
            exit = shrinkVertically(if (reduce) SpMotion.snap() else SpMotion.smooth028(), shrinkTowards = Alignment.Top) +
                fadeOut(if (reduce) SpMotion.snap() else SpMotion.easeOut(100)),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.lab_proof_note), style = type.bodySmall, color = quiet)
                if (open) contact?.invoke()?.let { SpPaperPhoto(pair, it, enabled) }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (stock in listOf(pair.base, pair.alternative)) {
                        val selectedPaper = stock.id == state.printProfile
                        val color = animateColorAsState(
                            if (selectedPaper) focus else base, if (reduce) SpMotion.snap() else SpMotion.easeOut(155),
                            label = "proofPaper",
                        )
                        val ink = if (selectedPaper) selectedInk else primary
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize)
                                .clip(RoundedCornerShape(12.dp)).background(color.value)
                                .testTag("paper.proof:" + stock.id).semantics { selected = selectedPaper }
                                .spPressable(enabled, role = Role.RadioButton) {
                                    // A late tap must never commit an old film's paper.
                                    if (state.printProfile != stock.id && FoliageBook.lookup(ctx, state) == pair) {
                                        SpHaptics.select(view)
                                        onPick(stock)
                                    }
                                }.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                stringResource(if (stock == pair.base) R.string.lab_proof_base else R.string.lab_proof_alt),
                                style = type.labelSmall, color = ink,
                            )
                            Text(stock.name, style = type.bodyMedium, fontWeight = FontWeight.Medium, color = ink)
                        }
                    }
                }
            }
        }
    }
}
