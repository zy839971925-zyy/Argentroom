// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.annotation.StringRes
import com.argentroom.app.R

/** The label and action are one value. A recovery button can reopen the
 * finder, but must never release the shutter on the user's behalf. */
internal enum class FinderRecoveryAction(@param:StringRes val label: Int) {
    INSPECT_OPTICS(R.string.camera_native_optics_failure_details),
    USE_AUTO(R.string.camera_manual_use_auto),
    REOPEN(R.string.camera_session_reopen),
    TRY_JPEG(R.string.camera_compat_try_jpeg),
    RETRY_RAW(R.string.camera_compat_retry_raw),
}

internal data class FinderRecoveryNotice(
    @param:StringRes val message: Int?,
    val action: FinderRecoveryAction?,
) {
    companion object {
        // Idle finder updates (zoom, focus, exposure) should allocate no notice.
        val CLEAR = FinderRecoveryNotice(null, null)
    }
}

internal fun finderRecoveryNotice(
    drive: SpDriveState, currentEvent: Boolean, dismissedSerial: Long,
    opticExhausted: Boolean, mismatch: Boolean, canReconfigureOrdinary: Boolean,
    wantsRaw: Boolean, basicPreview: Boolean, rawAndJpegBound: Boolean, developing: Int,
): FinderRecoveryNotice {
    val current = currentEvent && drive.serial != dismissedSerial
    val failed = current && drive.phase == SpDrivePhase.FAILED
    val companionKept = current && drive.phase == SpDrivePhase.QUEUED && drive.rawUnavailable
    val message = when {
        opticExhausted -> R.string.camera_manual_unavailable
        failed && !basicPreview -> cameraFailureLabel(drive.failure)
        companionKept && developing == 0 -> R.string.camera_raw_fallback_print
        else -> null
    }
    val action = when {
        opticExhausted -> FinderRecoveryAction.USE_AUTO
        mismatch -> FinderRecoveryAction.INSPECT_OPTICS
        !canReconfigureOrdinary -> null
        companionKept || (failed && drive.failure.retrySameCameraSession()) -> FinderRecoveryAction.REOPEN
        !wantsRaw -> null
        basicPreview -> FinderRecoveryAction.RETRY_RAW
        failed && rawAndJpegBound && drive.failure.canTryBasicConnection() -> FinderRecoveryAction.TRY_JPEG
        else -> null
    }
    return if (message == null && action == null) FinderRecoveryNotice.CLEAR else FinderRecoveryNotice(message, action)
}
