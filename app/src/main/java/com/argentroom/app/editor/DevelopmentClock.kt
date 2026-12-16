// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.look.ParamsState
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpHaptics
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable
import com.argentroom.engine.CinemaDevelopment

/**
 * A stepped development bath, not a continuous gamma dial. Each button
 * resolves one fitted response. Choose the row count from the longest
 * time at the current font scale, retaining 48 dp targets at large type.
 */
@Composable
internal fun DevelopmentClock(
    state: ParamsState,
    clock: CinemaDevelopment,
    enabled: Boolean = true,
    darkroom: Boolean = false,
) {
    val paper = clock == CinemaDevelopment.PRINT
    if (paper && (state.scanFilm || state.digitalIntermediate)) return
    if ((if (paper) state.printProfile else state.filmProfile) != clock.stock) return

    val time = clock.actual(if (paper) state.printDevelopmentSeconds else state.filmDevelopmentSeconds)
    val view = LocalView.current
    val reduce = LocalSpReduceMotion.current
    val colors = MaterialTheme.colorScheme
    val primary = if (darkroom) SpStyle.primary else colors.onSurface
    val quiet = if (darkroom) SpStyle.secondaryText else colors.onSurfaceVariant
    val base = if (darkroom) SpStyle.well else colors.surfaceContainerHigh
    val focus = if (darkroom) SpStyle.accent else colors.primaryContainer
    val selectedInk = if (darkroom) SpStyle.canvas else colors.onPrimaryContainer
    val type = MaterialTheme.typography
    val title = stringResource(if (paper) R.string.lab_print_clock else R.string.lab_film_clock)
    val style = type.labelMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val minimum = remember(measure, density, style, clock) {
        val width = clock.seconds.maxOf { measure.measure(clock.label(it), style, maxLines = 1).size.width }
        with(density) { maxOf(SpDesign.hitSize, width.toDp() + 12.dp) }
    }
    val note = stringResource(R.string.lab_clock_note, clock.label(clock.standard))
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).alpha(if (enabled) 1f else .45f)) {
        Text(
            "$title · ${clock.developer} · 21 °C", style = type.labelLarge, color = primary,
            modifier = Modifier.padding(bottom = 6.dp).semantics { heading() },
        )
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val n = ((maxWidth + 4.dp) / (minimum + 4.dp)).toInt().coerceIn(1, clock.seconds.size)
            val stride = if (n == 4) 3 else n
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                clock.seconds.chunked(stride).forEach { times ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (seconds in times) {
                            val current = time == seconds
                            val color = animateColorAsState(
                                if (current) focus else base,
                                if (reduce) SpMotion.snap() else SpMotion.easeOut(155),
                                label = "developmentTime",
                            )
                            val text = clock.label(seconds)
                            val description = stringResource(
                                R.string.lab_clock_readout, title,
                                pluralStringResource(R.plurals.lab_clock_minutes, seconds / 60, seconds / 60),
                                pluralStringResource(R.plurals.lab_clock_seconds, seconds % 60, seconds % 60),
                            )
                            Box(
                                Modifier.weight(1f).heightIn(min = SpDesign.hitSize)
                                    .clip(RoundedCornerShape(12.dp)).background(color.value)
                                    .testTag("development:${clock.stock}:$seconds")
                                    .semantics { selected = current; contentDescription = description }
                                    .spPressable(enabled, role = Role.RadioButton) {
                                        if (current) return@spPressable
                                        SpHaptics.tick(view, major = seconds == clock.standard)
                                        if (paper) state.printDevelopmentSeconds = seconds
                                        else state.filmDevelopmentSeconds = seconds
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(text, style = style, fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                                    color = if (current) selectedInk else primary)
                            }
                        }
                    }
                }
            }
        }
        Text(note, style = type.bodySmall, color = quiet, modifier = Modifier.padding(top = 6.dp))
    }
}
