// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Synthetic public Camera2 results; the optical stops are not claims about a specific handset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FinderVariableUnityTest {
    private fun route(id:String, focal:Float, di:Double, stops:List<Float> = listOf(focal))=
        CameraHardwareLens("0/"+id,"0",id,false,null,focal,emptyList(),emptyList(),null,
            focalChoicesMm=stops,sensorDiagonalMm=di,reportedLogicalMulti=false,maxDigitalZoom=3f)
    private val variable=route("main",6f,10.0,listOf(6f,8f))
    private val wide=route("wide",3f,8.0)
    private val long=route("tele",16f,8.0)
    private val cameras=listOf(variable,wide,long)
    private val frame=CameraOpticsObservation("main",8f,1f,physicalOutputResultId="main",logicalCameraId="0")

    @Test fun realMeasuredUnityFramesOtherFixedOpticsButNeverInventsZoomStops() {
        val resolved=resolveActiveCameraOptics(cameras,frame)!!
        assertEquals(8f,resolved.actualFocalMm!!,.001f)
        val marks=opticalAnchors(finderOpticalUnity(cameras,resolved.id),cameras,measuredFinderUnityFocal(resolved,frame))
        assertEquals(listOf("wide","tele"),marks.map{it.route.physicalId})
        assertEquals(.46875f,marks[0].ratio,.0001f);assertEquals(2.5f,marks[1].ratio,.0001f)
        assertEquals("tele",automaticModule(marks,5f,null,false,home=1f..2f)?.route?.physicalId)
        // The user's 1x came from 8mm, not the first 6mm lens-info value.
        assertNotEquals(3.333333f,marks[1].ratio,.01f)
    }
    @Test fun noIdOnlyCropOrContradictoryFrameIsARef() {
        for(bad in listOf(frame.copy(physicalId="other"),frame.copy(physicalOutputResultId=null),
            frame.copy(logicalCameraId="stale"),frame.copy(zoomRatio=null),frame.copy(zoomRatio=2f),
            frame.copy(focalMm=14f),frame.copy(focalMm=Float.NaN),frame.copy(focalMm=null))) {
            assertNull(measuredFinderUnityFocal(variable,bad))
        }
        assertTrue(opticalAnchors(variable,cameras,null).isEmpty())
        assertTrue(opticalAnchors(variable,cameras,FinderUnityFocal("another",8f)).isEmpty())
    }
    @Test fun explicitlyStandaloneAndLogicalAreNotConflated() {
        val solo=variable.copy(id="telecam",logicalId="telecam",physicalId=null)
        val receipt=frame.copy(physicalId=null,logicalCameraId="telecam",physicalOutputResultId=null)
        assertEquals(FinderUnityFocal("telecam",8f),measuredFinderUnityFocal(solo,receipt))
        assertNull(measuredFinderUnityFocal(solo.copy(reportedLogicalMulti=true),receipt))
        assertNull(measuredFinderUnityFocal(solo.copy(reportedLogicalMulti=null),receipt))
        assertNull(measuredFinderUnityFocal(solo,receipt.copy(physicalId="another")))
        assertNull(measuredFinderUnityFocal(long,frame))
    }
}
