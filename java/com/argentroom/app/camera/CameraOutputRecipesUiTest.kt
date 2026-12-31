/* Argentroom — the real output dialog's saved-recipe action. GPL-3.0-or-later. */
package com.argentroom.app.camera

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import com.argentroom.app.silverphase.LocalSpReduceMotion
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.libraw.WhiteBalance
import com.argentroom.app.ui.SpektraTheme
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h680dp-port-mdpi")
class CameraOutputRecipesUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun allSixSettingsSectionsRemainDirectlyVisibleAtLargeText() {
        var page by mutableStateOf(CameraSection.SHOOT)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalDensity provides Density(1f,2f), LocalSpReduceMotion provides true) {
                    CameraSectionPicker(page){page=it}
                }
            }
        }
        for (section in CameraSection.entries) {
            compose.onNodeWithTag("finder_section_"+section.name).assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp).performClick()
            compose.runOnIdle { assertEquals(section,page) }
        }
    }

    private fun openExperiments(){
        compose.onNodeWithTag("ar_camera_experiments").performScrollTo().assertIsDisplayed()
            .assertHasClickAction().performClick()
    }

    @Test fun highestOutputIsNotAnImplicitExperimentalSensorSwitch() {
        val app=RuntimeEnvironment.getApplication()
        var opened by mutableStateOf(true)
        val raw=com.argentroom.app.camera.maxraw.RawSize(8160,6120)
        var applied:CameraPixelLimit?=null
        val sensorChanges=mutableListOf<com.argentroom.app.camera.maxraw.RawSize?>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                if(opened) CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                    maxRawChoices=listOf(raw),maxRawActiveExtents=mapOf(raw to com.argentroom.app.camera.maxraw.RawSize(8144,6104)),onMaxRawChange={sensorChanges.add(it)},onDismiss={opened=false}) { _,l->
                    applied=l;opened=false
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.camera_output_highest)).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertEquals(CameraPixelLimit.MAX,applied);assertTrue(sensorChanges.isEmpty());opened=true }
        compose.onNodeWithText("8160 × 6120 · 49.9 MP").assertDoesNotExist()
        proof("camera-routine-output-collapsed")
        openExperiments()
        compose.onNodeWithText("8160 × 6120 · 49.9 MP").performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertEquals(listOf(raw),sensorChanges) }
    }


    @Test fun maximumOutputUsesDecodedExtentAndOnlyOffersRealCropPixelCeilings(){
        val app=RuntimeEnvironment.getApplication()
        val readout=com.argentroom.app.camera.maxraw.RawSize(8192,6144)
        val developed=com.argentroom.app.camera.maxraw.RawSize(8144,6104)
        var crop by mutableStateOf(1f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                    maxRawChoices=listOf(readout),maxRawActiveExtents=mapOf(readout to developed),
                    selectedMaxRaw=readout,rawCropFactor=crop,onMaxRawChange={},
                    onDismiss={}){_,_->}
            }
        }
        compose.onNodeWithText("24 MP").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("48 MP").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_max_fullframe_note)).performScrollTo().assertIsDisplayed()
        proof("camera-maximum-fullframe-candidate")
        compose.runOnIdle{crop=2f}
        compose.onNodeWithText("24 MP").assertDoesNotExist()
        compose.onNodeWithText("48 MP").assertDoesNotExist()
        compose.onNodeWithText("12 MP").performScrollTo().assertIsDisplayed()
        proof("camera-maximum-2x-no-upscale")
    }

    @Test fun choosingSavedSetupDoesNotApplyUntilExplicitNextShutterAction() {
        val app=RuntimeEnvironment.getApplication()
        val preset=CameraOutputPreset(true,"120_645",stamp=CameraStamp.BOTH)
        var bank by mutableStateOf(CameraOutputBank.save(emptyList(),"夜间",preset,CameraPixelLimit.MP24)!!)
        var applied:Pair<CameraOutputPreset?,CameraPixelLimit>?=null
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CameraOutputDialog(null,CameraPixelLimit.MP12,48_000_000,
                    savedSetups=bank,onSavedSetupsChange={bank=it},onDismiss={}) { p,l->applied=p to l }
            }
        }
        proof("camera-output-recipes")
        compose.onNodeWithText("夜间").performScrollTo().performClick()
        compose.runOnIdle { assertNull(applied) }
        proof("camera-output-recipe-selected")
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertEquals(preset to CameraPixelLimit.MP24,applied) }
    }
    @Test fun deletingNamedRecipeIsAReversibleSettingsDraftUntilApply() {
        val app=RuntimeEnvironment.getApplication()
        val preset=CameraOutputPreset(filmEdge=true,format="135")
        val original=CameraOutputBank.save(emptyList(),"可撤销",preset,CameraPixelLimit.MP12)!!
        var bank by mutableStateOf(original)
        var open by mutableStateOf(true)
        var writes=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                if(open) CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                    savedSetups=bank,onSavedSetupsChange={writes++;bank=it},onDismiss={open=false}) { _,_->open=false }
            }
        }
        fun draftDelete() {
            compose.onNodeWithText("可撤销").performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.camera_output_delete_setup)).performScrollTo().performClick()
            compose.onNodeWithText("可撤销").assertDoesNotExist()
            compose.runOnIdle{assertEquals(original,bank);assertEquals(0,writes)}
        }
        draftDelete()
        compose.onNodeWithText(app.getString(R.string.editor_cancel)).performClick()
        compose.runOnIdle { assertEquals(original,bank);assertEquals(0,writes);open=true }
        draftDelete()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertTrue(bank.isEmpty());assertEquals(1,writes) }
    }

    @Test fun ordinaryFilmEdgeIsReachableOnEntryEvenWithSavedSetupsAndExperiments(){
        val app=RuntimeEnvironment.getApplication()
        val bank=CameraOutputBank.save(emptyList(),"纪实",CameraOutputPreset(),CameraPixelLimit.MP12)!!
        var applied:CameraOutputPreset?=null
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                    savedSetups=bank,onSavedSetupsChange={},onNativeRawModeChange={},onDismiss={}) { p,_->applied=p }
            }
        }
        proof("camera-common-output-entry")
        val edge=compose.onNodeWithText(app.getString(R.string.sp_edge_show)).assertIsDisplayed()
        edge.assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(app.getString(R.string.camera_output_fit)).performScrollTo().assertIsOn()
        compose.onNode(hasText(app.getString(R.string.sp_edge_135)) and hasClickAction()).performScrollTo().performClick()
        compose.runOnIdle{assertNull(applied)}
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle{assertEquals(CameraOutputPreset(filmEdge=true,format="135"),applied)}
    }

    @Test fun directSectionsStayReachableAtTwoTimesTextAndPreserveAllDraftChoices(){
        val app=RuntimeEnvironment.getApplication()
        val bank=CameraOutputBank.save(emptyList(),"纪实",CameraOutputPreset(),CameraPixelLimit.MP12)!!
        var applied:Pair<CameraOutputPreset?,CameraPixelLimit>?=null
        var open by mutableStateOf(true)
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    if(open)CameraOutputDialog(null,CameraPixelLimit.MP12,24_000_000,savedSetups=bank,
                        onSavedSetupsChange={},onNativeRawModeChange={},onDismiss={open=false}){p,l->applied=p to l;open=false}
                }
            }
        }
        fun jump(id:Int){
            compose.onNodeWithTag("ar_camera_output_sections").assertIsDisplayed().performClick()
            compose.onNodeWithTag("ar_camera_output_section_$id").performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
        }
        jump(R.string.camera_output_raw_balance)
        compose.onNodeWithText(app.getString(R.string.camera_output_raw_balance)).assertIsDisplayed()
        proof("camera-output-direct-raw-large")
        compose.onNodeWithText(app.getString(R.string.sp_wb_calibrated)).performScrollTo().performClick()
        jump(R.string.sp_edge_show)
        compose.onNodeWithText(app.getString(R.string.sp_edge_show)).assertIsDisplayed().assertIsOff().performClick()
        compose.onNode(hasText(app.getString(R.string.sp_edge_645)) and hasClickAction()).performScrollTo().performClick()
        jump(R.string.camera_output_pixels)
        compose.onNodeWithText(app.getString(R.string.camera_output_pixels)).assertIsDisplayed()
        compose.onNodeWithText("24 MP").performScrollTo().performClick()
        jump(R.string.camera_output_setups_title)
        compose.onNodeWithText(app.getString(R.string.camera_output_setups_title)).assertIsDisplayed()
        proof("camera-output-direct-bank-large")
        jump(R.string.camera_compat_experiments_title)
        compose.onNodeWithTag("ar_camera_experiments").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_native_raw_title)).assertDoesNotExist()
        compose.runOnIdle{assertNull(applied)}
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals(CameraOutputPreset(filmEdge=true,format="120_645",
                rawWhiteBalance=WhiteBalance.CALIBRATED_AS_SHOT) to CameraPixelLimit.MP24,applied)
        }
    }

    @Test fun normalMotionSectionMenuAndActiveExperimentBannerKeepOrdinaryResetReachable(){
        val app=RuntimeEnvironment.getApplication()
        var native by mutableStateOf(true)
        var applied=false
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides false){
                    CameraOutputDialog(null,CameraPixelLimit.MAX,12_000_000,nativeRawMode=native,
                        onNativeRawModeChange={native=it},onDismiss={}){_,_->applied=true}
                }
            }
        }
        compose.onNodeWithTag("ar_camera_active_experiment").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ar_camera_experiments").assertIsDisplayed()
        compose.onNodeWithTag("ar_camera_experiments_reset").performScrollTo().performClick()
        compose.runOnIdle{assertTrue(native);assertFalse(applied)}
        compose.onNodeWithTag("ar_camera_output_sections").assertIsDisplayed().performClick()
        compose.onNodeWithTag("ar_camera_output_section_${R.string.sp_edge_show}").assertIsDisplayed()
        if(System.getenv("ARGENTROOM_STUDIO_PROOFS")=="1"){
            val image=compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
            File("build/reports/studio").apply{mkdirs()}.resolve("camera-output-sections-menu.png")
                .outputStream().use{check(image.compress(Bitmap.CompressFormat.PNG,100,it))}
        }
        compose.onNodeWithTag("ar_camera_output_section_${R.string.sp_edge_show}").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(app.getString(R.string.sp_edge_show)).assertIsDisplayed().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).assertIsDisplayed().performClick()
        compose.runOnIdle{assertFalse(native);assertTrue(applied)}
    }

    private fun proof(name:String) {
        if (System.getenv("ARGENTROOM_STUDIO_PROOFS") != "1") return
        compose.waitForIdle()
        val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File("build/reports/studio").apply{mkdirs()}.resolve("$name.png")
            .outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }

    @Test fun largeTypeReducedMotionStillAllowsSelectingAndApplyingSavedRecipe() {
        val app=RuntimeEnvironment.getApplication()
        val preset=CameraOutputPreset(stamp=CameraStamp.DATA)
        val bank=CameraOutputBank.save(emptyList(),"纪实",preset,CameraPixelLimit.MP12)!!
        var applied=false
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalDensity provides Density(1f,2f), LocalSpReduceMotion provides true) {
                    CameraOutputDialog(null,CameraPixelLimit.MAX,8_000_000,
                        savedSetups=bank,onSavedSetupsChange={},onDismiss={}) { p,l ->
                        applied=p==preset && l==CameraPixelLimit.MP12
                    }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.camera_output_title), useUnmergedTree = true).assertHeightIsAtLeast(34.dp)
        compose.onNodeWithText("纪实").performScrollTo().assertIsDisplayed().performClick()
        proof("camera-output-recipes-large")
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(applied) }
    }
    @Test fun explicitIndoorRawChoiceIsNotAppliedUntilFollowingShots() {
        val app = RuntimeEnvironment.getApplication()
        var applied: CameraOutputPreset? = null
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CameraOutputDialog(null, CameraPixelLimit.MP12, 12_000_000,
                    onDismiss = {}) { preset, _ -> applied = preset }
            }
        }
        compose.onNodeWithText(app.getString(R.string.sp_wb_calibrated)).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertNull(applied) }
        compose.onNodeWithText(app.getString(R.string.sp_wb_calibrated_note)).performScrollTo().assertIsDisplayed()
        proof("camera-raw-indoor-profile")
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertEquals(WhiteBalance.CALIBRATED_AS_SHOT, applied?.rawWhiteBalance) }
    }

    @Test fun nativeFullRawIsExplicitNextShutterOptInAndCancelDoesNotApply() {
        val app=RuntimeEnvironment.getApplication()
        var open by mutableStateOf(true)
        var native by mutableStateOf(false)
        val applied=mutableListOf<Boolean>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                if(open)CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                    nativeRawMode=native,onNativeRawModeChange={native=it;applied.add(it)},
                    onDismiss={open=false}) { _,_->open=false }
            }
        }
        val title=app.getString(R.string.camera_native_raw_title)
        compose.onNodeWithText(title).assertDoesNotExist()
        openExperiments()
        compose.onNodeWithText(title).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.runOnIdle{assertFalse(native);assertTrue(applied.isEmpty())}
        compose.onNodeWithText(app.getString(R.string.editor_cancel)).performClick()
        compose.runOnIdle{assertFalse(native);assertTrue(applied.isEmpty());open=true}
        openExperiments()
        compose.onNodeWithText(title).performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_native_raw_note)).performScrollTo().assertIsDisplayed()
        proof("camera-native-raw-opt-in")
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle{assertTrue(native);assertEquals(listOf(true),applied)}
    }

    @Test fun perShotCalibrationIsAnExplicitVisibleDraftOutsideSensorExperiments(){
        val app=RuntimeEnvironment.getApplication()
        var opened by mutableStateOf(true)
        var fresh by mutableStateOf(false)
        var applied=0
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    if(opened)CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                        freshRawMode=fresh,onFreshRawModeChange={fresh=it;applied++},
                        onDismiss={opened=false}){_,_->opened=false}
                }
            }
        }
        val label=app.getString(R.string.camera_fresh_raw_title)
        compose.onAllNodesWithText(label).assertCountEquals(1)
        compose.onNodeWithTag("ar_camera_experiments").assertDoesNotExist()
        compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().assertIsOff()
        compose.onNodeWithText(app.getString(R.string.camera_fresh_raw_note)).performScrollTo().assertIsDisplayed()
        proof("camera-per-shot-visible-large")
        compose.onNodeWithText(label).performScrollTo().performClick().assertIsOn()
        compose.runOnIdle{assertFalse(fresh);assertEquals(0,applied)}
        compose.onNodeWithText(app.getString(R.string.editor_cancel)).performClick()
        compose.runOnIdle{assertFalse(fresh);assertEquals(0,applied);opened=true}
        compose.onNodeWithText(label).performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle{assertTrue(fresh);assertEquals(1,applied)}
    }

    @Test fun freshCameraXAndIndependentNativeModesAreExplicitMutuallyExclusiveDrafts() {
        val app=RuntimeEnvironment.getApplication()
        var open by mutableStateOf(true)
        var independent by mutableStateOf(false)
        var fresh by mutableStateOf(false)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                if(open)CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,
                    nativeRawMode=independent,onNativeRawModeChange={independent=it},
                    freshRawMode=fresh,onFreshRawModeChange={fresh=it},
                    onDismiss={open=false}){_,_->open=false}
            }
        }
        val nativeLabel=app.getString(R.string.camera_native_raw_title)
        val freshLabel=app.getString(R.string.camera_fresh_raw_title)
        openExperiments()
        compose.onNodeWithText(freshLabel).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(nativeLabel).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(freshLabel).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(nativeLabel).performScrollTo().assertIsOff()
        compose.runOnIdle{assertFalse(independent);assertFalse(fresh)}
        compose.onNodeWithText(app.getString(R.string.editor_cancel)).performClick()
        compose.runOnIdle{assertFalse(independent);assertFalse(fresh);open=true}
        openExperiments()
        compose.onNodeWithText(freshLabel).performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_fresh_raw_note)).performScrollTo().assertIsDisplayed()
        proof("camera-fresh-raw-opt-in")
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle{assertTrue(fresh);assertFalse(independent)}
    }

    @Test fun pinnedTeleReadoutNeverPresentsItsLargeJpegCompanionAsRawPixels() {
        val app=RuntimeEnvironment.getApplication()
        val raw=com.argentroom.app.camera.maxraw.NormalRawLens("0","8",11f,
            com.argentroom.app.camera.maxraw.RawSize(4080,3072),
            com.argentroom.app.camera.maxraw.RawSize(4064,3056),90,6f,4f)
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    CameraOutputDialog(null,CameraPixelLimit.MAX,48_000_000,
                        boundResolution=android.util.Size(8000,6000),nativeReadout=raw,nativeReadoutForced=true,
                        maxOffRoute=true,onDismiss={}){_,_->}
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.camera_raw_candidate_crop_pending)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_raw_candidate_dimensions,4080,3072)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_max_off_route)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("48 MP").assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.studio_bound_size,8000,6000)).assertDoesNotExist()
        compose.onNodeWithText("12 MP").performScrollTo().assertIsDisplayed().performClick()
        proof("camera-pinned-raw-readout-large")
    }

    @Test fun draftNativeModeShowsBeforeCropRatherThanTheCurrentOrdinaryEstimate() {
        val app=RuntimeEnvironment.getApplication()
        val raw=com.argentroom.app.camera.maxraw.NormalRawLens("0",null,6f,
            com.argentroom.app.camera.maxraw.RawSize(4080,3072),
            com.argentroom.app.camera.maxraw.RawSize(4064,3056),90,8f,6f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CameraOutputDialog(null,CameraPixelLimit.MAX,24_000_000,
                    nativeReadout=raw,onNativeRawModeChange={},onDismiss={}){_,_->}
            }
        }
        val control=app.getString(R.string.camera_native_raw_title)
        compose.onNodeWithText(app.getString(R.string.camera_raw_candidate_crop_pending)).assertDoesNotExist()
        openExperiments()
        compose.onNodeWithText(control).performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText(app.getString(R.string.camera_raw_candidate_crop_pending)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_raw_candidate_dimensions,4080,3072)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(control).performScrollTo().performClick().assertIsOff()
        compose.onNodeWithText(app.getString(R.string.camera_raw_candidate_crop_pending)).assertDoesNotExist()
    }

    @Test fun nightRawIsAnExplicitMutuallyExclusiveDraftWithNoHiddenMaximumRequest(){
        val app=RuntimeEnvironment.getApplication()
        var open by mutableStateOf(true)
        var night by mutableStateOf(false)
        var native by mutableStateOf(true)
        var fresh by mutableStateOf(false)
        var maximum:com.argentroom.app.camera.maxraw.RawSize?=null
        var maxApplied=false
        val size=com.argentroom.app.camera.maxraw.RawSize(8000,6000)
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    if(open)CameraOutputDialog(null,CameraPixelLimit.MAX,20_000_000,maxRawChoices=listOf(size),
                        selectedMaxRaw=size,onMaxRawChange={maximum=it;maxApplied=true},
                        nativeRawMode=native,onNativeRawModeChange={native=it},
                        freshRawMode=fresh,onFreshRawModeChange={fresh=it},
                        nightRawMode=night,onNightRawModeChange={night=it},
                        onDismiss={open=false}){_,_->open=false}
                }
            }
        }
        val label=app.getString(R.string.camera_night_raw_title)
        val ordinary=app.getString(R.string.camera_native_raw_title)
        val sameFrame=app.getString(R.string.camera_fresh_raw_title)
        compose.onNodeWithText(label).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(ordinary).performScrollTo().assertIsOff()
        compose.onNodeWithText(sameFrame).performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText(label).performScrollTo().assertIsOff()
        compose.runOnIdle{assertFalse(night);assertTrue(native);assertFalse(fresh);assertFalse(maxApplied)}
        compose.onNodeWithText(app.getString(R.string.editor_cancel)).performClick()
        compose.runOnIdle{assertFalse(night);assertTrue(native);assertFalse(fresh);assertFalse(maxApplied);open=true}
        compose.onNodeWithText(label).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(app.getString(R.string.camera_night_raw_note)).performScrollTo().assertIsDisplayed()
        proof("camera-night-raw-opt-in-large")
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle{assertTrue(night);assertFalse(native);assertFalse(fresh);assertTrue(maxApplied);assertNull(maximum)}
    }


    @Test fun oneExplicitDraftResetDisarmsEveryExperimentalReadoutBeforeNextShutter(){
        val app=RuntimeEnvironment.getApplication()
        val size=com.argentroom.app.camera.maxraw.RawSize(8000,6000)
        var native by mutableStateOf(true)
        var selected by mutableStateOf<com.argentroom.app.camera.maxraw.RawSize?>(size)
        var applied=false
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CameraOutputDialog(null,CameraPixelLimit.MAX,12_000_000,maxRawChoices=listOf(size),
                    selectedMaxRaw=selected,onMaxRawChange={selected=it},nativeRawMode=native,
                    onNativeRawModeChange={native=it},onDismiss={}){_,_->applied=true}
            }
        }
        val reset=compose.onNodeWithTag("ar_camera_experiments_reset").performScrollTo().assertIsDisplayed()
        reset.performClick()
        compose.runOnIdle{assertTrue(native);assertEquals(size,selected);assertFalse(applied)}
        compose.onNodeWithText(app.getString(R.string.camera_native_raw_title)).performScrollTo().assertIsOff()
        compose.onNodeWithTag("ar_camera_experiments").performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_native_raw_title)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle{assertFalse(native);assertNull(selected);assertTrue(applied)}
    }


    @Test fun higherRawShortcutOnlyInspectsThisCropAndNeverChangesCameraUntilApply() {
        val app=RuntimeEnvironment.getApplication()
        val size=com.argentroom.app.camera.maxraw.RawSize(8000,6000)
        val active=com.argentroom.app.camera.maxraw.RawSize(7984,5984)
        val current=FinderPreferences(false,true,false,androidx.camera.core.ImageCapture.FLASH_MODE_OFF,
            ShotDelay.NOW,SpCameraMetering.OFF,GridMode.OFF,false,false,false,false,null)
        var open by mutableStateOf(true)
        var confirmed by mutableStateOf<Float?>(null)
        var ordinary by mutableStateOf(3_000_000L)
        var allowed by mutableStateOf(false)
        var applied=0
        val selected=mutableListOf<com.argentroom.app.camera.maxraw.RawSize?>()
        val finderUpdates=mutableListOf<FinderPreferences>()
        compose.setContent { SpektraTheme(dark=true,dynamicColor=false) {
            if(open) CameraOutputDialog(null,CameraPixelLimit.MP12,ordinary,
                maxRawChoices=if(allowed)listOf(size) else emptyList(),
                maxRawActiveExtents=mapOf(size to active),confirmedReadoutShortcutZoom=confirmed,
                rawCropFactor=confirmed?:1f, onMaxRawChange={selected.add(it)},finder=current,
                onFinder={finderUpdates.add(it)},onDismiss={open=false}) { _,_->applied++;open=false }
        } }
        fun shortcut()=compose.onNodeWithTag("ar_camera_cropped_raw_choice")
        fun choice()=compose.onNodeWithText("8000 × 6000 · 48 MP")
        shortcut().assertDoesNotExist()
        compose.runOnIdle { confirmed=2f }
        shortcut().assertDoesNotExist()  // no real readout offer
        compose.runOnIdle { allowed=true; confirmed=null }
        shortcut().assertDoesNotExist()  // unknown active lens / crop
        compose.runOnIdle { confirmed=1f }
        shortcut().assertDoesNotExist()  // not a digital crop
        compose.runOnIdle { confirmed=2f; ordinary=12_000_000L }
        shortcut().assertDoesNotExist()  // current print cap already met
        compose.runOnIdle { ordinary=3_000_000L }
        shortcut().performScrollTo().assertIsDisplayed().assertHasClickAction()
        proof("camera-crop-resolution-entry")
        shortcut().performClick()
        choice().assertIsDisplayed()
        proof("camera-crop-resolution-destination")
        choice().performClick()
        compose.runOnIdle { assertTrue(selected.isEmpty());assertTrue(finderUpdates.isEmpty());assertEquals(0,applied) }
        compose.onNodeWithText(app.getString(R.string.editor_cancel)).performClick()
        compose.runOnIdle { assertTrue(selected.isEmpty());assertEquals(0,applied);open=true }
        shortcut().performScrollTo().performClick()
        choice().assertIsDisplayed()
        // Opening the options and applying without choosing must not change the sensor either.
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertTrue(selected.isEmpty());assertTrue(finderUpdates.isEmpty());assertEquals(1,applied);open=true }
        shortcut().performScrollTo().performClick()
        choice().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle { assertEquals(listOf(size),selected);assertTrue(finderUpdates.isEmpty());assertEquals(2,applied) }
    }

    @Test fun groupedSettingsStayOnOneScreenAndApplyOnce() {
        val app=RuntimeEnvironment.getApplication()
        var chosen:CameraOutputPreset?=null
        var next:FinderPreferences?=null
        var night=false
        val current=FinderPreferences(false,false,true,androidx.camera.core.ImageCapture.FLASH_MODE_AUTO,
            ShotDelay.NOW,SpCameraMetering.OFF,GridMode.OFF,false,false,false,false,null)
        compose.setContent { SpektraTheme(dark=true,dynamicColor=false) {
            CameraOutputDialog(null,CameraPixelLimit.MP12,12_000_000,finder=current,
                onFinder={next=it},onNightRawModeChange={night=it},onDismiss={}) { preset,_->chosen=preset }
        } }
        fun tab(name:String) = compose.onNodeWithTag("finder_section_"+name).assertIsDisplayed().performClick()
        fun option(id:Int)=compose.onNodeWithText(app.getString(id)).performScrollTo().assertIsDisplayed()
        tab("EDGE")
        option(R.string.sp_edge_show).performClick()
        tab("VIEW")
        option(R.string.spcam_level).performClick()
        tab("DEVELOP")
        option(R.string.camera_output_raw_balance)
        tab("SENSOR")
        option(R.string.camera_night_raw_title).performClick()
        compose.runOnIdle { assertNull(chosen);assertNull(next);assertFalse(night) }
        tab("EDGE")
        option(R.string.sp_edge_show).assertIsOn()
        compose.onNodeWithText(app.getString(R.string.camera_output_apply)).performClick()
        compose.runOnIdle {
            assertTrue(chosen!!.filmEdge)
            assertEquals(current.copy(level=true).forExperiment(),next)
            assertTrue(night)
        }
    }
}
