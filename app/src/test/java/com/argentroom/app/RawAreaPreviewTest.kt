// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.app.render.GradeCache
import com.argentroom.app.render.ProxyDiskCache
import com.argentroom.app.render.EXPORT_MAX_EDGE_PX
import com.argentroom.app.source.SourceKind
import com.argentroom.app.source.rawAreaPreviewAllowed
import com.argentroom.app.source.rawCropFitAllowed
import com.argentroom.app.editor.matchesGradeDecode
import com.argentroom.engine.LinearImage
import com.argentroom.libraw.RawDecoder
import com.argentroom.libraw.WhiteBalance
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class RawAreaPreviewTest {
    private val request = DecodedSourceCache.Request(
        uri = "content://test/raw",kind = SourceKind.RAW.name,authorizationRequired = false,
        whiteBalance = WhiteBalance.AS_SHOT,temperature = 5500f,tint = 1f,
        creativeTemp = 0f,creativeTint = 0f,filmBalance = "",rotationDegrees = 0,maxEdge = 2000,
    )
    private fun image() = LinearImage(ByteBuffer.allocateDirect(2*2*3*4).order(ByteOrder.nativeOrder()),2,2)

    @Test fun previewGateNeverAltersExportsOrSpatialCleanup() {
        assertFalse(RawDecoder.Settings().areaPreview)
        assertTrue(rawAreaPreviewAllowed(SourceKind.RAW,true,0f,2048))
        assertTrue(rawAreaPreviewAllowed(SourceKind.RAW,true,0f,8192))
        assertFalse(rawAreaPreviewAllowed(SourceKind.RAW,true,0f,8193))
        assertFalse(rawAreaPreviewAllowed(SourceKind.RAW,true,0f,EXPORT_MAX_EDGE_PX))
        assertFalse(rawAreaPreviewAllowed(SourceKind.RAW,false,0f,2048))
        assertFalse(rawAreaPreviewAllowed(SourceKind.RAW,true,3f,2048))
        assertFalse(rawAreaPreviewAllowed(SourceKind.RAW,true,Float.NaN,2048))
        assertFalse(rawAreaPreviewAllowed(SourceKind.PHOTO,true,0f,2048))
        assertFalse(rawAreaPreviewAllowed(SourceKind.DEMO,true,0f,2048))
    }

    @Test fun onlyAnEnlargedRawCropBucketUsesFitAndOwnsItsCacheKeys() {
        val size = .375f to .5f
        assertFalse(RawDecoder.Settings().cropFitPreview)
        assertTrue(rawCropFitAllowed(SourceKind.RAW, false, true, size, 512, 1024))
        assertFalse(rawCropFitAllowed(SourceKind.PHOTO, false, true, size, 512, 1024))
        assertFalse(rawCropFitAllowed(SourceKind.RAW, true, true, size, 512, 1024))
        assertFalse(rawCropFitAllowed(SourceKind.RAW, false, false, size, 512, 1024))
        assertFalse(rawCropFitAllowed(SourceKind.RAW, false, true, size, 512, 512))
        assertFalse(rawCropFitAllowed(SourceKind.RAW, false, true, size, 512, EXPORT_MAX_EDGE_PX))
        val old = request.copy(maxEdge = 1024)
        val fit = old.copy(rawCropFit = true)
        val grade = GradeCache.DecodeKey(old.uri, old.kind, old.whiteBalance, old.temperature,
            old.tint, 0f, 0f, "", 0, 1024, rawCropFit = true)
        assertFalse(old.matchesGradeDecode(grade))
        assertTrue(fit.matchesGradeDecode(grade))
        assertNotEquals(ProxyDiskCache.cacheKey(old, "source", "app"),
            ProxyDiskCache.cacheKey(fit, "source", "app"))
        val cache = DecodedSourceCache()
        try {
            val stale = cache.beginRequest(old)
            val current = cache.beginRequest(fit)
            assertFalse(cache.publish(stale, image()))
            assertTrue(cache.publish(current, image()))
        } finally { cache.invalidate() }
    }

    @Test fun distinctProxyKeysAndRetirementRejectOldLateDecode() {
        val area = request.copy(rawAreaPreview = true)
        assertNotEquals(request,area)
        assertNotEquals(ProxyDiskCache.cacheKey(request,"same source","same app"),
            ProxyDiskCache.cacheKey(area,"same source","same app"))
        val cache=DecodedSourceCache()
        try {
            val legacy = cache.beginRequest(request)
            val old=cache.beginRequest(area)
            assertFalse(cache.publish(legacy,image()))
            assertTrue(cache.publish(old,image()))
            cache.acquire(old)!!.use { assertTrue(it.rawAreaPreview) }
            val back = cache.beginRequest(request)
            assertFalse(cache.publish(old,image()))
            assertTrue(cache.publish(back,image()))
            cache.acquire(back)!!.use { assertFalse(it.rawAreaPreview) }
        } finally { cache.invalidate() }
    }

    @Test fun displayPreferenceIsNotARecipeOrEngineSetting() {
        val state=ParamsState()
        val recipe=Presets.encode(state).toString()
        val parameters=state.toParams()
        assertFalse(state.rawAreaPreview)
        state.rawAreaPreview=true
        assertEquals(recipe,Presets.encode(state).toString())
        assertEquals(parameters,state.toParams())
        state.loadFrom(parameters)
        assertTrue(state.rawAreaPreview)
        val key=GradeCache.DecodeKey(null,"RAW",WhiteBalance.AS_SHOT,5500f,1f,0f,0f,"",0,2048)
        assertNotEquals(key,key.copy(rawAreaPreview=true))
    }
}
