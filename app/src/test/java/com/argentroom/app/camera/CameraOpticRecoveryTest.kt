// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Inventories are controlled topology fixtures, not OEM device claims. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraOpticRecoveryTest {
    private fun l(parent:String,child:String?,mm:Int=75,front:Boolean=false)=
        CameraHardwareLens("camera:$parent"+(child?.let{"/physical:$it"}?:""),parent,child,front,mm,
            10.9f,emptyList(),emptyList(),null,maxDigitalZoom=8f)
    @Test fun separateTeleAndMultipleParentsAreOneChoiceWithAllRealRoutes(){
        val main=l("wide",null,23);val sameFocalOther=l("dual","different");val direct=l("tele",null)
        val p=l("first","tele");val other=l("second","tele")
        val all=listOf(main,p,other,direct,sameFocalOther,p,l("front","tele",front=true))
        assertEquals(listOf(main,direct,sameFocalOther,all.last()),publicCameraLensChoices(all))
        val attempts=opticBindAttempts(direct,all)
        assertEquals(listOf(direct,direct,p,p,other,other),attempts.map{it.route})
        assertEquals(listOf(false,true,false,true,false,true),attempts.map{it.compatible})
        for(i in attempts.indices) assertEquals(if(i==attempts.lastIndex)OpticRetry.EXHAUSTED else OpticRetry.NEXT,
            opticRetry(attempts,i,attempts[i],true,false,false))
    }
    @Test fun overlappingGroupsWithoutDirectIdRemainOneManualChoiceAndDontGuessEqualFocals(){
        val t=l("sat-a","T");val alias=l("sat-b","T");val other=l("sat-b","U")
        val all=listOf(t,alias,other)
        assertEquals(listOf(t,other),publicCameraLensChoices(all))
        assertEquals(listOf(t,alias),opticBindAttempts(t,all).map{it.route}.distinct())
        assertEquals(listOf(t),publicCameraLensChoices(listOf(t)))
        assertTrue(publicCameraLensChoices(listOf(l("only",null))).isEmpty())
    }
    @Test fun staleOrBusyCannotAdvanceAndExperimentCannotTurnIntoAJpeg(){
        val r=l("sat","tele");val a=opticBindAttempts(r,listOf(r))
        assertEquals(OpticRetry.KEEP,opticRetry(a,1,a[0],true,false,false))
        assertEquals(OpticRetry.KEEP,opticRetry(a,0,a[0],false,false,false))
        assertEquals(OpticRetry.KEEP,opticRetry(a,0,a[0],true,true,false))
        assertEquals(OpticRetry.EXHAUSTED,opticRetry(a,0,a[0],true,false,true))
        assertFalse(ordinaryRawCandidate(false,true,true))
    }
    @Test fun compatibleOutputUsesRealCameraXResolutionFilterInSensorOrientation(){
        val missing=Size(8000,6000);val full=Size(4000,3000);val small=Size(1600,1200)
        val offered=listOf(missing,full,small)
        val selector=opticStreamSelector(listOf(full,small,Size(6000,8000)))
        val filter=requireNotNull(selector.resolutionFilter)
        assertEquals(listOf(full,small),filter.filter(offered,0))
        assertEquals(listOf(full,small),filter.filter(offered,90))
        assertTrue(filter.filter(listOf(missing),270).isEmpty())
        assertNull(opticStreamSelector(emptyList()).resolutionFilter)
    }
    @Test fun standaloneOrPinnedViewNeverOffersOtherModulesZoomRange(){
        val p=l("P","T");val d=l("T",null)
        assertEquals(.6f..100f,finderZoomRange(null,.6f,100f))
        assertEquals(1f..8f,finderZoomRange(p,.6f,100f))
        assertEquals(1f..4f,finderZoomRange(d,.6f,4f))
        assertEquals(1f..1f,finderZoomRange(p.copy(maxDigitalZoom=null),.6f,20f))
        assertNull(finderZoomRange(d,Float.NaN,4f))
    }
}
