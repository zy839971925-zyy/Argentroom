// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.argentroom.app.R
import com.argentroom.app.render.JpegHdrInputEvidence

/** A genuine HDR source selection, never an HDR effect on normal JPEGs. */
@Composable
internal fun SpJpegInputChoice(host:SpEditorHost, compactRenderedNote: Boolean = false){
    val evidence=host.jpegHdrEvidence
    if(evidence.canChoose){
        SpChoice(spS(R.string.photo_input_intent),if(host.state.cameraJpegBaseOnly)"sdr" else "hdr",
            listOf("sdr" to spS(R.string.photo_input_sdr_base),"hdr" to spS(R.string.photo_input_hdr_reconstructed)),
            enabled=host.enabled,help=R.string.photo_input_hdr_help){
            host.state.cameraJpegBaseOnly=it=="sdr"
        }
    }else if(evidence==JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP){
        SpHelp(spS(R.string.photo_input_hdr_unavailable))
    }else if(evidence==JpegHdrInputEvidence.NO_GAIN_MAP){
        if (!compactRenderedNote) {
            SpHelp(spS(R.string.photo_input_rendered_hint))
        } else {
            var open by rememberSaveable { mutableStateOf(false) }
            val state = spS(if (open) R.string.widget_state_expanded else R.string.widget_state_collapsed)
            SpHelpLabel(
                spS(R.string.photo_input_rendered_source), R.string.photo_input_rendered_hint, open, { open = !open },
                Modifier.fillMaxWidth().semantics { stateDescription = state }, maxLines = Int.MAX_VALUE,
            )
            SpHelpReveal(open, R.string.photo_input_rendered_hint)
        }
    }
}
