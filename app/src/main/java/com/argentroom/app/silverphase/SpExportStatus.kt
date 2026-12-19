/* Argentroom for Android — isolate phone export progress from the editor. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.R
import com.argentroom.app.export.activeExportFraction
import com.argentroom.app.export.rememberExportPercentFormat
import com.argentroom.app.export.runningExportLabel
import kotlinx.coroutines.flow.StateFlow

/**
 * Only this status slot observes the export ticker. The editor owns the running / done
 * transition; receiving 1 from the meter must not claim that publication has succeeded.
 * No idle subscription, job ownership, polling or accessibility live-region announcements.
 */
@Composable
internal fun SpExportStatus(
    fileName: String?,
    pixelSize: String?,
    idleText: String?,
    exporting: Boolean,
    fractions: StateFlow<Float>,
) {
    val progress = if (exporting) {
        val raw = fractions.collectAsStateWithLifecycle().value
        activeExportFraction(raw)
    } else null
    val text = if (progress == null) idleText else {
        val label = stringResource(R.string.sp_state_exporting)
        if (progress > 0f) "$label " + rememberExportPercentFormat().runningExportLabel(progress) else label
    }
    SpStatusOverlay(fileName, pixelSize, text, progress = progress, shimmer = exporting)
}
