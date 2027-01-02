// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.argentroom.app.AppDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.look.ExposureMeterAnchor
import com.argentroom.engine.AUTO_EXPOSURE_METHODS
import com.argentroom.engine.SpektraEngine
import com.argentroom.app.render.runCancellableNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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
    currentRevision: () -> Long = { previewRevision },
    canFitReference: () -> Boolean = { true },
    onReferenceApplied: (Float,Boolean) -> Unit = { _,_ -> },
) {
    if(method==RAW_REFERENCE_BRIGHTNESS_ACTION){
        requestRawReferenceBrightness(context,scope,dispatchers,screen,session,tools,engine,
            currentRevision,canFitReference,onReferenceApplied)
        return
    }
    screen.cancelReferenceBrightness()
    screen.matrixMeterJob?.cancel()
    screen.grayPointGate.invalidate()
    val params = session.params
    when (method) {
        "spot_point" -> tools.onAction(EditorToolAction.PickExposure)
        "adaptive_matrix" -> {
            val source = session.source.value
            val edit = runCatching { session.snapshot() }.getOrNull()
            if (edit == null || source.authorizationRequired || source.uri == null) {
                scope.showEditorMessage(screen.snackbarHost, context.getString(R.string.meter_reference_failed))
                return
            }
            val ticket = screen.grayPointGate.begin(screen.metadataEpoch.longValue, source, edit)
            fun ownsRequest() = runCatching {
                screen.grayPointGate.accepts(ticket, screen.metadataEpoch.longValue, session.source.value, session.snapshot())
            }.getOrDefault(false)
            fun referenceNow() = screen.beforePreviewState.value
                ?.graySamplingAnchor(source.uri, source.kind.name, currentRevision())
                ?.takeIf { it.matchesCurrent(session, context, tools.current.cropOpen) }
            fun offerRetry() {
                if (!ownsRequest()) return
                scope.showEditorMessage(screen.snackbarHost, context.getString(R.string.meter_reference_failed),
                    context.getString(R.string.meter_reference_retry)) {
                    if (ownsRequest()) {
                        screen.renderErrState.value = null
                        screen.previewTickState.intValue++
                        chooseEditorExposureMeter(method, context, scope, dispatchers, screen, session, tools,
                            engine, currentRevision(), onLocked, currentRevision)
                    }
                }
            }
            val input = params.toParams().let { it.copy(camera = it.camera.copy(
                autoExposure = true, autoExposureMethod = method,
                autoExposureLocked = false, autoExposureLockEv = 0f,
            )) }
            screen.matrixMeterJob = scope.launch {
                try {
                    if (!ownsRequest()) return@launch
                    if (engine() == null || referenceNow() == null) {
                        scope.showEditorMessage(screen.snackbarHost, context.getString(R.string.meter_reference_loading))
                        withTimeoutOrNull(METER_REFERENCE_WAIT_MS) {
                            snapshotFlow {
                                !ownsRequest() || screen.renderErrState.value != null ||
                                    (engine() != null && referenceNow() != null)
                            }.first { it }
                        }
                    }
                    if (!ownsRequest()) return@launch
                    val processor = engine()
                    val reference = referenceNow()
                    if (processor == null || reference == null) { offerRetry(); return@launch }
                    val lease = screen.sourceCache.acquire(reference.frame)
                    if (lease == null) { offerRetry(); return@launch }
                    val ev = lease.use { pixels ->
                        withContext(dispatchers.default) {
                            currentCoroutineContext().ensureActive()
                            runCancellableNative { cancellation ->
                                processor.meterExposureEv(pixels.image, input, cancellation).toFloat()
                            }
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    if (!ownsRequest() || reference != referenceNow()) return@launch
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
                    if (ownsRequest()) scope.showEditorMessage(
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

internal const val METER_REFERENCE_WAIT_MS = 8_000L
