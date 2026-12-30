// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import com.argentroom.app.camera.maxraw.NativeExposureIntent
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
class CameraCaptureReportUiTest {
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val res get()=RuntimeEnvironment.getApplication().resources
    private fun text(id:Int)=compose.onNodeWithText(res.getString(id))
    private fun report()=CameraCaptureReport(
        CameraShutterEvidence(CapturePlanRoute.CROP,true,false,3.4f,3.4f,23,23,6.4f,CaptureExtent(8192,6144)),
        CaptureActualInput.JPEG,CaptureFallback.RAW_GEOMETRY,CameraPixelLimit.MP12,1f,
        CaptureSourceHeader(CaptureExtent(4080,3060),6.75f,24),null,
        CaptureDecodedGeometry(CaptureExtent(3060,4080),CaptureExtent(3060,4080)),
        CaptureRenderGeometry(CaptureExtent(3060,4080),CaptureExtent(3000,4000),CaptureExtent(3300,4300)),
        CaptureExtent(3300,4300))
    @Test fun summaryDistinguishesRequestedRawFromActualJpegAndCopiesNoPrivateImagePath() {
        val app = RuntimeEnvironment.getApplication()
        val recorded = mutableStateOf(report().let { r -> r.copy(choice=r.choice!!.copy(
            requestedOptic=RequestedOpticReceipt("0","2","0","2",null),trace="0123456789abcdef")) })
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true, LocalDensity provides Density(1f,2f)) {
                    CameraCaptureReportDialog(recorded.value, onClose={})
                }
            }
        }
        text(R.string.capture_summary_jpeg_result).performScrollTo().assertIsDisplayed()
        if (System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS") == "1") {
            val image = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also { it.mkdirs() }.resolve("capture-summary-2x.png")
                .outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        text(R.string.capture_summary_copy).performScrollTo().performClick()
        text(R.string.capture_summary_copied).assertIsDisplayed()
        compose.runOnIdle {
            val clip = requireNotNull(app.getSystemService(android.content.ClipboardManager::class.java))
                .primaryClip!!.getItemAt(0).text.toString()
            // Exact whitelist includes the random anonymous per-shutter
            // correlation code previously added to support diagnostics.
            // GPS, time, paths, camera IDs and native EXIF remain absent.
            assertEquals(listOf("Argentroom",res.getString(R.string.capture_summary_input,"JPEG"),
                res.getString(R.string.capture_summary_crop,"3060 × 4080 (12.5 MP)"),
                res.getString(R.string.capture_summary_photo,"3000 × 4000 (12.0 MP)"),
                res.getString(R.string.capture_summary_file,"3300 × 4300 (14.2 MP)"),
                res.getString(R.string.capture_summary_jpeg_result),
                res.getString(R.string.camera_optic_ticket)+": 0123456789abcdef").joinToString("\n"),clip)
            recorded.value = recorded.value.copy(encoded=null)
        }
        compose.onNodeWithText(res.getString(R.string.capture_summary_file,"3300 × 4300 (14.2 MP)")).assertDoesNotExist()
        text(R.string.capture_summary_copy).performScrollTo().assertIsDisplayed()
        // Camera/physical optics IDs remain visual-only; the separately
        // generated anonymous per-shutter correlation code is whitelisted.
        text(R.string.camera_optic_ticket).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.camera_optic_ticket)) and
            hasText("0123456789abcdef")).assertIsDisplayed()
        text(R.string.capture_optic_route).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_optic_route)) and
            hasText("0 → 2")).assertIsDisplayed()
        text(R.string.capture_optic_preview_ids).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_optic_preview_ids)) and
            hasText("0 / 2 / "+res.getString(R.string.capture_evidence_unknown))).assertIsDisplayed()
        compose.runOnIdle{recorded.value=recorded.value.copy(choice=recorded.value.choice!!.copy(
            requestedOptic=null,trace=null))}
        text(R.string.camera_optic_ticket).assertDoesNotExist()
        text(R.string.capture_optic_route).assertDoesNotExist()
        text(R.string.capture_summary_copy).performScrollTo().assertIsDisplayed()
    }
    @Test fun requestedAndSameFrameHardwareAeAreDistinctAtLargeText(){
        RuntimeEnvironment.setFontScale(2f)
        val requested=NativeExposureIntent(3,1,3)
        val actual=NativeExposureIntent(2,1,2)
        val native=CameraNativeEvidence(CaptureExtent(4080,3060),"0",null,100000L,6.75f,0,false,6,actual)
        val real=report().copy(choice=report().choice!!.copy(plan=CapturePlanRoute.NATIVE_RAW,
            requestedSensorExposure=requested,requestedMaximum=null), input=CaptureActualInput.DNG,fallback=CaptureFallback.NONE,
            sourceHeader=CaptureSourceHeader(null,6.75f,24),nativeCapture=native)
        val state=mutableStateOf(real)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)) {
                    CameraCaptureReportDialog(state.value,onClose={})
                }
            }
        }
        val wantedLabel=res.getString(R.string.capture_evidence_requested_ev)
        val actualLabel=res.getString(R.string.capture_evidence_native_ev)
        text(R.string.capture_evidence_requested_ev).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(wantedLabel) and hasText("+1.0 EV")).assertIsDisplayed()
        text(R.string.capture_evidence_native_ev).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(actualLabel) and hasText("+1.0 EV")).assertIsDisplayed()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("native-ev-evidence.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.runOnIdle { state.value=real.copy(nativeCapture=native.copy(sensorExposure=null)) }
        text(R.string.capture_evidence_native_ev).assertDoesNotExist()
        text(R.string.capture_evidence_requested_ev).performScrollTo().assertIsDisplayed()
    }
    @Test fun developExposureShowsActualFrozenMeterAndFilmEvNotAnInventedHardwareValue(){
        RuntimeEnvironment.setFontScale(2f)
        val real=report().copy(developExposure=CaptureDevelopExposure(SpCameraMetering.SPOT_POINT,.75f,
            com.argentroom.app.look.ExposureMeterAnchor("spot_point",-1.25f,.3f,.7f,0)))
        val state=mutableStateOf(real)
        val open=mutableStateOf(true)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)) {
                    if(open.value) CameraCaptureReportDialog(state.value,onClose={open.value=false})
                }
            }
        }
        text(R.string.capture_evidence_meter_group).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_meter_mode).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_meter_mode)) and
            hasText(res.getString(SpCameraMetering.SPOT_POINT.labelRes))).assertIsDisplayed()
        text(R.string.capture_evidence_meter_ev).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_meter_ev)) and hasText("−1.3 EV")).assertIsDisplayed()
        text(R.string.capture_evidence_meter_point).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_meter_point)) and hasText("30.0% / 70.0%")).assertIsDisplayed()
        text(R.string.capture_evidence_film_ev).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_film_ev)) and hasText("+0.8 EV")).assertIsDisplayed()
        text(R.string.capture_evidence_native_ev).assertDoesNotExist()
        text(R.string.capture_evidence_meter_disclosure).performScrollTo().assertIsDisplayed()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("develop-meter-large-text.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.runOnIdle{state.value=real.copy(developExposure=CaptureDevelopExposure(SpCameraMetering.CENTER_WEIGHTED,.75f))}
        text(R.string.capture_evidence_meter_ev).assertDoesNotExist()
        text(R.string.capture_evidence_meter_point).assertDoesNotExist()
        text(R.string.capture_evidence_film_ev).performScrollTo().assertIsDisplayed()
        compose.runOnIdle{state.value=report()}
        text(R.string.capture_evidence_meter_group).assertDoesNotExist()
        text(R.string.spcam_back).assertHasClickAction().performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun longPressReviewDetailsShowActualJpegAndRequestedMaximumAtLargeTextThenClose(){
        RuntimeEnvironment.setFontScale(2f)
        val sample=Bitmap.createBitmap(122,164,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.DKGRAY)}
        val shot=SpCameraShot(1,Uri.parse("content://capture/source.jpg"),"source.jpg","Velvia 100",
            SpShotPhase.DONE,sample.asImageBitmap(),sample.asImageBitmap(),null,captureReport=report())
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    Box(Modifier.fillMaxSize()){CameraLightbox(shot,true,onClose={})}
                }
            }
        }
        text(R.string.capture_evidence_title).assertHasClickAction().performClick()
        text(R.string.capture_evidence_actual_input).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("JPEG",substring=false).assertExists()
        text(R.string.capture_evidence_fallback).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(res.getString(R.string.capture_evidence_geometry)).assertExists()
        text(R.string.capture_evidence_requested_max).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("8192 × 6144 (50.3 MP)").assertExists()
        text(R.string.capture_evidence_encoded).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("3300 × 4300 (14.2 MP)").assertCountEquals(2)
        // The equally sized canvas and the actually encoded image are
        // intentionally different factual rows, each independently accessible.
        compose.onNode(hasText(res.getString(R.string.capture_evidence_encoded)) and
            hasText("3300 × 4300 (14.2 MP)")).assertIsDisplayed()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("large-text-details.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        text(R.string.spcam_back).assertHasClickAction().performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        text(R.string.capture_evidence_title).assertHasClickAction()
    }
    @Test fun rawWriterProvenanceRequiresActualDngAndFreshReceiptAtLargeText(){
        RuntimeEnvironment.setFontScale(2f)
        val legacy=report().copy(input=CaptureActualInput.DNG,fallback=CaptureFallback.NONE,
            sourceHeader=CaptureSourceHeader(null,6.75f,24))
        val state=mutableStateOf(legacy)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    CameraCaptureReportDialog(state.value,onClose={})
                }
            }
        }
        text(R.string.capture_evidence_raw_writer).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_raw_writer_compat).assertIsDisplayed()
        text(R.string.capture_evidence_raw_writer_fresh).assertDoesNotExist()
        compose.runOnIdle{
            state.value=legacy.copy(choice=legacy.choice!!.copy(plan=CapturePlanRoute.FRESH_CAMERA_X))
        }
        text(R.string.capture_evidence_raw_writer_unspecified).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_raw_writer_fresh).assertDoesNotExist()
        compose.runOnIdle{
            state.value=state.value.copy(nativeCapture=CameraNativeEvidence(
                CaptureExtent(1856,1392),"0",null,327074159905L,3.3f,0,false,6))
        }
        text(R.string.capture_evidence_raw_writer_fresh).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_raw_writer_compat).assertDoesNotExist()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("fresh-writer-verified-large.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.runOnIdle{state.value=report()}
        text(R.string.capture_evidence_raw_writer).assertDoesNotExist()
    }

    @Test fun recordedCalibrationIsAccessibleAndRemovedForJpegAtLargeText(){
        RuntimeEnvironment.setFontScale(2f)
        val path=System.getenv("ARGENTROOM_DNG_CALIBRATION_FIXTURES")
        org.junit.Assume.assumeTrue("public DNG fixtures enabled in dedicated CI",!path.isNullOrBlank())
        val raw=File(requireNotNull(path),"indoor-merged.dng")
        val header=CaptureSourceHeader.read(raw,CaptureActualInput.DNG)
        assertEquals(DngNeutral(.559055,1.0,.409449),header.rawCalibration?.neutral)
        val real=report().copy(input=CaptureActualInput.DNG,fallback=CaptureFallback.NONE,sourceHeader=header)
        val state=mutableStateOf(real);val open=mutableStateOf(true)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    if(open.value)CameraCaptureReportDialog(state.value,onClose={open.value=false})
                }
            }
        }
        text(R.string.capture_evidence_dng_calibration).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_dng_neutral).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_dng_neutral)) and
            hasText("0.559055 / 1.00000 / 0.409449")).assertIsDisplayed()
        text(R.string.capture_evidence_dng_iso).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_dng_iso)) and hasText("436")).assertIsDisplayed()
        text(R.string.capture_evidence_dng_shutter).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_dng_baseline).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_dng_white_xy).assertDoesNotExist()
        text(R.string.capture_evidence_dng_disclosure).performScrollTo().assertIsDisplayed()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("dng-calibration-large-text.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.runOnIdle{state.value=report()}
        text(R.string.capture_evidence_dng_calibration).assertDoesNotExist()
        text(R.string.capture_evidence_dng_neutral).assertDoesNotExist()
        text(R.string.spcam_back).assertHasClickAction().performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun rejectedRawWithImageAndNoImageExplainsSameActualReasonAtLargeText(){
        RuntimeEnvironment.setFontScale(2f)
        val sample=Bitmap.createBitmap(122,164,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.DKGRAY)}
        val source=Uri.parse("content://capture/original.dng")
        val shot=SpCameraShot(9L,source,"original.dng","Velvia 100",SpShotPhase.FAILED,sample.asImageBitmap(),
            null,null,failed=true,retainOnlyRaw=true,rawRejection=CaptureRawRejection.GEOMETRY)
        val state=mutableStateOf(shot)
        val opened=mutableStateOf(false)
        var editorSource:Uri?=null
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    Box(Modifier.fillMaxSize()){
                        val current=state.value
                        if(current.latent!=null)CameraLightbox(current,true,onClose={},onEditOriginal={})
                        else if(!opened.value)CameraGalleryReviewDialog(CameraGalleryReview(current.original,
                            current.name,null,current.retainedReviewMessage(true),allowEdit=true),
                            onClose={opened.value=true},onEdit={editorSource=it;opened.value=true})
                    }
                }
            }
        }
        text(R.string.capture_rejected_geometry).assertIsDisplayed()
        text(R.string.capture_evidence_title).assertDoesNotExist()
        text(R.string.capture_evidence_geometry).assertDoesNotExist() // not legacy JPEG fallback
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onRoot().captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("rejected-raw-lightbox-large.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.runOnIdle{state.value=shot.copy(latent=null,rawRejection=CaptureRawRejection.MEMORY)}
        text(R.string.capture_rejected_geometry).assertDoesNotExist()
        text(R.string.capture_rejected_memory).performScrollTo().assertIsDisplayed()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("rejected-no-image-large.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        text(R.string.camera_proof_edit).performScrollTo().assertHasClickAction().performClick()
        compose.runOnIdle{assertEquals(source,editorSource)}
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun archivedRequestUsesRequestedMaximumButNeverInventsStillGeometryOrPrintAtLargeText(){
        RuntimeEnvironment.setFontScale(2f)
        val request=CameraRequestedCapture(report().choice!!.copy(plan=CapturePlanRoute.MAX_NATIVE),
            CameraPixelLimit.MAX,CaptureActualInput.JPEG)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    com.argentroom.app.library.PhotoInfoContent(
                        com.argentroom.app.library.PhotoInfo(emptyMap(),null,false,captureRequest=request))
                }
            }
        }
        text(R.string.capture_requested_title).performScrollTo().assertIsDisplayed()
        text(R.string.capture_requested_disclosure).performScrollTo().assertIsDisplayed()
        text(R.string.capture_evidence_requested_max).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_evidence_requested_max)) and
            hasText("8192 × 6144 (50.3 MP)")).assertIsDisplayed()
        text(R.string.capture_requested_file_kind).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(res.getString(R.string.capture_requested_file_kind)) and hasText("JPEG")).assertIsDisplayed()
        text(R.string.capture_evidence_actual_input).assertDoesNotExist()
        text(R.string.capture_evidence_native_camera).assertDoesNotExist()
        text(R.string.capture_evidence_decoded).assertDoesNotExist()
        text(R.string.capture_evidence_encoded).assertDoesNotExist()
        if(System.getenv("ARGENTROOM_CAPTURE_EVIDENCE_PROOFS")=="1"){
            val image=compose.onRoot().captureToImage().asAndroidBitmap()
            File("build/reports/capture-evidence").also{it.mkdirs()}.resolve("archived-request-not-actual-large.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
    }
}
