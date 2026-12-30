// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.app.render.cropAwarePreviewSourceEdge
import com.argentroom.app.silverphase.SpLatitudeMeter
import com.argentroom.app.silverphase.SpLatitudeUi
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Observe only while the camera stage is visible; release each decoded source lease exactly once. */
@Composable
internal fun rememberEditorLatitudeMeasurement(
    engine: SpektraEngine?,
    sourceUri: Uri?,
    spCameraOpen: Boolean,
    spLatitudeRetry: Int,
    params: ParamsState,
    interacting: State<Boolean>,
    worker: CoroutineDispatcher,
    loadSourceCachedForPreview: suspend (Int) -> DecodedSourceCache.Lease,
): State<SpLatitudeUi> {
    val ui = remember { mutableStateOf<SpLatitudeUi>(SpLatitudeUi.Idle) }
    LaunchedEffect(engine, sourceUri, spCameraOpen, spLatitudeRetry) {
        val e = engine
        if (e == null || sourceUri == null || !spCameraOpen) return@LaunchedEffect
        // While a ruler is dragged the flow reads only `interacting`, so no SpektraParams is built
        // per drag frame on the main thread; the release publishes the settled params once.
        snapshotFlow { if (interacting.value) null else params.toParams() }
            .filterNotNull()
            .distinctUntilChanged()
            .collectLatest { p ->
                delay(300)
                // C02: never meter while a ruler is under the finger. The ramp simulate shares the
                // engine with the live DRAFT preview, so a pause mid-drag must not start it.
                snapshotFlow { interacting.value }.first { !it }
                val prev = ui.value
                ui.value = if (prev is SpLatitudeUi.Ready) prev.copy(refreshing = true)
                else SpLatitudeUi.Measuring
                val started = System.nanoTime()
                val result = try {
                    Result.success(withContext(worker) {
                        loadSourceCachedForPreview(cropAwarePreviewSourceEdge(params.previewMaxSize.coerceAtLeast(256),
                            params.crop, params.cropSize)).use { lease ->
                            SpLatitudeMeter.measure(e, lease.image, p)
                        }
                    })
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                ui.value = result.fold(
                    onSuccess = { lat ->
                        Diag.i("sp latitude %.0f ms: shadow %+.2f highlight %+.2f within %.3f n=%d ev=%+.2f".format(
                            (System.nanoTime() - started) / 1e6, lat.shadow, lat.highlight, lat.within, lat.samples, lat.meterEv))
                        SpLatitudeUi.Ready(lat, refreshing = false)
                    },
                    onFailure = { t ->
                        Diag.w("sp latitude failed: ${t.message}")
                        SpLatitudeUi.Failed(t.message ?: t.javaClass.simpleName)
                    },
                )
            }
    }
    LaunchedEffect(sourceUri) { ui.value = SpLatitudeUi.Idle }
    return ui
}
