// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import com.argentroom.app.AppDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.look.ExposureMeterAnchor
import com.argentroom.engine.AUTO_EXPOSURE_METHODS
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Handles a single choice made from the editor's exposure meter, not the sensor AE.
 * Changing modes supersedes an older measurement immediately, even before the user picks
 * a point or the latest reference is ready. Nothing changes the edit until a real result. */
internal fun chooseEditorExposureMeter(
    method: String?,
    context: Context,
    scope: CoroutineScope,
    dispatchers: AppDispatchers,
    screen: EditorScreenState,
    session: EditorSession,
    tools: EditorToolViewModel,
    engine: () -> SpektraEngine?,
    previewRevision: Long,
    onLocked: (Float) -> Unit,
) {
    screen.grayPointGate.invalidate()
    val params = session.params
    when (method) {
        "spot_point" -> tools.onAction(EditorToolAction.PickExposure)
        "adaptive_matrix" -> {
            val processor = engine() ?: return
            val source = session.source.value
            val reference = screen.beforePreviewState.value
                ?.graySamplingAnchor(source.uri, source.kind.name, previewRevision)
                ?.takeIf { it.matchesCurrent(session, context, tools.current.cropOpen) }
            val edit = runCatching { session.snapshot() }.getOrNull()
            if (reference == null || edit == null) {
                scope.showEditorMessage(screen.snackbarHost, context.getString(R.string.meter_wait_reference))
                return
            }
            val ticket = screen.grayPointGate.begin(screen.metadataEpoch.longValue, source, edit)
            fun stillCurrent() = runCatching {
                !reference.frame.retired &&
                    screen.grayPointGate.accepts(ticket, screen.metadataEpoch.longValue, session.source.value, session.snapshot()) &&
                    reference.matchesCurrent(session, context, tools.current.cropOpen)
            }.getOrDefault(false)
            val input = params.toParams().let { it.copy(camera = it.camera.copy(
                autoExposure = true, autoExposureMethod = method,
                autoExposureLocked = false, autoExposureLockEv = 0f,
            )) }
            scope.launch {
                try {
                    if (!stillCurrent()) return@launch
                    val lease = screen.sourceCache.acquire(reference.frame) ?: return@launch
                    val ev = lease.use { pixels ->
                        withContext(dispatchers.default) {
                            currentCoroutineContext().ensureActive()
                            processor.meterExposureEv(pixels.image, input).toFloat()
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    if (!stillCurrent()) return@launch
                    Snapshot.withMutableSnapshot {
                        params.meteringAnchor = ExposureMeterAnchor(method, ev)
                        params.autoExposureMethod = method
                        params.autoExposure = true
                    }
                    onLocked(ev)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    Diag.w("adaptive meter failed: ${failure.javaClass.simpleName}")
                    if (stillCurrent()) scope.showEditorMessage(
                        screen.snackbarHost, context.getString(R.string.camera_spot_unreliable),
                    )
                }
            }
        }
        else -> {
            if (method == null || method !in AUTO_EXPOSURE_METHODS) params.autoExposure = false
            else {
                params.autoExposure = true
                params.autoExposureMethod = method
            }
        }
    }
}
