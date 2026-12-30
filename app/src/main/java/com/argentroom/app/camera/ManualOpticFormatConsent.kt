// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.res.stringResource
import com.argentroom.app.R

/** Bound to this precise manual camera session, never a persistent change of RAW preference.
 * Setup can offer a choice but cannot take a photo. A hardware shutter, an accessibility click
 * and the positive button still authorize at most one capture. */
internal class ManualOpticFormatConsent {
    var open by mutableStateOf(false); private set
    var accepted by mutableStateOf(false); private set
    private var offered=false
    private var pending:CameraSaveChoice?=null
    fun beforeShutter(destination:CameraSaveChoice):Boolean {
        if(accepted)return true
        if(!open){pending=destination;open=true;offered=true}
        return false
    }
    fun onKnownJpeg(){if(!offered&&!accepted){offered=true;open=true}}
    fun dismiss(){open=false;pending=null}
    fun chooseJpeg(rememberForSession:Boolean = true):CameraSaveChoice? {
        if(!open)return null
        accepted=rememberForSession;open=false
        return pending.also{pending=null}
    }
}

@Composable internal fun ManualOpticFormatDialog(onJpeg:()->Unit,onKeepRaw:()->Unit,onNative:(()->Unit)?=null) {
    AlertDialog(onDismissRequest=onKeepRaw,title={Text(stringResource(R.string.camera_manual_format_title))},
        text={Column{
            Text(stringResource(R.string.camera_manual_format_detail))
            if(onNative!=null)TextButton(onClick=onNative){Text(stringResource(R.string.camera_native_optics_try_raw))}
        }},
        confirmButton={TextButton(onClick=onJpeg){Text(stringResource(R.string.camera_manual_format_jpeg))}},
        dismissButton={TextButton(onClick=onKeepRaw){Text(stringResource(R.string.camera_manual_format_raw))}})
}
