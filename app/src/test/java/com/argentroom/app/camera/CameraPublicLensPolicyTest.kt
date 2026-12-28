// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

/** Pure policy on public sensor-like records, not Xiaomi HAL measurements. */
class CameraPublicLensPolicyTest {
    private fun lens(logical:String,physical:String?,mm:Int?,focal:Float?,raw:Boolean?=null,front:Boolean=false) =
        CameraHardwareLens(if(physical==null)"camera:$logical" else "camera:$logical/physical:$physical",
            logical,physical,front,mm,focal,emptyList(),emptyList(),null,
            reportsRawCapability=raw,rawStreamMapReadable=raw!=null,
            focalChoicesMm=listOfNotNull(focal))

    @Test fun oneLogicalCameraDoesNotHideItsThreePhysicalModules(){
        val modules=listOf(lens("0","2",14,2f,false),lens("0","3",23,6f,true),lens("0","8",75,11f,true))
        assertEquals(1,modules.map{it.logicalId}.distinct().size)
        assertEquals(emptyList<CameraHardwareLens>(),modules.filter{it.physicalId==null})
        assertEquals(modules,publicCameraLensChoices(modules))
        assertEquals("8",publicCameraLensChoices(modules).last().physicalId)
    }
    @Test fun unknownMetadataAndNoRawStillAppear(){
        val lenses=listOf(lens("0","2",14,2f,false),lens("0","8",null,null))
        assertEquals(lenses,publicCameraLensChoices(lenses))
        assertEquals(false,lenses.first().opticalRawSupport)
        assertNull(lenses.last().opticalRawSupport)
    }
    @Test fun directSamePublicSensorNotDuplicated(){
        val child=lens("0","8",75,11f,true)
        val direct=lens("8",null,75,11f,true)
        val others=listOf(lens("0","2",14,2f,false),lens("0","3",23,6f,true))
        assertEquals(others+direct,publicCameraLensChoices(others+child+direct))
        assertEquals(direct,resolveActiveCameraOptics(listOf(child,direct),CameraOpticsObservation("8",11f,1f)))
    }
    @Test fun oneStandaloneRetainsUnclutteredAutoButOnePhysicalRemainsSelectable(){
        assertTrue(publicCameraLensChoices(listOf(lens("0",null,23,6f))).isEmpty())
        assertEquals("8",publicCameraLensChoices(listOf(lens("0","8",75,11f))).single().physicalId)
    }
    @Test fun pinnedPhysicalResultOutweighsLogicalActiveId(){
        assertEquals("8",reportedPhysicalLensId("8",setOf("8"),"3"))
        assertEquals("3",reportedPhysicalLensId("8",setOf("3"),"3"))
        assertEquals("3",reportedPhysicalLensId(null,setOf("8","3"),"3"))
        assertNull(reportedPhysicalLensId("8",emptySet(),null))
    }
    @Test fun missingOrWrongActualPhysicalResultCannotBecomeConfirmed(){
        val tele=lens("0","8",75,11f,true)
        assertEquals(PhysicalLensProof.NOT_PINNED,physicalLensProof(null,null))
        assertEquals(PhysicalLensProof.AWAITING,physicalLensProof(tele,null))
        assertEquals(PhysicalLensProof.AWAITING,physicalLensProof(tele,CameraOpticsObservation(null,11f,1f)))
        assertEquals(PhysicalLensProof.AWAITING,physicalLensProof(tele,CameraOpticsObservation("8",11f,1f)))
        assertEquals(PhysicalLensProof.CONTRADICTED,physicalLensProof(tele,CameraOpticsObservation("3",6f,1f,physicalOutputResultId="3")))
        assertEquals(PhysicalLensProof.CONTRADICTED,physicalLensProof(tele,CameraOpticsObservation("8",6f,1f,physicalOutputResultId="8")))
        assertEquals(PhysicalLensProof.CONFIRMED,physicalLensProof(tele,CameraOpticsObservation("8",11.02f,1f,physicalOutputResultId="8")))
    }
    @Test fun knownVariableFocalMustUseARealAdvertisedFocal(){
        val zoom=lens("0","8",75,11f,true).copy(focalChoicesMm=listOf(9f,11f,16f))
        assertEquals(PhysicalLensProof.CONFIRMED,physicalLensProof(zoom,CameraOpticsObservation("8",16f,1f,physicalOutputResultId="8")))
        assertEquals(PhysicalLensProof.CONTRADICTED,physicalLensProof(zoom,CameraOpticsObservation("8",23f,1f,physicalOutputResultId="8")))
    }
    @Test fun neverFocalGuessAnExplicitUnknownIdAndKeepActualParentRoute(){
        val child=lens("0","8",75,11f,true)
        val direct=lens("8",null,75,11f,true)
        val choices=listOf(child,direct)
        assertNull(resolveActiveCameraOptics(choices,CameraOpticsObservation("999",11f,1f,logicalCameraId="0")))
        assertEquals(child,resolveActiveCameraOptics(choices,CameraOpticsObservation("8",11f,1f,logicalCameraId="0")))
        assertEquals(direct,resolveActiveCameraOptics(choices,CameraOpticsObservation("8",11f,1f,logicalCameraId="8")))
        assertNull(resolveActiveCameraOptics(choices,CameraOpticsObservation("8",11f,1f,logicalCameraId="9")))
        assertEquals(PhysicalLensProof.CONTRADICTED,physicalLensProof(child,
            CameraOpticsObservation("8",11f,1f,physicalOutputResultId="8",logicalCameraId="9")))
    }
}
