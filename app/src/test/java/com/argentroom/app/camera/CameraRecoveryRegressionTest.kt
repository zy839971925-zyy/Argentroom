// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Rect
import android.util.Size
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraRecoveryRegressionTest {
    @Test fun defaultRawHandlesFullExtentSentinelsButRefusesRealCrops(){
        val full=Rect(0,0,4096,3072)
        val size=Size(4096,3072)
        fun checkRaw(raw:Rect?,image:Rect=full,mode:Int?=0,bin:Boolean?=null,pre:Rect=full)=
            ordinaryGeometryIssue(mode,bin,raw,image,full,pre,size)
        assertNull(checkRaw(null))
        assertNull(checkRaw(Rect(full)))
        assertNull(checkRaw(Rect()))
        assertNull(checkRaw(null,mode=null))
        assertEquals("raw_crop",checkRaw(Rect(1,0,4097,3072)))
        assertEquals("raw_crop",checkRaw(Rect(0,0,2048,1536)))
        assertEquals("raw_crop",checkRaw(Rect(),pre=Rect(4,4,4092,3068)))
        assertEquals("buffer_crop",checkRaw(null,Rect(0,0,4096,3000)))
        assertEquals("raw_binning",checkRaw(null,bin=true))
        assertEquals("pixel_mode",checkRaw(null,mode=1))
    }
    @Test fun wideNeverUsesParentOnlySize(){
        val parent=Size(4096,3072)
        val wide=Size(3264,2448)
        assertEquals(listOf(wide),opticStreamSizes(listOf(parent,wide),setOf(wide)))
        assertTrue(opticStreamSizes(listOf(parent),setOf(wide)).isEmpty())
    }
    @Test fun automaticWideStopRequiresMatchingParentAndRealZoomOutRange(){
        fun optic(id:String,f:Float,diagonal:Double)=CameraHardwareLens(
            "0-$id","0",id,false,null,f,emptyList(),emptyList(),null,
            focalChoicesMm=listOf(f),sensorDiagonalMm=diagonal)
        val main=optic("2",5.56f,kotlin.math.hypot(8.257,6.193))
        val wide=optic("3",1.6f,kotlin.math.hypot(3.674,2.760))
        val stop=opticalAnchors(main,listOf(main,wide)).first()
        assertEquals(.64637f,stop.ratio,.0001f)
        assertEquals(.6f,opticMarkLabel(stop.ratio),0f)
        assertTrue(canUseLogicalStop(stop,"0",.6f..10f))
        assertFalse(canUseLogicalStop(stop,"0",1f..10f))
        assertFalse(canUseLogicalStop(stop,"4",.5f..10f))
        assertFalse(canUseLogicalStop(stop,null,null))
        val curve=(0..30).map{zoomTransition(1f,stop.ratio,it/30f)}
        assertEquals(1f,curve.first(),0f)
        assertEquals(stop.ratio,curve.last(),0f)
        assertTrue(curve.zipWithNext().all{(a,b)->a>=b})
    }
    @Test fun nightSuggestionRequiresFreshExposureInCurrentSession(){
        val slot=FinderFrameFacts()
        slot.reset(1)
        slot.record(1,7,200,4,2,2,100,10_000_000L)
        assertFalse(slot.suggestNight(1,300))
        slot.record(1,8,400,4,2,2,800,10_000_000L)
        assertTrue(slot.suggestNight(1,500))
        assertFalse(slot.suggestNight(1,600_000_000L))
        assertFalse(slot.suggestNight(2,500))
        slot.reset(2)
        assertFalse(slot.suggestNight(2,800))
    }
    @Test fun zoomIsMonotonicAndFrameRateIndependent(){
        val once=followZoom(.6f,2f,16)
        val twice=followZoom(followZoom(.6f,2f,8),2f,8)
        assertEquals(once,twice,.00001f)
        assertTrue(once in .6f..2f)
        assertTrue(followZoom(once,.6f,8)<once)
        assertEquals(1f,followZoom(1f,Float.NaN,16),0f)
        var start=.6f
        repeat(60){start=followZoom(start,3f,8)}
        assertEquals(3f,start,0f)
    }
    @Test fun dngHintDoesNotTrustTiffJpegOrTruncatedInput(){
        val dng=byteArrayOf(73,73,42,0,8,0,0,0,1,0,18,-58,1,0,4,0,0,0,1,4,0,0)
        assertTrue(dngHeader(dng.inputStream()))
        assertTrue(dngHeader(byteArrayOf(77,77,0,42,0,0,0,8,0,1,-58,18,0,1,0,0,0,4,1,4,0,0).inputStream()))
        for(n in dng.indices)assertFalse(dngHeader(dng.copyOf(n).inputStream()))
        dng[10]=0
        assertFalse(dngHeader(dng.inputStream()))
        assertFalse(dngHeader(byteArrayOf(-1,-40,-1,-32).inputStream()))
    }
}
