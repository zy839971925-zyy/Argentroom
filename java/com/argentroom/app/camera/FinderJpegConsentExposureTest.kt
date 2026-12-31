// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.RawSize
import org.junit.Assert.*
import org.junit.Test

class FinderJpegConsentExposureTest {
    private val sensor=RawSize(8192,6144)

    @Test fun oneShotJpegSkipsBothRawPipelinesAndRestoresTheFollowingExplicitShutter() {
        for ((maximum,fresh) in listOf(sensor to false, null to true)) {
            val consent=ManualOpticFormatConsent()
            assertFalse(consent.beforeShutter(CameraSaveChoice.APP_ONLY))
            assertEquals(CameraSaveChoice.APP_ONLY,consent.chooseJpeg(rememberForSession=false))
            assertEquals(FinderExposureFormat(false,null,false),consent.forExposure(true,true,maximum,fresh))
            assertNull("confirmation cannot issue a second exposure",consent.chooseJpeg(false))
            assertEquals(FinderExposureFormat(true,maximum,fresh),consent.forExposure(true,false,maximum,fresh))
        }
    }

    @Test fun manualLensSessionGrantOrOrdinaryJpegNeverClaimsAnExperimentalRawRequest() {
        val consent=ManualOpticFormatConsent()
        consent.beforeShutter(CameraSaveChoice.ALBUM)
        assertEquals(CameraSaveChoice.ALBUM,consent.chooseJpeg(true))
        assertEquals(FinderExposureFormat(false,null,false),consent.forExposure(true,false,sensor,true))
        assertEquals(FinderExposureFormat(false,null,false),ManualOpticFormatConsent().forExposure(false,false,sensor,true))
    }
}
