// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraHardwareObservationsTest{
    private fun optic(id:String,choices:List<Float>,raw:Boolean=true,capability:Boolean?=null,mapReadable:Boolean=true)=
        CameraHardwareLens("camera:0/physical:$id","0",id,false,23,choices.first(),
            if(raw)listOf(Size(4080,3072))else emptyList(),listOf(Size(4080,3072)),null,
            reportsRawCapability=capability,rawStreamMapReadable=mapReadable,
            focalChoicesMm=choices,sensorDiagonalMm=12.0)
    @Test fun advertisedRawStreamIsCandidateEvenIfPhysicalCapabilityAbsent(){
        assertEquals(true,optic("1",listOf(6.4f),capability=false).opticalRawSupport)
        assertEquals(false,optic("1",listOf(6.4f),raw=false,capability=false).opticalRawSupport)
        assertNull(optic("1",listOf(6.4f),raw=false,capability=true).opticalRawSupport)
        assertNull(optic("1",listOf(6.4f),raw=false,capability=false,mapReadable=false).opticalRawSupport)
    }
    @Test fun variableOpticsUseReportedListedFocalNotFirstFocal(){
        val variable=optic("2",listOf(6.4f,9.0f,12.0f))
        val fixed=optic("1",listOf(4.0f))
        val observed=resolveActiveCameraOptics(listOf(variable,fixed),CameraOpticsObservation("2",9.0f,2f))
        assertEquals("2",observed?.physicalId)
        assertEquals(9f,observed!!.actualFocalMm!!,0f)
        assertEquals(32,observed.equivalentMm)
        assertNull(resolveActiveCameraOptics(listOf(variable,fixed),CameraOpticsObservation("2",4.0f,2f)))
        assertNull(resolveActiveCameraOptics(listOf(variable,fixed),CameraOpticsObservation("2",7.4f,2f)))
        assertNull(resolveActiveCameraOptics(listOf(variable,fixed),CameraOpticsObservation("2",null,2f)))
        assertEquals(4f,resolveActiveCameraOptics(listOf(variable,fixed),CameraOpticsObservation("1",4.03f,1f))!!.actualFocalMm!!,0f)
    }
}
