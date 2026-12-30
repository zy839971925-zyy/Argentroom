// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.camera.CameraFilmSpot
import com.argentroom.app.look.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ExposureMeterRecipeTest {
    private fun point()=ParamsState().apply{
        autoExposure=true;autoExposureMethod="spot_point"
        meteringAnchor=ExposureMeterAnchor("spot_point",1.35f,.24f,.81f,90)
        exposureCompensationEv=.35f
    }
    @Test fun pointAndManualCompensationRoundTripEvenWhenDisabled() {
        val s=point();val anchor=s.meteringAnchor!!
        val recipe=JSONObject(Presets.toJsonString(s))
        val r=ParamsState()
        Presets.decode(recipe,r)
        assertEquals(anchor,r.meteringAnchor)
        assertEquals("spot_point",r.autoExposureMethod)
        assertEquals(.35f,r.exposureCompensationEv,0f)
        assertTrue(r.toParams().camera.autoExposureLocked)
        assertEquals(1.35f,r.toParams().camera.autoExposureLockEv,0f)
        r.autoExposure=false
        val dormant=ParamsState().apply{ loadFrom(r.toParams()) }
        assertFalse(dormant.autoExposure)
        assertEquals(anchor,dormant.meteringAnchor)
    }
    @Test fun artLookAndBatchNeverTransferSourcePointOrOverwriteTargetMeter() {
        val source=point()
        val target=ParamsState().apply{
            autoExposure=true;autoExposureMethod="adaptive_matrix"
            meteringAnchor=ExposureMeterAnchor("adaptive_matrix",-.21f)
        }
        val anchor=target.meteringAnchor
        val sourceJson=JSONObject(Presets.toJsonString(source))
        val targetJson=JSONObject(Presets.toJsonString(target))
        Presets.decodeLook(sourceJson,target)
        assertEquals(anchor,target.meteringAnchor);assertEquals("adaptive_matrix",target.autoExposureMethod)
        assertTrue(target.autoExposure)
        val recovered=ParamsState()
        Presets.decode(LookSync.merge(sourceJson,targetJson),recovered)
        assertEquals(anchor,recovered.meteringAnchor);assertEquals("adaptive_matrix",recovered.autoExposureMethod)
        Presets.decode(LookSync.merge(sourceJson,null),recovered)
        assertNull(recovered.meteringAnchor)
        assertNotEquals("spot_point",recovered.autoExposureMethod)
        val oldPoint=point()
        Presets.decodeLook(JSONObject(Presets.toJsonString(ParamsState())),oldPoint)
        assertEquals(source.meteringAnchor,oldPoint.meteringAnchor)
        assertEquals("spot_point",oldPoint.autoExposureMethod)
    }
    @Test fun invalidPointAndShutterRotationFailClosed() {
        val invalid=JSONObject("""{"method":"spot_point","ev":1.3,"x":2,"y":0.5}""")
        assertNull(ExposureMeterAnchor.read(invalid))
        val rotated=CameraFilmSpot(.2f,.7f,3f/4f).rotated(90)
        assertEquals(.3f,rotated.x,.00001f);assertEquals(.2f,rotated.y,0f)
        assertEquals(4f/3f,rotated.aspect,.00001f)
        assertEquals(rotated,CameraFilmSpot.read(rotated.json()))
        var point=CameraFilmSpot(.24f,.81f,.75f)
        val original=point
        repeat(4){point=point.rotated(90)}
        assertEquals(original.x,point.x,.0001f);assertEquals(original.y,point.y,.0001f)
        assertEquals(original.aspect,point.aspect,.0001f)
        val bad=JSONObject(Presets.toJsonString(point()))
        bad.getJSONObject("camera").remove("meteringAnchor")
        val state=ParamsState();Presets.decode(bad,state)
        assertNotEquals("spot_point",state.autoExposureMethod)
    }
}
