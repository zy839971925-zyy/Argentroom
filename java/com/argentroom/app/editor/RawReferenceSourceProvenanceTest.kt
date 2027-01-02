// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.engine.LinearImage
import com.argentroom.libraw.WhiteBalance
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RawReferenceSourceProvenanceTest {
    private fun image()= LinearImage.fromDataLease(
        ByteBuffer.allocateDirect(3*4).order(ByteOrder.nativeOrder()),1,1,
        lease=AutoCloseable {},
    )
    private fun request()=DecodedSourceCache.Request("content://source/raw","RAW",false,
        WhiteBalance.AS_SHOT,5500f,0f,0f,0f,"",0,640)

    @Test fun unknownOrPlatformFallbackCannotBecomeIndependentRaw() {
        val cache=DecodedSourceCache()
        try {
            val first=cache.beginRequest(request())
            assertTrue(cache.publish(first,image()))
            requireNotNull(cache.acquire(first)).use { assertFalse(it.identity.nativeRaw) }
            assertTrue(cache.publish(first,image(),inputNativeRaw=true))
            requireNotNull(cache.acquire(first)).use { real ->
                assertTrue(real.identity.nativeRaw)
                assertTrue(cache.publish(first,image(),inputNativeRaw=false))
                assertTrue(real.identity.retired)
                requireNotNull(cache.acquire(first)).use { assertFalse(it.identity.nativeRaw) }
            }
        } finally { cache.invalidate() }
    }
    @Test fun artisticCopyInheritsEvidenceFromActualNeutralDecode() {
        val neutral=DecodedSourceCache();val creative=DecodedSourceCache()
        try {
            val key=neutral.beginRequest(request())
            val adjusted=creative.beginRequest(request().copy(creativeTemp=1f))
            assertTrue(neutral.publish(key,image(),inputNativeRaw=true))
            assertTrue(creative.publish(adjusted,image(),requireNotNull(neutral.acquire(key))))
            requireNotNull(creative.acquire(adjusted)).use{assertTrue(it.identity.nativeRaw)}
            assertTrue(neutral.publish(key,image(),inputNativeRaw=false))
            assertTrue(creative.publish(adjusted,image(),requireNotNull(neutral.acquire(key))))
            requireNotNull(creative.acquire(adjusted)).use{assertFalse(it.identity.nativeRaw)}
        } finally { creative.invalidate();neutral.invalidate() }
    }
}
