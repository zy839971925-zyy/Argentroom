// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.app.render.runCancellableNative
import com.argentroom.app.silverphase.SpLatitude
import com.argentroom.app.silverphase.SpLatitudeMeter
import com.argentroom.app.silverphase.SpLatitudeUi
import com.argentroom.engine.SpektraEngine
import com.argentroom.engine.SpektraParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Never request a new proxy from an optional analysis panel. The regular
 * preview owns the single-entry cache generation; the meter borrows its
 * already-settled active render source by identity and cannot supersede it. */
internal sealed interface LatitudeInput {
    data object Editing : LatitudeInput
    data object Waiting : LatitudeInput
    data class Failed(val message: String) : LatitudeInput
    data class Ready(val frame: DecodedSourceCache.FrameIdentity, val params: SpektraParams) : LatitudeInput
}

/** Observe only when the professional camera/latitude panel is actually visible. */
@Composable
internal fun rememberEditorLatitudeMeasurement(
    engine: SpektraEngine?,
    sourceUri: Uri?,
    sourceKind: String,
    previewRevision: Long,
    spCameraOpen: Boolean,
    spLatitudeRetry: Int,
    params: ParamsState,
    interacting: State<Boolean>,
    worker: CoroutineDispatcher,
    screen: EditorScreenState,
): State<SpLatitudeUi> {
    val ui = remember(sourceUri, sourceKind) { mutableStateOf<SpLatitudeUi>(SpLatitudeUi.Idle) }
    val revision = rememberUpdatedState(previewRevision)
    val unavailable = LocalContext.current.getString(R.string.meter_reference_failed)
    LaunchedEffect(engine, sourceUri, sourceKind, spCameraOpen, spLatitudeRetry, screen, unavailable) {
        if (!spCameraOpen) return@LaunchedEffect
        val e = engine
        if (e == null || sourceUri == null) {
            ui.value = SpLatitudeUi.Measuring
            delay(METER_REFERENCE_WAIT_MS)
            ui.value = SpLatitudeUi.Failed(unavailable)
            return@LaunchedEffect
        }
        fun currentInput(): LatitudeInput {
            if (interacting.value) return LatitudeInput.Editing
            val frame = screen.beforePreviewState.value
                ?.graySamplingAnchor(sourceUri.toString(), sourceKind, revision.value)?.frame
            return if (frame != null) LatitudeInput.Ready(frame, params.toParams())
            else screen.renderErrState.value?.let { LatitudeInput.Failed(it) } ?: LatitudeInput.Waiting
        }
        collectLatitudeInputs(snapshotFlow { currentInput() }, ::currentInput, ui, unavailable) { input ->
            val lease = screen.sourceCache.acquire(input.frame) ?: return@collectLatitudeInputs null
            lease.use { source ->
                withContext(worker) {
                    runCancellableNative { cancellation ->
                        SpLatitudeMeter.measure(e, source.image, input.params, cancellation)
                    }
                }
            }
        }
    }
    return ui
}

/** The actual scheduling/publication loop, also exercised with deterministic
 * flow timing so a UI test need not instantiate an unrelated native engine. */
internal suspend fun collectLatitudeInputs(
    inputFlow: Flow<LatitudeInput>,
    currentInput: () -> LatitudeInput,
    ui: MutableState<SpLatitudeUi>,
    unavailable: String,
    measure: suspend (LatitudeInput.Ready) -> SpLatitude?,
) {
    fun showWaiting(editing: Boolean = false) {
        val prev = ui.value
        ui.value = if (prev is SpLatitudeUi.Ready)
            prev.copy(refreshing = !editing, pausedByEdit = editing)
        else if (editing) SpLatitudeUi.Paused else SpLatitudeUi.Measuring
    }
    var lastInput: LatitudeInput.Ready? = null
    var lastSuccess: SpLatitudeUi.Ready? = null
    // Keep Editing/Waiting in this flow: filtering nulls before collectLatest
    // previously let a costly ramp live through a new drag and contend with
    // the interactive preview.
    inputFlow.collectLatest { input ->
        when (input) {
            LatitudeInput.Editing -> {
                showWaiting(editing = true)
                return@collectLatest
            }
            LatitudeInput.Waiting -> {
                showWaiting()
                delay(METER_REFERENCE_WAIT_MS)
                if (currentInput() == LatitudeInput.Waiting) ui.value = SpLatitudeUi.Failed(unavailable)
                return@collectLatest
            }
            is LatitudeInput.Failed -> {
                ui.value = SpLatitudeUi.Failed(input.message)
                return@collectLatest
            }
            is LatitudeInput.Ready -> Unit
        }
        if (input == lastInput && lastSuccess != null && !input.frame.retired) {
            ui.value = checkNotNull(lastSuccess)
            return@collectLatest
        }
        showWaiting()
        delay(300)
        if (input.frame.retired || currentInput() != input) return@collectLatest
        val started = System.nanoTime()
        val result = try {
            Result.success(measure(input))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        }
        // A frame identity may be retired even if the URI did not change.
        // Reject stale results before publishing, not merely on a new draw.
        if (input.frame.retired || currentInput() != input) return@collectLatest
        ui.value = result.fold(
            onSuccess = { lat ->
                if (lat == null) SpLatitudeUi.Failed(unavailable)
                else {
                    Diag.i("sp latitude %.0f ms: shadow %+.2f highlight %+.2f within %.3f n=%d ev=%+.2f".format(
                        (System.nanoTime() - started) / 1e6, lat.shadow, lat.highlight, lat.within, lat.samples, lat.meterEv))
                    SpLatitudeUi.Ready(lat, refreshing = false).also { lastInput = input; lastSuccess = it }
                }
            },
            onFailure = { t ->
                Diag.w("sp latitude failed: ${t.message}")
                SpLatitudeUi.Failed(t.message ?: t.javaClass.simpleName)
            },
        )
    }
}
