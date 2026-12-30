// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.*
import com.argentroom.engine.LinearImage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class SourceExposureMeterTest {
    @Test fun explicitTargetAndWindowHaveDifferentExposure() {
        val region=MeteringRegion(0,0,321,247)
        fun sample(x:Int,y:Int)=if(x in 125..196&&y in 67..144)2.0 else .046
        val subject=measurePointExposure(321,247,region,.1f,.8f,0,::sample)!!
        val window=measurePointExposure(321,247,region,.5f,.43f,0,::sample)!!
        assertEquals(2f,subject.ev,.0001f)
        assertEquals(-3.4422224f,window.ev,.0001f)
        assertTrue(subject.ev>window.ev)
        assertEquals("spot_point",subject.method)
    }

    @Test fun deepCropAndRotationDescribeTheExactOrientedSourcePatch() {
        val region=MeteringRegion(115,71,93,73)
        val finder=centeredFinderRegion(region,1f)!!
        assertEquals(MeteringRegion(125,71,73,73),finder)
        val x=143;val y=125
        val sourceW=312;val sourceH=252
        val sample:(Int,Int)->Double={a,b->if(a in x-5..x+5&&b in y-5..y+5).046 else .736}
        val a=measurePointExposure(sourceW,sourceH,finder,.25f,.75f,0,sample)!!
        val r=MeteringRegion(sourceH-finder.y-finder.height,finder.x,finder.height,finder.width)
        val b=measurePointExposure(sourceH,sourceW,r,.25f,.25f,90,{u,v->sample(v,sourceH-1-u)})!!
        assertEquals(2f,a.ev,0f)
        assertEquals(a.ev,b.ev,0f)
        assertEquals(1f-a.y!!,b.x!!,1e-6f);assertEquals(a.x!!,b.y!!,1e-6f)
        assertEquals(90,b.rotation)
    }

    @Test fun invalidPixelsInvalidGeometryAndCancelledWorkNeverMeasure() {
        val bounds=MeteringRegion(0,0,37,43)
        assertNull(measurePointExposure(37,43,bounds,.5f,.5f,0,{_,_->0.0}))
        assertNull(measurePointExposure(37,43,bounds,.5f,.5f,0,{_,_->-0.2}))
        assertNull(measurePointExposure(37,43,bounds,.5f,.5f,0,{_,_->Double.NaN}))
        assertNull(measurePointExposure(37,43,bounds,Float.NaN,.5f,0,{_,_->.184}))
        assertNull(measurePointExposure(36,43,bounds,.5f,.5f,0,{_,_->.184}))
        assertNull(centeredFinderRegion(MeteringRegion(0,0,300,400),4f/3f))
        assertNull(centeredFinderRegion(bounds,Float.POSITIVE_INFINITY))
        try{
            measurePointExposure(37,43,bounds,.5f,.5f,0,{_,_->.184}){throw CancellationException()}
            fail("cancelled measurement returned a result")
        }catch(_:CancellationException){}
    }

    @Test fun individualHotPixelsDoNotControlSubjectAndExtremeGainIsBounded() {
        val region=MeteringRegion(0,0,501,501)
        val stable=measurePointExposure(501,501,region,.5f,.5f,0,{x,y->if((x+y)%11==0)100.0 else .184})!!
        assertEquals(0f,stable.ev,.0001f)
        val shadow=measurePointExposure(501,501,region,.5f,.5f,0,{_,_->.001})!!
        val high=measurePointExposure(501,501,region,.5f,.5f,0,{_,_->100.0})!!
        assertEquals(6f,shadow.ev,0f);assertEquals(-6f,high.ev,0f)
    }

    @Test fun readsRealLinearImageLeaseWithoutChangingBytes() {
        val w=321;val h=247
        val data=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        val floats=data.asFloatBuffer()
        while(floats.hasRemaining())floats.put(.046f)
        val saved=ByteArray(data.capacity());data.duplicate().get(saved)
        LinearImage(data,w,h).use{image->
            val result=measureLinearPoint(image,MeteringRegion(0,0,w,h),.5f,.5f,0)!!
            assertEquals(2f,result.ev,.00001f)
            assertEquals(.5f,result.x!!,.002f)
        }
        val after=ByteArray(data.capacity());data.duplicate().get(after)
        assertArrayEquals(saved,after)
        LinearImage(data,w,h,"sRGB").use{image->
            assertNull(measureLinearPoint(image,MeteringRegion(0,0,w,h),.5f,.5f,0))
        }
    }
}
