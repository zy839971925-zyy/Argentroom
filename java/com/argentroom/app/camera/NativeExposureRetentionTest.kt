// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.NativeExposureIntent
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Properties
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeExposureRetentionTest {
    private val stem = "Argentroom_20261228_091712_001"
    private val requested = NativeExposureIntent(3,1,3)
    private val verified = NativeExposureIntent(2,1,2)
    private val native = CameraNativeEvidence(CaptureExtent(4032,3024),"0",null,10000L,4.25f,0,false,1,verified)
    private val choice = CameraShutterEvidence(CapturePlanRoute.NATIVE_RAW,true,false,2f,2f,26,26,4.25f,null,requested)
    private val snapshot = CameraShotSettings("kodak_portra_400","kodak_2383",ColourIntent.CLASSIC,ColorSpace.SRGB,
        95,FrameSpec.NONE,false,true,false,rawFraming=CameraRawFraming(2f,listOf(4032 to 3024),4.25f,true),shutterEvidence=choice)
    private val request = SpCameraCaptureFiles.Request("kodak_portra_400","MATRIX",.7f,true,
        appOnly=false,shotSettings=snapshot,dedicatedRawOnly=true)
    private fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
    private fun source(): File {
        val f=File(requireNotNull(System.getenv("ARGENTROOM_NATIVE_EVIDENCE_DNG")))
        require(f.isFile)
        val sha=hash(f).joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",sha)
        assertFalse(CameraDngMetadata.read(f).malformed)
        return f
    }

    @Test fun validActualDngWithMissingOrWrongSameFrameEvStaysPrivateAcrossReopen() {
        val original=source();val before=hash(original)
        for (actual in listOf(null,native.copy(sensorExposure=NativeExposureIntent(1,1,3)))) {
            val dir=Files.createTempDirectory("native-ev-retention").toFile()
            try {
                val capture=SpCameraCaptureFiles(dir,stem).apply { prepare();recordShutter(request) }
                original.copyTo(capture.dng)
                assertTrue(runCatching { capture.enqueue(request.copy(shotSettings=snapshot.copy(nativeCapture=actual))) }.isFailure)
                val reopened=SpCameraCaptureFiles(dir,stem)
                assertNull(reopened.readQueued());assertNotNull(reopened.readShutter())
                val retained=checkNotNull(reopened.retainAvailablePrivate(preferRaw=true))
                assertEquals(capture.original(true),retained);assertArrayEquals(before,hash(retained));assertArrayEquals(before,hash(original))
                assertEquals(request,reopened.readShutter());assertNull(reopened.readQueued());assertFalse(capture.dng.exists())
            } finally { dir.deleteRecursively() }
        }
    }

    @Test fun verifiedRationalEvSurvivesQueueRecoveryButACorruptReceiptCannotPublish() {
        val original=source();val before=hash(original)
        val dir=Files.createTempDirectory("native-ev-queue").toFile()
        try {
            val capture=SpCameraCaptureFiles(dir,stem).apply { prepare();recordShutter(request) }
            original.copyTo(capture.dng)
            val confirmed=request.copy(shotSettings=snapshot.copy(nativeCapture=native))
            capture.enqueue(confirmed)
            val reopened=SpCameraCaptureFiles(dir,stem)
            assertEquals(confirmed,reopened.readQueued())
            assertEquals(requested,reopened.readQueued()!!.shotSettings!!.shutterEvidence!!.requestedSensorExposure)
            assertEquals(verified,reopened.readQueued()!!.shotSettings!!.nativeCapture!!.sensorExposure)
            val pending=File(capture.dng.parentFile,"$stem.pending")
            val props=Properties().apply { pending.inputStream().use(::load) }
            val json=JSONObject(props.getProperty("shotSettings"))
            json.getJSONObject("nativeCapture").remove("sensorExposure")
            props.setProperty("shotSettings",json.toString())
            pending.outputStream().use { props.store(it,null) }
            assertNull(reopened.readQueued())
            val retained=checkNotNull(reopened.retainAvailablePrivate(preferRaw=true))
            assertArrayEquals(before,hash(retained));assertArrayEquals(before,hash(original))
            assertNull(reopened.readQueued())
        } finally { dir.deleteRecursively() }
    }

    @Test fun oldNeutralAndDamagedNewDiagnosticsAreClearlyDistinguished() {
        val old=snapshot.copy(shutterEvidence=choice.copy(requestedSensorExposure=null),nativeCapture=native.copy(sensorExposure=null))
        assertEquals(old,CameraShotSettings.decode(old.encode()))
        val current=snapshot.copy(nativeCapture=native)
        assertEquals(current,CameraShotSettings.decode(current.encode()))
        val invalid=JSONObject(current.encode())
        invalid.getJSONObject("shutterEvidence").getJSONObject("requestedSensorExposure").put("denominator",0)
        assertNull(CameraShotSettings.decode(invalid.toString()))
        val badReceipt=JSONObject(native.json().toString()).apply { getJSONObject("sensorExposure").put("index",1.5) }
        assertEquals(native.copy(sensorExposure=null),CameraNativeEvidence.read(badReceipt))
    }
}
