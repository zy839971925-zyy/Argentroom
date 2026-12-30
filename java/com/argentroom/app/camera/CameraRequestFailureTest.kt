// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Run the real 1.6.2 two-output overload without binding a fake camera. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], manifest=Config.NONE)
class CameraRequestFailureTest {
    @Test fun unboundRawJpegHasOneRequestErrorAndNoSecondCallback() {
        val dir=Files.createTempDirectory("cx-request").toFile()
        try {
            val camera=ImageCapture.Builder().setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG).build()
            fun opts(name:String)=ImageCapture.OutputFileOptions.Builder(File(dir,name)).build()
            val callbackClass=Class.forName("com.argentroom.app.camera.SpCameraIntake\$Save")
            val ctor=callbackClass.declaredConstructors.single{it.parameterCount==9}.apply{isAccessible=true}
            val app=org.robolectric.RuntimeEnvironment.getApplication()
            fun callback()=ctor.newInstance(app,1L,SpCameraCaptureFiles(dir,"probe"),
                SpCameraRecipe("kodak_portra_400",SpCameraMetering.MATRIX,0f),true,true,true,null,null) as ImageCapture.OnImageSavedCallback
            fun result(handler:ImageCapture.OnImageSavedCallback)=
                (callbackClass.getDeclaredField("pair").apply{isAccessible=true}.get(handler) as SpCameraCaptureResult).input
            val actual=callback()
            val errors=mutableListOf<Int>()
            val pair=SpCameraCaptureResult(true,true)
            val driver=checkNotNull(SpDriveState().issue())
            camera.takePicture(opts("a.dng"),opts("a.jpg"), Executor { it.run() },
                object: ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output:ImageCapture.OutputFileResults) = fail("unbound camera saved a file")
                    override fun onError(exception:ImageCaptureException) {
                        actual.onError(exception)
                        errors.add(exception.imageCaptureError)
                        assertNull(pair.error())
                    }
                })
            assertEquals(listOf(ImageCapture.ERROR_INVALID_CAMERA),errors)
            assertTrue(dir.listFiles()!!.isEmpty())
            val expected=SpCameraCaptureResult.Input.FAILED
            assertEquals(expected,result(actual))
            val closed=callback()
            closed.onError(ImageCaptureException(ImageCapture.ERROR_CAMERA_CLOSED,"injected close",null))
            assertEquals(expected,result(closed))
            val fileFailure=callback()
            fileFailure.onError(ImageCaptureException(ImageCapture.ERROR_FILE_IO,"injected file error",null))
            assertNull(result(fileFailure))
            println("SpCameraIntake.Save actual invalid-camera terminal=${result(actual)}, simulated close=${result(closed)}, simulated file failure=${result(fileFailure)}")
            assertNull(pair.input)
            assertTrue(driver.busy)
            assertEquals(SpCameraCaptureResult.Input.FAILED,pair.timeout())
            assertFalse(driver.finish(driver.serial,null).busy)
        } finally { dir.deleteRecursively() }
    }

    @Test fun realCameraXCodesDoNotConfuseWritingAndSessionFailures(){
        assertEquals(CameraCaptureFailure.SESSION,cameraXCaptureFailure(ImageCapture.ERROR_INVALID_CAMERA))
        assertEquals(CameraCaptureFailure.SESSION,cameraXCaptureFailure(ImageCapture.ERROR_CAMERA_CLOSED))
        assertEquals(CameraCaptureFailure.REJECTED,cameraXCaptureFailure(ImageCapture.ERROR_CAPTURE_FAILED))
        assertEquals(CameraCaptureFailure.WRITE,cameraXCaptureFailure(ImageCapture.ERROR_FILE_IO))
        assertNull(cameraXCaptureFailure(ImageCapture.ERROR_UNKNOWN))
        assertNull(cameraXCaptureFailure(-1))
    }

}
