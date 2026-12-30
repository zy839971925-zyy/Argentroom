// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.graphics.Bitmap
import com.argentroom.app.export.ExportEdgeEvidence
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportEdgeEvidenceTest {
    @Test fun floatRailsCountInjectedWhiteAndNonFiniteWithoutMutatingBufferWindow() {
        val w = 19
        val h = 17
        val buf = ByteBuffer.allocateDirect(4 + w*h*12 + 4).order(ByteOrder.nativeOrder())
        buf.putInt(0, 0x12345678)
        buf.position(4)
        buf.limit(4+w*h*12)
        val samples = buf.asFloatBuffer()
        repeat(w*h*3) { samples.put(.3f) }
        fun pixel(x: Int,y: Int,r: Float,g: Float,b: Float) {
            val off = (y*w+x)*3
            samples.put(off,r); samples.put(off+1,g); samples.put(off+2,b)
        }
        pixel(0,0,1f,1f,1f)
        pixel(1,0,1.1f,1f,1f)
        pixel(18,0,1f,1f,1f)
        pixel(0,1,1f,1f,1f) // right edge to next row is NOT one run
        pixel(2,0,Float.NaN,1f,1f)
        pixel(3,0,Float.POSITIVE_INFINITY,1f,1f)
        pixel(0,8,1f,1f,1f)
        pixel(2,16,1f,1f,1f) // not in diagnostic region
        val original = ByteArray(buf.remaining()).also { buf.duplicate().get(it) }
        val result = requireNotNull(ExportEdgeEvidence.scanFloat(buf,w,h))
        assertEquals(ExportEdgeEvidence.Rail(w*8,4,2,0,2),result.top)
        assertEquals(ExportEdgeEvidence.Rail(w*8,1,0,0,1),result.next)
        assertEquals(4,buf.position())
        assertEquals(4+w*h*12,buf.limit())
        assertEquals(ByteOrder.nativeOrder(),buf.order())
        assertEquals(0x12345678,buf.getInt(0))
        val after = ByteArray(buf.remaining()).also { buf.duplicate().get(it) }
        assertArrayEquals(original,after)
        assertNull(ExportEdgeEvidence.scanFloat(buf,w,h+1))
        assertNull(ExportEdgeEvidence.scanFloat(buf,32769,h))
    }

    @Test fun validAllWhiteRowAndTransparencyRemainObservationsNotAnError() {
        val bmp = Bitmap.createBitmap(19,9,Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(0xff333333.toInt())
            for (x in 0 until bmp.width) bmp.setPixel(x,0,0xffffffff.toInt())
            bmp.setPixel(1,1,0xffffffff.toInt())
            bmp.setPixel(2,1,0xffffffff.toInt())
            bmp.setPixel(3,1,0x00ffffff)
            bmp.setPixel(4,8,0xfffafafa.toInt())
            val before = IntArray(bmp.width*bmp.height)
            bmp.getPixels(before,0,bmp.width,0,0,bmp.width,bmp.height)
            val rails = requireNotNull(ExportEdgeEvidence.scanBitmap(bmp))
            assertEquals(ExportEdgeEvidence.Rail(152,21,0,1,19),rails.top)
            assertEquals(ExportEdgeEvidence.Rail(19,1,0,0,1),rails.next)
            val after = IntArray(before.size)
            bmp.getPixels(after,0,bmp.width,0,0,bmp.width,bmp.height)
            assertArrayEquals(before,after)
        } finally {
            bmp.recycle()
        }
        assertNull(ExportEdgeEvidence.scanBitmap(bmp))
    }
}
