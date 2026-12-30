// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.LocalSliderInteraction

/** Browsing pages never edits the negative or detaches an inherited choice.
 * The same precedence rule as ExportOptions.effectiveFrame is visible before export. */
@Composable
internal fun EdgeDesk(
    state: ParamsState,
    options: ExportOptions,
    inherited: FrameSpec,
    onChange: (ExportOptions) -> Unit,
    preview: Bitmap?,
    source: Uri?,
    enabled: Boolean,
    caption: String?,
) {
    val physical = state.filmEdge.active
    val frame = options.resolveFrameDefault(inherited).frameSpec
    var paper by rememberSaveable(source) { mutableStateOf(!physical && !frame.isNone) }
    val interaction = LocalSliderInteraction.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SpOptionRail(
            options = listOf(
                false to stringResource(R.string.studio_film_gate),
                true to stringResource(R.string.studio_paper_mount),
            ),
            current = paper, onSelect = { paper = it },
            labelStyle = MaterialTheme.typography.labelLarge,
        )
        if (!paper) {
            SpFilmEdgeControls(state, enabled = enabled) { down ->
                if (down) interaction.onChange(null) else interaction.onFinished()
            }
        } else if (physical) {
            Text(stringResource(R.string.frame_rebate_note), style = MaterialTheme.typography.bodyMedium)
            SpFlag(stringResource(R.string.sp_edge_show), true, enabled) {
                state.filmEdge = state.filmEdge.copy(active = it)
            }
        } else {
            FilmBorderSection(options, onChange, preview, caption, librarySelection = false, globalFrame = inherited)
        }
    }
}
