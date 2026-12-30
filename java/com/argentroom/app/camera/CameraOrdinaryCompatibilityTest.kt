package com.argentroom.app.camera

import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class CameraOrdinaryCompatibilityTest {
    private fun plan(raw:Boolean=true,bound:Boolean=true,ratio:Float=1f,known:Boolean=true,physical:Boolean=false) =
        planCameraSession(false,raw,true,!bound,ratio,ratio,true,false,known,
            opticalRawSupport=null,automaticLogicalCamera=!physical)

    @Test fun ordinarySessionRetainsWorkingRawAndDoesNotRequireMissingPhysicalProofForCapture() {
        for (ratio in listOf(1f,2f,3.4f)) {
            val legacy=plan(ratio=ratio,known=true)
            val actual=ordinaryCameraShutter(legacy,true,true,false)
            assertTrue(actual.useRawDevelop)
            assertFalse(actual.jpegInsteadOfPreferredRaw)
        }
        val unknown=ordinaryCameraShutter(plan(ratio=3.4f,known=false),true,true,false)
        assertFalse(unknown.useRawDevelop)
        assertTrue(unknown.jpegInsteadOfPreferredRaw)
        // The physical CameraX DNG cannot be called a verified child RAW.
        val pinned=ordinaryCameraShutter(plan(known=true,physical=true),true,true,true)
        assertFalse(pinned.useRawDevelop)
        assertTrue(pinned.jpegInsteadOfPreferredRaw)
        val refused=ordinaryCameraShutter(plan(bound=false),false,true,false)
        assertFalse(refused.useRawDevelop)
        assertTrue(refused.jpegInsteadOfPreferredRaw)
        val jpeg=ordinaryCameraShutter(plan(raw=false),false,false,true)
        assertFalse(jpeg.useRawDevelop)
        assertFalse(jpeg.jpegInsteadOfPreferredRaw)
    }

    @Test fun realCompanionBecomesJpegOnlyInOrdinaryPolicyAndNeverPretendsRaw() {
        val ordinary=SpCameraCaptureResult(expectsDng=true,useDng=true,requireRaw=false)
        assertNull(ordinary.saved(SpCameraCaptureResult.SavedImage.JPEG))
        assertEquals(SpCameraCaptureResult.Input.JPEG,ordinary.error())
        val paired=SpCameraCaptureResult(expectsDng=true,useDng=true,requireRaw=false)
        assertNull(paired.saved(SpCameraCaptureResult.SavedImage.DNG))
        assertEquals(SpCameraCaptureResult.Input.RAW,paired.saved(SpCameraCaptureResult.SavedImage.JPEG))
        val geometryUnknown=SpCameraCaptureResult(expectsDng=true,useDng=false,requireRaw=false)
        assertEquals(SpCameraCaptureResult.Input.JPEG,geometryUnknown.saved(SpCameraCaptureResult.SavedImage.JPEG))
        assertTrue(geometryUnknown.awaitingDng) // genuine late DNG still retained
        val strict=SpCameraCaptureResult(expectsDng=true,useDng=true,requireRaw=true)
        assertNull(strict.saved(SpCameraCaptureResult.SavedImage.JPEG))
        assertEquals(SpCameraCaptureResult.Input.RETAIN_JPEG_ONLY,strict.error())
    }

    @Test fun actualCameraXCapabilityAndOptionalZoomRestoreDoNotGateOrdinaryShutters() {
        assertTrue(ordinaryRawCandidate(false,false,true))
        assertFalse(ordinaryRawCandidate(false,true,true))
        assertFalse(ordinaryRawCandidate(true,false,true))
        assertFalse(ordinaryRawCandidate(false,false,false))
        assertEquals(2f,cameraRestoreZoom(2f,.6f,4f,1f))
        assertEquals(4f,cameraRestoreZoom(6f,.6f,4f,1f))
        assertEquals(.6f,cameraRestoreZoom(.3f,.6f,4f,1f))
        for (bad in listOf(null,Float.NaN,Float.POSITIVE_INFINITY,-1f,0f)) {
            assertNull(cameraRestoreZoom(2f,bad,4f,1f))
            assertNull(cameraRestoreZoom(2f,.6f,4f,bad))
        }
        assertNull(cameraRestoreZoom(2f,2f,1f,1f))
        // A real advertised/bound unpinned RAW+JPEG unity session prevails
        // over optional static metadata. Explicit pinned children do not.
        val actual=planCameraSession(false,true,true,false,1f,1f,true,false,
            opticalRawSupport=false,automaticLogicalCamera=true)
        assertTrue(ordinaryCameraShutter(actual,true,true,false).useRawDevelop)
        assertFalse(ordinaryCameraShutter(actual,true,true,true).useRawDevelop)
    }

    @Test fun preserveTrueMeterAnchorsAndFallBackWithoutInventingExposure() {
        val state=com.argentroom.app.look.ParamsState()
        val point=com.argentroom.app.look.ExposureMeterAnchor("spot_point",1.2f,.5f,.4f,0)
        assertTrue(applyCameraMeasuredMeter(state,"spot_point",point,false))
        assertEquals(point,state.meteringAnchor)
        assertEquals("spot_point",state.autoExposureMethod)
        assertTrue(state.autoExposure)
        assertFalse(applyCameraMeasuredMeter(state,"spot_point",null,false))
        assertNull(state.meteringAnchor)
        assertEquals("center_weighted",state.autoExposureMethod)
        assertTrue(state.autoExposure)
        val matrix=com.argentroom.app.look.ExposureMeterAnchor("adaptive_matrix",-.6f)
        assertTrue(applyCameraMeasuredMeter(state,"adaptive_matrix",matrix,false))
        assertEquals(matrix,state.meteringAnchor)
        assertFalse(applyCameraMeasuredMeter(state,"spot_point",matrix,false))
        assertNull(state.meteringAnchor)
        assertThrows(CameraMeterUnavailable::class.java) { applyCameraMeasuredMeter(state,"adaptive_matrix",null,true) }
    }

    private fun evidence(strict:Boolean)=CameraShutterEvidence(CapturePlanRoute.UNITY,true,false,1f,1f,
        null,null,null,null,strictRaw=strict)
    private fun settings(strict:Boolean)=CameraShotSettings("fujifilm_velvia_100","kodak_2383", ColourIntent.CLASSIC,
        ColorSpace.SRGB,97,FrameSpec(FilmBorder.STRIP_135),false,true,false,shutterEvidence=evidence(strict))

    @Test fun ordinaryIntentAndHistoricalStrictIntentAreIndependentOnDisk() {
        val original=evidence(true)
        val legacy=original.json().apply { remove("strictRaw") }
        assertTrue(requireNotNull(CameraShutterEvidence.read(legacy)).strictRaw)
        val ordinary=evidence(false)
        assertEquals(ordinary,CameraShutterEvidence.read(ordinary.json()))
        val invalid=ordinary.json().apply { put("strictRaw","false") }
        assertNull(CameraShutterEvidence.read(invalid))
        assertFalse(settings(false).requiresRawOriginal())
        assertTrue(settings(true).requiresRawOriginal())
        assertTrue(cameraQueuedSourceAllowed(false,settings(false),false,false))
        assertFalse(cameraQueuedSourceAllowed(false,settings(true),false,false))
        assertFalse(cameraQueuedSourceAllowed(false,settings(false),true,false))
    }

    @Test fun ordinaryAdmissionDoesNotRequireLinkOrDirectoryFsyncAndKeepsStrictRecordsPrivate() {
        val parent=Files.createTempDirectory("camera-compatibility").toFile()
        try {
            val badIo=object:CameraOriginalIo by JvmCameraOriginalIo {
                override fun linkNoReplace(source:java.io.File,target:java.io.File) = throw java.io.IOException("injected link unsupported")
                override fun syncDirectory(path:java.io.File) = throw java.io.IOException("injected directory fsync unsupported")
            }
            val dir=parent.resolve("camera")
            val capture=SpCameraCaptureFiles(dir,"Argentroom_20261229_063000_000",CameraOriginalPromotion(badIo)).apply { prepare() }
            assertTrue(capture.reserveStem())
            val request=SpCameraCaptureFiles.Request("fujifilm_velvia_100","CENTER_WEIGHTED",0f,true,shotSettings=settings(false))
            capture.recordOrdinaryShutter(request)
            assertEquals(request,capture.readShutter())
            assertNull(capture.readQueued()) // no publication before actual callback
            assertThrows(Exception::class.java){capture.recordOrdinaryShutter(request)} // no overwrite
            capture.jpeg.writeBytes(byteArrayOf(10,20))
            capture.enqueue(request.copy(useDng=false))
            assertTrue(cameraQueuedSourceAllowed(false,capture.readQueued()?.shotSettings,false,false))
            assertArrayEquals(byteArrayOf(10,20),capture.jpeg.readBytes())
            val retained=requireNotNull(capture.retainCompleted(false))
            assertArrayEquals(byteArrayOf(10,20),retained.readBytes())
            assertFalse(capture.jpeg.exists())
            assertTrue(capture.canBindRetainedRecipe(false))
            val reopened=SpCameraCaptureFiles(dir,"Argentroom_20261229_063000_000",CameraOriginalPromotion(badIo))
            assertEquals(retained,reopened.retainCompleted(false))
            assertArrayEquals(byteArrayOf(10,20),retained.readBytes())
            val strict=SpCameraCaptureFiles(dir,"Argentroom_20261229_063000_001",CameraOriginalPromotion(badIo)).apply { prepare() }
            assertTrue(strict.reserveStem())
            assertThrows(java.io.IOException::class.java){strict.recordShutter(request.copy(shotSettings=settings(true)))}
            assertNull(strict.readQueued())
            assertNull(strict.readShutter())
        } finally { parent.deleteRecursively() }
    }

    @Test fun actualStreamRejectionTriesOnlyOneBasicOrdinarySession() {
        fun action(ordinary:Boolean=true,basic:Boolean=false,config:Boolean=true,failed:Boolean=false,
            manual:Boolean=false,busy:Boolean=false,resumed:Boolean=true)=
            cameraSessionRecovery(ordinary,basic,config,failed,manual,busy,resumed)
        assertEquals(CameraSessionRecovery.BASIC_JPEG,action())
        assertEquals(CameraSessionRecovery.WAIT,action(basic=true))
        assertEquals(CameraSessionRecovery.RETRY,action(basic=true,manual=true))
        assertEquals(CameraSessionRecovery.WAIT,action(ordinary=false))
        assertEquals(CameraSessionRecovery.RETRY,action(ordinary=false,manual=true))
        assertEquals(CameraSessionRecovery.WAIT,action(busy=true))
        assertEquals(CameraSessionRecovery.WAIT,action(resumed=false,manual=true))
        assertEquals(CameraSessionRecovery.WAIT,action(config=false,failed=true))
        assertEquals(CameraSessionRecovery.BASIC_JPEG,action(config=false,failed=true,manual=true))
        assertEquals(CameraSessionRecovery.RETRY,action(config=false,manual=true))
    }

}
