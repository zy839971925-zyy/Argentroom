// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.hardware.DataSpace
import org.junit.Assert.*
import org.junit.Test

/** Only the new experimental grant policy; the strict baseline's two tests
 * and original RAW proof are not repeated. */
class CameraLiveLookUnknownConsentTest {
    @Test fun unknownReportedSdrRequiresAnExactExplicitSurfaceGrant() {
        fun admission(sdr:Boolean=true,tag:Int?=0,serial:Long?=7,grant:Long?=null)=
            cameraLiveLookAdmission(sdr,tag,serial,grant)
        assertEquals(CameraLiveLookAdmission.DENIED,admission())
        assertEquals(CameraLiveLookAdmission.ASSUMED,admission(grant=7))
        assertEquals(CameraLiveLookAdmission.DENIED,admission(serial=8,grant=7))
        assertEquals(CameraLiveLookAdmission.DENIED,admission(serial=null,grant=7))
        assertEquals(CameraLiveLookAdmission.DENIED,admission(tag=null,grant=7))
        assertEquals(CameraLiveLookAdmission.DENIED,admission(sdr=false,grant=7))
        for(tag in listOf(DataSpace.DATASPACE_DISPLAY_P3,DataSpace.DATASPACE_DCI_P3,
            DataSpace.DATASPACE_BT2020,DataSpace.DATASPACE_BT2020_PQ,
            DataSpace.DATASPACE_BT2020_HLG,DataSpace.DATASPACE_SCRGB,DataSpace.DATASPACE_ADOBE_RGB))
            assertEquals(CameraLiveLookAdmission.DENIED,admission(tag=tag,grant=7))
        assertEquals(CameraLiveLookAdmission.STANDARD,admission(tag=DataSpace.DATASPACE_SRGB))
        assertEquals(CameraLiveLookAdmission.STANDARD,admission(tag=DataSpace.DATASPACE_SRGB,grant=7))
    }

    @Test fun anAssumptionIsALabelForActualInstalledPixelsNotConsentAlone() {
        assertEquals(CameraLiveLookStatus.OFF,cameraLiveLookStatus(false,true,false,true,true,assumed=true))
        assertEquals(CameraLiveLookStatus.ORIGINAL,cameraLiveLookStatus(true,false,false,true,true,assumed=true))
        assertEquals(CameraLiveLookStatus.ORIGINAL,cameraLiveLookStatus(true,true,true,true,true,assumed=true))
        assertEquals(CameraLiveLookStatus.PREPARING,cameraLiveLookStatus(true,true,false,false,false,assumed=true))
        assertEquals(CameraLiveLookStatus.ORIGINAL,cameraLiveLookStatus(true,true,false,true,false,assumed=true))
        assertEquals(CameraLiveLookStatus.ASSUMED_ACTIVE,cameraLiveLookStatus(true,true,false,true,true,assumed=true))
        assertEquals(CameraLiveLookStatus.ACTIVE,cameraLiveLookStatus(true,true,false,true,true,assumed=false))
    }
}
