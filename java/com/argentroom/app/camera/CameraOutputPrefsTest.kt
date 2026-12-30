package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraOutputPrefsTest {
    @Test fun settingsSurviveCameraRecreationAndClearBackToAppDefault() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = SpCameraPrefs(app)
        try {
            prefs.outputPreset = null
            assertNull(SpCameraPrefs(app).outputPreset)
            val first = CameraOutputPreset(true, "120_645", leaks = 1.8f, stamp = CameraStamp.BOTH)
            prefs.outputPreset = first
            assertEquals(first, SpCameraPrefs(app).outputPreset)
            val shot = SpCameraPrefs(app).outputPreset!!.copy(frameSeed = 8871)
            val next = first.copy(format = "135", leaks = 0f, stamp = CameraStamp.NONE)
            SpCameraPrefs(app).outputPreset = next
            assertEquals(next, SpCameraPrefs(app).outputPreset)
            assertEquals("120_645", shot.format)
            assertEquals(1.8f, shot.leaks, 0f)
            assertEquals(8871, shot.frameSeed)
        } finally { prefs.outputPreset = null }
    }
    @Test fun namedOutputBankDoesNotChangeTheLiveShutterPreset() {
        val app=RuntimeEnvironment.getApplication()
        val prefs=SpCameraPrefs(app)
        try {
            prefs.outputSetups=emptyList()
            prefs.outputPreset=null
            prefs.pixelLimit=CameraPixelLimit.MP12
            val preset=CameraOutputPreset(true,"135",stamp=CameraStamp.DATE)
            val bank=CameraOutputBank.save(emptyList(),"Evening",preset,CameraPixelLimit.MAX)!!
            prefs.outputSetups=bank
            assertEquals(bank,SpCameraPrefs(app).outputSetups)
            assertNull(SpCameraPrefs(app).outputPreset)
            assertEquals(CameraPixelLimit.MP12,SpCameraPrefs(app).pixelLimit)
        } finally { prefs.outputSetups=emptyList();prefs.outputPreset=null;prefs.pixelLimit=CameraPixelLimit.MP12 }
    }
}
