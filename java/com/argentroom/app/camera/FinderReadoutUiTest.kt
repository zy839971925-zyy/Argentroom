// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
class FinderReadoutUiTest {
    @get:Rule(order=0) val activity=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun actualRecoveryButtonLabelAndAccessibleClickMatch() {
        val kind=mutableIntStateOf(0)
        val clicked=mutableListOf<FinderRecoveryAction>()
        val notices=listOf(
            FinderRecoveryAction.REOPEN to R.string.camera_session_reopen,
            FinderRecoveryAction.TRY_JPEG to R.string.camera_compat_try_jpeg,
            FinderRecoveryAction.RETRY_RAW to R.string.camera_compat_retry_raw,
            FinderRecoveryAction.INSPECT_OPTICS to R.string.camera_native_optics_failure_details,
            FinderRecoveryAction.USE_AUTO to R.string.camera_manual_use_auto,
        )
        val labels=mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                val k=kind.intValue
                val d=SpDriveState(serial=22,phase=SpDrivePhase.FAILED,
                    failure=if(k==0)CameraCaptureFailure.SESSION else CameraCaptureFailure.REJECTED)
                val n=finderRecoveryNotice(d,true,0L,k==4,k>=3,true,true,k==2,true,0)
                val txt=stringResource(notices[k].second)
                if(labels.size==k)labels+=txt
                CameraStatus(d,0,null,null,null,0f,false,false,null,null,
                    failureLabel=n.message?.let { stringResource(it) },connectionAction=n.action?.label,
                    onConnectionAction=n.action?.let { a -> { clicked+=a } })
            }
        }
        for(i in notices.indices) {
            compose.runOnIdle { kind.intValue=i };compose.waitForIdle()
            compose.onNodeWithText(labels[i]).performClick()
            compose.runOnIdle { assertEquals(notices.take(i+1).map { it.first },clicked) }
        }
    }

    @Test fun actualCandidateReadoutNeverConfusesNativeStreamWithPrintLimit() {
        val kind=mutableIntStateOf(0)
        val plan=planCameraSession(false,true,true,false,1f,1f,true,false,fixedRawFieldOfView=true)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                Text(when(kind.intValue) {
                    0 -> finderCaptureReadout(CameraReadoutOffer(nativeRawSource=RawSize(8000,6000)),plan,true,false,CameraPixelLimit.MP12)
                    1 -> finderCaptureReadout(CameraReadoutOffer(48_000_000),plan,true,false,CameraPixelLimit.MP12)
                    2 -> finderMaximumCaptureReadout(RawSize(8000,6000),2f,false,CameraPixelLimit.MAX)
                    3 -> finderMaximumCaptureReadout(RawSize(8000,6000),2f,true,CameraPixelLimit.MAX)
                    else -> finderMaximumCaptureReadout(null,2f,false,CameraPixelLimit.MAX)
                })
            }
        }
        for((i,expected) in listOf("Native RAW trial  ·  Candidate 48.0 MP before crop",
          "RAW candidate  ·  Est. ≤12.0 MP","RAW candidate MAX · Est. ≤12.0 MP",
          "RAW candidate MAX · Est. ≤9.0 MP","RAW candidate MAX").withIndex()) {
            compose.runOnIdle {kind.intValue=i};compose.onNodeWithText(expected).assertIsDisplayed()
        }
    }

    @Test fun highZoomFinderAndOutputRecipeReportRealNonzeroPixels() {
        val zoom=mutableIntStateOf(40)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                Column {
                    val q=zoom.intValue.toFloat()
                    Text(finderMaximumCaptureReadout(RawSize(8000,6000),q,false,CameraPixelLimit.MAX))
                    CameraOutputReceipt(CameraOutputPreset(),CameraPixelLimit.MAX,cameraCropPixels(8000,6000,q,false))
                }
            }
        }
        compose.onNodeWithText("RAW candidate MAX · Est. ≤30,000 px").assertIsDisplayed()
        compose.onNodeWithText("Up to 30,000 px*").assertIsDisplayed()
        compose.runOnIdle{zoom.intValue=100}
        compose.onNodeWithText("RAW candidate MAX · Est. ≤4,800 px").assertIsDisplayed()
        compose.onNodeWithText("Up to 4,800 px*").assertIsDisplayed()
    }

    @Test @Config(qualifiers="zh-rCN-w360dp-h740dp-port-mdpi")
    fun chineseSmallAndFractionalPixelCountsFromRealResources() {
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                Column {
                    Text(finderMaximumCaptureReadout(RawSize(8000,6000),40f,false,CameraPixelLimit.MAX))
                    CameraOutputReceipt(CameraOutputPreset(),CameraPixelLimit.MAX,4_800)
                    // One-decimal upper bound must not round 12,040,000 down to 12,000,000.
                    Text(cameraPixelQuantity(12_040_000,CameraPixelPrecision.FINDER))
                    Text(cameraPixelQuantity(12_040_000,CameraPixelPrecision.NATIVE_SENSOR))
                }
            }
        }
        compose.onNodeWithText("30,000 像素",substring=true).assertIsDisplayed()
        compose.onNodeWithText("预计上限 4,800 像素*").assertIsDisplayed()
        compose.onNodeWithText("12.1 MP").assertIsDisplayed()
        compose.onNodeWithText("12.0 MP").assertIsDisplayed()
    }
}
