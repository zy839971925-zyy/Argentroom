/*
 * Argentroom for Android -- a single-choice M3 connected button group. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.ui

import com.argentroom.app.silverphase.SpOptionRail
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Keep the selection model and radio semantics, including repeated taps. */
@Composable
internal fun <T> ConnectedChoiceRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    SpOptionRail(
        options = options, current = selected, modifier = modifier,
        labelStyle = MaterialTheme.typography.labelLarge, role = Role.RadioButton,
        repeatSelection = true, onSelect = onSelect,
    )
}
