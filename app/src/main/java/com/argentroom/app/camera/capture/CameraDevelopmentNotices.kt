// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.*
import com.argentroom.app.R

/** Filing and exposing are not the same event. Announce real development receipts once;
 * opening or rotating the finder must not replay the previous native result. */
@Composable
internal fun ObserveCameraDevelopmentNotices(
    latest: SpCameraShot?, lastShutter: Long?, maxNotice: Pair<Long, String>?,
    normalNotice: Pair<Long, String>?, feedback: CameraFeedback, onMaximumFailure: () -> Unit,
) {
    val onMaxFailure by rememberUpdatedState(onMaximumFailure)
    var informedFallback by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(latest?.id, latest?.phase, latest?.captureReport, latest?.meterUnavailable, lastShutter) {
        val shot = latest ?: return@LaunchedEffect
        val report = shot.captureReport
        val jpegFallback=report?.input==CaptureActualInput.JPEG&&report.fallback!=CaptureFallback.NONE
        if(shot.id==lastShutter&&informedFallback!=shot.id&&shot.phase==SpShotPhase.DONE&&(jpegFallback||shot.meterUnavailable)){
            informedFallback=shot.id
            feedback.say(when {
                jpegFallback&&shot.meterUnavailable->R.string.camera_compat_both_saved
                jpegFallback->R.string.camera_compat_jpeg_saved
                else->R.string.camera_compat_meter_saved
            })
        }
    }

    var observedMaxNotice by remember { mutableStateOf(maxNotice?.first) }
    LaunchedEffect(maxNotice) {
        val notice = maxNotice ?: return@LaunchedEffect
        if (notice.first == observedMaxNotice) return@LaunchedEffect
        observedMaxNotice = notice.first
        feedback.say(when (notice.second) {
            "saved" -> R.string.camera_max_raw_saved
            "retained" -> R.string.camera_max_raw_retained
            "exposure_unconfirmed_retained" -> R.string.camera_native_raw_ev_retained
            "exposure_unavailable" -> R.string.camera_native_raw_ev_unavailable
            "waiting_close" -> R.string.camera_max_raw_waiting
            else -> R.string.camera_max_raw_failed
        })
        if (notice.second != "saved" && notice.second != "waiting_close") {
            onMaxFailure()
        }
    }
    var observedNormalNotice by remember{mutableStateOf(normalNotice?.first)}
    LaunchedEffect(normalNotice){
        val notice=normalNotice?:return@LaunchedEffect
        if(notice.first==observedNormalNotice)return@LaunchedEffect
        observedNormalNotice=notice.first
        feedback.say(when(notice.second){
            "night_saved"->R.string.camera_night_raw_saved
            "night_no_frame"->R.string.camera_night_no_frame
            "night_originals_retained"->R.string.camera_night_raw_retained
            "saved"->R.string.camera_native_raw_saved
            "retained"->R.string.camera_max_raw_retained
            "exposure_unconfirmed_retained" -> R.string.camera_native_raw_ev_retained
            "exposure_unavailable" -> R.string.camera_native_raw_ev_unavailable
            "waiting_close"->R.string.camera_max_raw_waiting
            "memory","storage"->R.string.camera_native_raw_resource
            else->R.string.camera_native_raw_failed
        })
    }
}
