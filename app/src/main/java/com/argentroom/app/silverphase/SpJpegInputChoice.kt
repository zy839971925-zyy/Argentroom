// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.runtime.Composable
import com.argentroom.app.R
import com.argentroom.app.render.JpegHdrInputEvidence

/** A genuine HDR source selection, never an HDR effect on normal JPEGs. */
@Composable
internal fun SpJpegInputChoice(host:SpEditorHost){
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
        SpHelp(spS(R.string.photo_input_rendered_hint))
    }
}
