// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.SurfaceTexture
import android.util.Size
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.impl.CameraInternal
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real CameraX SurfaceRequests and futures, controlled callback order, no physical handset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FinderPreviewSurfaceTest {
    private fun request() = SurfaceRequest(Size(640, 480),
        Proxy.newProxyInstance(CameraInternal::class.java.classLoader, arrayOf(CameraInternal::class.java)) { _, m, _ ->
            error("The binding router must not query camera hardware: ${m.name}")
        } as CameraInternal, Runnable { error("Refusal must not invalidate the active route") })

    @Test fun disposedLensCannotReplaceLivePreviewAndClosesOnlyItsOwnRequest() {
        val stale = request()
        val current = request()
        val seen = mutableListOf<SurfaceRequest>()
        val observed = mutableListOf<SurfaceRequest>()
        val view = Preview.SurfaceProvider { seen.add(it) }
        var oldActive = true
        val old = ownedFinderSurface({oldActive}, view) { observed.add(it) }
        val live = ownedFinderSurface({true}, view) { observed.add(it) }
        val lateDelivery = { old.onSurfaceRequested(stale) } // queued before rebinding
        oldActive = false
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        try {
            live.onSurfaceRequested(current)
            lateDelivery()
            assertEquals(listOf(current),seen)
            assertEquals(listOf(current),observed)
            assertTrue(stale.isServiced)
            assertFalse(current.isServiced)
            var result = -1
            stale.provideSurface(surface, Executor { it.run() }) { result = it.resultCode }
            assertEquals(SurfaceRequest.Result.RESULT_WILL_NOT_PROVIDE_SURFACE,result)
        } finally {
            current.willNotProvideSurface()
            stale.willNotProvideSurface()
            current.deferrableSurface.close(); stale.deferrableSurface.close()
            surface.release(); texture.release()
        }
    }

    @Test fun optionalDisplayMetadataFailureStillForwardsTheSameLiveRequest() {
        val req = request()
        val seen = mutableListOf<SurfaceRequest>()
        try {
            val live=ownedFinderSurface({true},Preview.SurfaceProvider { seen.add(it) }) { throw IllegalStateException("display effect not available") }
            live.onSurfaceRequested(req)
            assertEquals(listOf(req),seen)
            assertFalse(req.isServiced)
        } finally { req.willNotProvideSurface(); req.deferrableSurface.close() }
    }
}
