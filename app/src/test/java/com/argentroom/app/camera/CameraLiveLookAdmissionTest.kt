// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.hardware.DataSpace
import org.junit.Assert.*
import org.junit.Test

/** Exact product decisions, not mocked image quality. Real GPU/source
 * evidence is supplied separately; no whole-suite repetition. */
class CameraLiveLookAdmissionTest {
    @Test fun onlyConfirmedStandardSdrSourceTagsAreAdmitted(){
        for(s in listOf(DataSpace.DATASPACE_SRGB,DataSpace.DATASPACE_SRGB_LINEAR,
            DataSpace.DATASPACE_BT709,DataSpace.DATASPACE_BT601_525,
            DataSpace.DATASPACE_BT601_625,DataSpace.DATASPACE_JFIF))
            assertTrue(cameraLiveLookStandardSdr(s))
        for(s in listOf(null,DataSpace.DATASPACE_UNKNOWN,DataSpace.DATASPACE_DISPLAY_P3,
            DataSpace.DATASPACE_DCI_P3,DataSpace.DATASPACE_BT2020,
            DataSpace.DATASPACE_SCRGB,DataSpace.DATASPACE_SCRGB_LINEAR,
            DataSpace.DATASPACE_BT2020_PQ,DataSpace.DATASPACE_BT2020_HLG))
            assertFalse(cameraLiveLookStandardSdr(s))
    }
    @Test fun requestIsNeverAnAppliedLookClaim(){
        assertEquals(CameraLiveLookStatus.OFF,cameraLiveLookStatus(false,true,false,true,true))
        assertEquals(CameraLiveLookStatus.ORIGINAL,cameraLiveLookStatus(true,false,false,true,true))
        assertEquals(CameraLiveLookStatus.ORIGINAL,cameraLiveLookStatus(true,true,true,true,true))
        assertEquals(CameraLiveLookStatus.PREPARING,cameraLiveLookStatus(true,true,false,false,false))
        assertEquals(CameraLiveLookStatus.ORIGINAL,cameraLiveLookStatus(true,true,false,true,false))
        assertEquals(CameraLiveLookStatus.ACTIVE,cameraLiveLookStatus(true,true,false,true,true))
    }
}
