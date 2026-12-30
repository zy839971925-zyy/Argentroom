// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.camera2.impl.Camera2ImplConfig
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Read the actual locked CameraX use-case options, not a fake binder or
 * camera device. This proves the request configuration; HAL is still needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraPhysicalOutputConfigTest {
    @Test fun physicalIdIsOnEveryUseCaseAndAutoDoesNotClaimIt(){
        val preview=Preview.Builder();val capture=ImageCapture.Builder();val analysis=ImageAnalysis.Builder()
        pinPhysicalOutput(preview,"8");pinPhysicalOutput(capture,"8");pinPhysicalOutput(analysis,"8")
        assertEquals("8",Camera2ImplConfig(preview.mutableConfig).getPhysicalCameraId())
        assertEquals("8",Camera2ImplConfig(capture.mutableConfig).getPhysicalCameraId())
        assertEquals("8",Camera2ImplConfig(analysis.mutableConfig).getPhysicalCameraId())
        val p=Preview.Builder();val i=ImageCapture.Builder();val a=ImageAnalysis.Builder()
        pinPhysicalOutput(p,null);pinPhysicalOutput(i,null);pinPhysicalOutput(a,null)
        assertNull(Camera2ImplConfig(p.mutableConfig).getPhysicalCameraId())
        assertNull(Camera2ImplConfig(i.mutableConfig).getPhysicalCameraId())
        assertNull(Camera2ImplConfig(a.mutableConfig).getPhysicalCameraId())
    }
}
