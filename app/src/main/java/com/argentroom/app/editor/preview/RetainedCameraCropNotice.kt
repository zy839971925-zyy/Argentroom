// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.camera.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Show the verified recovery reason for this original only, including a late develop result.
 * Never broadcasts the last camera warning to a different photo. No disk reads or gallery scan. */
@Composable
internal fun RetainedCameraCropNotice(
    context: Context, source: Uri?,
    shots: StateFlow<List<SpCameraShot>> = SpCameraDevelop.shots,
    show: suspend () -> Unit,
) {
    val retainedDng = remember(source, context) {
        source != null && source.lastPathSegment?.endsWith(".dng", ignoreCase = true) == true &&
            SpCameraStorage.isRetainedReference(context, source)
    }
    if (!retainedDng) return
    // A restarted Flow collection may temporarily expose the previous State's last value.
    // Key the whole notice lifecycle by original, not just the Flow or the LaunchedEffect:
    // a newly opened photo must never inherit the former photo's rejection notice.
    key(source, shots) {
        val canExplain by remember(source, shots) {
            shots.map { items -> items.any { it.original == source && it.phase == SpShotPhase.FAILED &&
                it.rawRejection == CaptureRawRejection.GEOMETRY } }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = false, minActiveState = Lifecycle.State.RESUMED)
        val current by rememberUpdatedState(show)
        var notified by rememberSaveable(source.toString()) { mutableStateOf(false) }
        LaunchedEffect(source, canExplain) {
            if (canExplain && !notified) {
                notified = true
                current()
            }
        }
    }
}
