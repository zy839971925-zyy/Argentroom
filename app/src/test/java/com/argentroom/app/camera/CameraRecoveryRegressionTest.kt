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
    @Test fun completeActiveAreaInFullRawPlaneIsNotDigitalCrop(){
        val full=Rect(0,0,3264,2448)
        val pixels=Size(3264,2448)
        // The dimensions come from a public geometry report. Optical-black
        // margins here are deliberately synthetic, not a claim about that HAL.
        val pre=Rect(8,4,3256,2444)
        fun issue(raw:Rect?,image:Rect=pre,allow:Boolean=true,mode:Int?=0,bin:Boolean?=false,
            active:Rect=pre,pixel:Size=pixels)=ordinaryGeometryIssue(mode,bin,raw,image,full,active,pixel,allow)
        assertNull(issue(null))
        assertNull(issue(Rect(pre)))
        assertNull(issue(Rect(full)))
        // Only the caller that independently checks the DNG ActiveArea and
        // layout can opt into this compatibility case.
        assertEquals("buffer_crop",issue(null,allow=false))
        assertEquals("buffer_crop",issue(null,Rect(8,4,3255,2444)))
        assertEquals("buffer_crop",issue(null,Rect(0,0,3248,2440)))
        assertEquals("buffer_crop",issue(null,Rect(9,4,3257,2444)))
        assertEquals("raw_crop",issue(Rect(80,40,3200,2400)))
        assertEquals("raw_crop",issue(Rect()))
        assertEquals("raw_binning",issue(null,bin=true))
        assertEquals("pixel_mode",issue(null,mode=1))
        assertEquals("sensor_area",issue(null,active=Rect(-1,0,3263,2448)))
        assertEquals("sensor_area",issue(null,active=Rect(1,0,3265,2448)))
        assertEquals("sensor_area",issue(null,active=Rect(0,0,0,0)))
        // An active-only-sized readout is also a documented DngCreator size;
        // its buffer origin is zero, not the full pixel-array offset.
        val activeOnly=Rect(0,0,pre.width(),pre.height())
        assertNull(ordinaryGeometryIssue(0,false,pre,activeOnly,activeOnly,pre,pixels,true))
        assertEquals("buffer_crop",ordinaryGeometryIssue(0,false,pre,pre,activeOnly,pre,pixels,true))
    }
    @Test fun rearRawChildAndOpticalStopPreferOnlyItsExactNativeCandidate(){
        val wideSize=Size(3264,2448)
        val mainSize=Size(4096,3072)
        fun lens(parent:String,child:String?,size:Size,f:Float,diagonal:Double,front:Boolean=false)=CameraHardwareLens(
            "lens:$parent/$child",parent,child,front,null,f,listOf(size),listOf(size),null,
            focalChoicesMm=listOf(f),sensorDiagonalMm=diagonal)
        val main=lens("0","2",mainSize,5.56f,kotlin.math.hypot(8.257,6.193))
        val wide=lens("0","3",wideSize,1.6f,kotlin.math.hypot(3.674,2.760))
        fun native(l:CameraHardwareLens,dng:List<Size> = l.rawSizes)=NativeOpticRoute(l.logicalId,l.physicalId,
            l.focalChoicesMm,null,90,l.rawSizes,l.jpegSizes,listOf(Size(1280,960)),listOf(0,1,1,2),dng)
        val modules=nativeOpticModules(listOf(native(main),native(wide)))
        val wideStop=opticalAnchors(main,listOf(main,wide)).first()
        assertEquals(.64637f,wideStop.ratio,.0001f)
        assertEquals("3",preferredPinnedNativeRaw(wide,modules,rawRequested=true,nativeControlsSuitable=true))
        assertEquals("3",preferredPinnedNativeRaw(wideStop.route,modules,true,true))
        val attempts=nativeOpticAttempts(modules.single{it.sensor=="3"},NativeOpticFormat.RAW)
        assertTrue(attempts.isNotEmpty());assertTrue(attempts.all{it.route.sensor=="3"&&it.image==wideSize})
        assertFalse(attempts.any{it.image==mainSize})
        // Never select another optical module when the requested one lacks a
        // matching public route or normal DNG geometry, never switch format.
        assertNull(preferredPinnedNativeRaw(wide,modules.filter{it.sensor!="3"},true,true))
        assertNull(preferredPinnedNativeRaw(wide,nativeOpticModules(listOf(native(wide,emptyList()))),true,true))
        assertNull(preferredPinnedNativeRaw(wide,modules,false,true))
        assertNull(preferredPinnedNativeRaw(wide,modules,true,false))
        assertNull(preferredPinnedNativeRaw(wide.copy(front=true),modules,true,true))
        assertNull(preferredPinnedNativeRaw(null,modules,true,true))
        assertNull(preferredPinnedNativeRaw(main.copy(physicalId=null),modules,true,true))
        // Direct alias is another route into the SAME globally identified sensor.
        val both=nativeOpticModules(listOf(native(wide),native(wide).copy(parent="3",child=null)))
        assertEquals("3",preferredPinnedNativeRaw(wide,both,true,true))
        assertTrue(nativeOpticAttempts(both.single(),NativeOpticFormat.RAW).all{it.route.sensor=="3"})
    }
    @Test fun autoUnityTapDoesNotEnterNativePhysicalLock(){
        fun lens(parent:String,child:String?)=CameraHardwareLens("lens:$parent/$child",parent,child,false,null,1f,
            emptyList(),emptyList(),null)
        val main=lens("0","2");val wide=lens("0","3")
        val unity=OpticAnchor(1f,main)
        val bound=FinderSession("0",false,null)
        assertTrue(retainAutoUnityStop(unity,main,bound,.5f..10f))
        assertTrue(retainAutoUnityStop(OpticAnchor(1f,lens("2",null)),main,bound,1f..10f))
        assertFalse(retainAutoUnityStop(OpticAnchor(.64637f,wide),main,bound,.5f..10f))
        assertFalse(retainAutoUnityStop(OpticAnchor(1f,wide),main,bound,1f..10f))
        assertFalse(retainAutoUnityStop(unity,main,bound.copy(logicalId="4"),.5f..10f))
        assertFalse(retainAutoUnityStop(unity,main,bound.copy(optic=FinderOptic.from(main)),1f..10f))
        assertFalse(retainAutoUnityStop(unity,main,bound,null))
        assertFalse(retainAutoUnityStop(unity,null,bound,1f..10f))
        assertFalse(retainAutoUnityStop(unity,main,null,1f..10f))
    }
    @Test fun actualFocalContradictionCannotBecomeExpectedCalibration(){
        assertFalse(nativeFocalContradicts(listOf(1.6f),null))
        assertFalse(nativeFocalContradicts(listOf(1.6f),Float.NaN))
        assertFalse(nativeFocalContradicts(emptyList(),5.56f))
        assertFalse(nativeFocalContradicts(listOf(1.6f),1.61f))
        assertTrue(nativeFocalContradicts(listOf(1.6f),5.56f))
        assertTrue(nativeFocalContradicts(listOf(5.56f),1.6f))
        assertFalse(nativeFocalContradicts(listOf(6.2f,17.1f),17.12f))
        assertTrue(nativeFocalContradicts(listOf(6.2f,17.1f),2.57f))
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
