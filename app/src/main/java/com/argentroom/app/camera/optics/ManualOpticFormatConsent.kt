// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.res.stringResource
import com.argentroom.app.R
import com.argentroom.app.camera.maxraw.RawSize

/** Format consent belongs to the current finder session, not the stored RAW preference.
 * Camera setup never opens a modal or takes a photo. A JPEG request arises only from
 * an actual shutter; confirming consumes its destination at most once. */
internal class ManualOpticFormatConsent {
    var open by mutableStateOf(false)
        private set
    var accepted by mutableStateOf(false)
        private set
    private var pending: CameraSaveChoice? = null

    /** One decision for the actual press, including opt-in sensor paths. A confirmed
     * JPEG must never start a maximum-resolution/Fresh RAW or record it as requested.
     * It does not rebind a working camera just to discard its optional companion. */
    fun forExposure(prefersRaw: Boolean, singleJpeg: Boolean, maximum: RawSize?,
                    fresh: Boolean): FinderExposureFormat {
        val raw = prefersRaw && !accepted && !singleJpeg
        return FinderExposureFormat(raw, maximum.takeIf { raw }, fresh && raw)
    }

    fun beforeShutter(destination: CameraSaveChoice): Boolean {
        if (accepted) return true
        if (!open) {
            pending = destination
            open = true
        }
        return false
    }

    fun dismiss() {
        open = false
        pending = null
    }

    fun chooseJpeg(rememberForSession: Boolean = true): CameraSaveChoice? {
        if (!open) return null
        accepted = rememberForSession
        open = false
        return pending.also { pending = null }
    }
}

internal data class FinderExposureFormat(val raw: Boolean, val maximum: RawSize?, val fresh: Boolean)

@Composable internal fun ManualOpticFormatDialog(onJpeg:()->Unit,onKeepRaw:()->Unit,onNative:(()->Unit)?=null) {
    AlertDialog(onDismissRequest=onKeepRaw,title={Text(stringResource(R.string.camera_manual_format_title))},
        text={Column{
            Text(stringResource(R.string.camera_manual_format_detail))
            if(onNative!=null)TextButton(onClick=onNative){Text(stringResource(R.string.camera_native_optics_try_raw))}
        }},
        confirmButton={TextButton(onClick=onJpeg){Text(stringResource(R.string.camera_manual_format_jpeg))}},
        dismissButton={TextButton(onClick=onKeepRaw){Text(stringResource(R.string.camera_manual_format_raw))}})
}
