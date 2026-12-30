// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.ImageFormat
import android.util.Size
import android.view.Surface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class NativeOpticPolicyTest {
    private fun route(parent:String,child:String?,mm:Int,raw:List<Size> = listOf(Size(4096,3072)),
        preview:List<Size> = listOf(Size(1920,1440),Size(1280,960),Size(640,480)),
        bayer:List<Int>?=listOf(0,1,1,2))=NativeOpticRoute(parent,child,listOf(6f),mm,90,raw,listOf(Size(4096,3072)),preview,bayer)

    @Test fun realParentAndPinnedRoutesAreAliasesOnlyWhenSensorIdentityMatches(){
        val main=route("0","0",23)
        val ultra=route("0","1",18)
        val tele=route("0","2",75)
        val independentTele=route("2",null,75)
        val unrelated=route("3",null,75)
        val modules=nativeOpticModules(listOf(main,ultra,tele,independentTele,unrelated))
        assertEquals(listOf("1","0","2","3"),modules.map{it.sensor})
        val attempts=nativeOpticAttempts(modules.first{it.sensor=="2"},NativeOpticFormat.RAW)
        assertEquals("2",attempts[0].route.parent);assertNull(attempts[0].route.child)
        assertEquals("0",attempts[1].route.parent);assertEquals("2",attempts[1].route.child)
        assertTrue(attempts.all{it.route.sensor=="2"&&it.format==NativeOpticFormat.RAW})
    }

    @Test fun noRawDoesNotBecomeJpegWithoutSelectingJpeg(){
        val m=nativeOpticModules(listOf(route("0","1",18,raw=emptyList()))).single()
        assertTrue(nativeOpticAttempts(m,NativeOpticFormat.RAW).isEmpty())
        assertTrue(nativeOpticAttempts(m,NativeOpticFormat.JPEG).isNotEmpty())
        val other=nativeOpticModules(listOf(route("5",null,50,bayer=null))).single()
        assertTrue(other.rawAdvertised) // advertised, not an admitted native Bayer tuple
        assertTrue(nativeOpticAttempts(other,NativeOpticFormat.RAW).isEmpty())
    }

    @Test fun largestNormalMapAndConservativeFallbackRemainInFormatAndSensor(){
        val sizes=listOf(Size(8192,6144),Size(4096,3072),Size(2048,1536))
        val m=nativeOpticModules(listOf(route("0","2",75,sizes))).single()
        val a=nativeOpticAttempts(m,NativeOpticFormat.RAW)
        assertEquals(sizes.first(),a.first().image)
        assertTrue(a.any{it.image==sizes[1]});assertTrue(a.any{it.image==sizes.last()})
        assertTrue(a.all{it.format==NativeOpticFormat.RAW&&it.route.sensor=="2"&&it.previewMatchesStill})
        assertTrue(a.size<=8)
    }

    @Test fun overlappingMaximumGeometryDoesNotAuthorizeAnOrdinaryDng(){
        val binned=Size(4096,3072);val full=Size(8192,6144);val cropped=Size(2048,1536)
        assertEquals(listOf(binned),nativeDngSizeChoices(listOf(full,binned,cropped),
            listOf(full,binned),listOf(full)))
        val route=route("0","2",75,raw=listOf(full)).copy(dngRaw=emptyList())
        val module=nativeOpticModules(listOf(route)).single()
        assertTrue(module.rawAdvertised)
        assertTrue(nativeOpticAttempts(module,NativeOpticFormat.RAW).isEmpty())
    }

    @Test fun aDifferentPreviewAspectIsAnExplicitNotHiddenDifference(){
        val m=nativeOpticModules(listOf(route("0","2",75,preview=listOf(Size(1920,1080))))).single()
        val a=nativeOpticAttempts(m,NativeOpticFormat.RAW)
        assertTrue(a.isNotEmpty());assertFalse(a.first().previewMatchesStill)
    }

    @Test fun aRejectedMatchingFinderCanRecoverWithoutChangingTheSelectedSensorOrStill(){
        val large=Size(4032,3024)
        val fourThree=Size(1440,1080)
        val wide=Size(1280,720)
        val pinned=route("0","2",75,raw=listOf(large),
            preview=listOf(Size(3840,2160),wide,fourThree,Size(640,360)))
        val module=nativeOpticModules(listOf(pinned)).single()
        for(format in NativeOpticFormat.entries){
            val attempts=nativeOpticAttempts(module,format)
            assertEquals(listOf(fourThree,wide),attempts.map{it.preview})
            assertTrue(attempts.first().previewMatchesStill)
            // Synthetic HAL refuses the first two-stream configuration.
            val recovered=attempts.drop(1).firstOrNull{it.preview==wide}!!
            assertFalse(recovered.previewMatchesStill)
            assertSame(pinned,recovered.route);assertEquals(format,recovered.format)
            assertEquals(if(format==NativeOpticFormat.RAW)large else pinned.jpeg.single(),recovered.image)
        }
    }

    @Test fun alternatePreviewCannotDisplaceAnyExistingReadoutIfRetryBudgetIsFull(){
        val sizes=listOf(Size(10000,7500),Size(6400,4800),Size(4000,3000),Size(2000,1500))
        val matching=listOf(Size(1440,1080),Size(640,480))
        val r=route("p","t",75,raw=sizes,preview=matching)
        fun pairs(route:NativeOpticRoute)=nativeOpticAttempts(
            nativeOpticModules(listOf(route)).single(),NativeOpticFormat.RAW
        ).map{it.image to it.preview}
        val old=pairs(r)
        assertEquals(8,old.size)
        assertEquals(old,pairs(r.copy(preview=matching+Size(1280,720))))
    }

    @Test fun sameFramePairsOnlyExactPhysicalTimestampDimensionsAndFormat(){
        val f=ImageFormat.RAW_SENSOR
        assertTrue(nativeSameFrame(42,42,98765,98765,f,f,4096,3072,4096,3072))
        assertFalse(nativeSameFrame(42,41,98765,98765,f,f,4096,3072,4096,3072))
        assertFalse(nativeSameFrame(42,42,98764,98765,f,f,4096,3072,4096,3072))
        assertFalse(nativeSameFrame(42,42,null,98765,f,f,4096,3072,4096,3072))
        assertFalse(nativeSameFrame(42,42,98765,98765,f,ImageFormat.RAW10,4096,3072,4096,3072))
        assertFalse(nativeSameFrame(42,42,98765,98765,f,f,4096,3072,2048,1536))
    }

    @Test fun lastRowPaddingNotRequiredButOneByteTruncationFails(){
        assertTrue(nativeRaw16Extent(7,5,20,2,94))
        assertFalse(nativeRaw16Extent(7,5,20,2,93))
        assertTrue(nativeRaw16Extent(7,5,32,4,154))
        assertFalse(nativeRaw16Extent(7,5,32,4,153))
        assertFalse(nativeRaw16Extent(7,5,13,2,1000))
        assertFalse(nativeRaw16Extent(7,5,20,1,1000))
        assertFalse(nativeRaw16Extent(32769,12,65538,2,Long.MAX_VALUE))
    }

    @Test fun rearExifUsesSensorAndDeviceRotation(){
        assertEquals(6,nativeRearExif(90,Surface.ROTATION_0))
        assertEquals(1,nativeRearExif(90,Surface.ROTATION_90))
        assertEquals(8,nativeRearExif(90,Surface.ROTATION_180))
        assertEquals(3,nativeRearExif(90,Surface.ROTATION_270))
        assertNull(nativeRearExif(45,Surface.ROTATION_0))
    }

    @Test fun previewSurfaceRemainsWithActualOwnerUntilReleaseEvenDuringNewFormat(){
        val route=NativeOpticRoute("0","2",listOf(6f),75,90,listOf(Size(4000,3000)),
            listOf(Size(4000,3000)),listOf(Size(640,480)),listOf(0,1,1,2))
        val raw=NativeOpticTuple(route,NativeOpticFormat.RAW,Size(4000,3000),Size(640,480))
        val jpg=raw.copy(format=NativeOpticFormat.JPEG)
        assertEquals(raw,nativeDisplayedTuple(raw,false,jpg))
        assertEquals(raw,nativeDisplayedTuple(raw,false,null))
        assertEquals(jpg,nativeDisplayedTuple(raw,true,jpg))
        assertNull(nativeDisplayedTuple(raw,true,null))
    }
}
