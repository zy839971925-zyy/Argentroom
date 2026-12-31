// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.Camera
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.CameraState
import androidx.camera.core.ZoomState
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.argentroom.app.diagnostics.Diag

/** Owns exactly the observers attached to this finder binding. Closing one binding never
 * removes another binding's listeners or publishes its late zoom/open/stream observations. */
internal class FinderSessionObservers(
    camera: Camera?,
    private val finder: PreviewView,
    owner: LifecycleOwner,
    active: () -> Boolean,
    route: String,
    onCameraState: (open: Boolean, critical: Boolean, streamRejected: Boolean) -> Unit,
    onZoom: (ZoomState) -> Unit,
    onStreaming: (Boolean) -> Unit,
) : AutoCloseable {
    private val info = camera?.cameraInfo
    private var rangeLogged = false

    private val state = Observer<CameraState> { value ->
        if (active()) {
            value.error?.let { Diag.w("optic state $route code=${it.code} type=${it.type}") }
            onCameraState(value.type == CameraState.Type.OPEN,
                value.error?.type == CameraState.ErrorType.CRITICAL,
                value.error?.code == CameraState.ERROR_STREAM_CONFIG)
        }
    }
    private val zoom = Observer<ZoomState> { value ->
        if (active()) {
            onZoom(value)
            if (!rangeLogged) {
                Diag.i("optic range $route min=${value.minZoomRatio} max=${value.maxZoomRatio} initial=${value.zoomRatio}")
                rangeLogged = true
            }
        }
    }
    private val stream = Observer<PreviewView.StreamState> { value ->
        if (active()) onStreaming(value == PreviewView.StreamState.STREAMING)
    }

    init {
        info?.cameraState?.observe(owner, state)
        info?.zoomState?.observe(owner, zoom)
        finder.previewStreamState.observe(owner, stream)
    }

    override fun close() {
        info?.cameraState?.removeObserver(state)
        info?.zoomState?.removeObserver(zoom)
        finder.previewStreamState.removeObserver(stream)
    }
}

/** SurfaceRequests are posted to the main executor. Unlike observations, an obsolete
 * request must also be explicitly completed: forwarding it can replace the new
 * lens's target in the shared PreviewView, and ignoring it can leave CameraX waiting. */
internal fun ownedFinderSurface(
    active: () -> Boolean,
    finder: Preview.SurfaceProvider,
    observe: (SurfaceRequest) -> Unit,
): Preview.SurfaceProvider = Preview.SurfaceProvider { request ->
    if (!active()) {
        request.willNotProvideSurface()
    } else {
        // Optional colour/effect bookkeeping must never disable the live preview.
        try {
            observe(request)
        } catch (e: RuntimeException) {
            Diag.w("optional finder surface metadata unavailable: ${e.javaClass.simpleName}")
        }
        finder.onSurfaceRequested(request)
    }
}
