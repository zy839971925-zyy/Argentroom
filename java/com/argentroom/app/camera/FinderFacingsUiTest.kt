// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.CameraInfoUnavailableException
import androidx.camera.core.CameraSelector
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FinderFacingsUiTest {
    @get:Rule(order=0) val activity = ComposeHostActivityRule()
    @get:Rule(order=1) val compose = createComposeRule()

    @Test fun failureDoesNotPretendThereIsNoCameraOrSilentlySelectFront() {
        val states = mutableMapOf<String, FinderFacings>()
        compose.setContent {
            val rear = rememberFinderFacings("camera", 0) { key ->
                if (key === CameraSelector.DEFAULT_BACK_CAMERA) throw CameraInfoUnavailableException("busy")
                true
            }
            val unreadable = rememberFinderFacings("unknown", 0) { throw CameraInfoUnavailableException("warming") }
            val starting = rememberFinderFacings(null, 0) { throw AssertionError("called before provider exists") }
            SideEffect { states["rear"] = rear; states["both"] = unreadable; states["starting"] = starting }
        }
        compose.runOnIdle {
            for (state in states.values) { assertFalse(state.none); assertFalse(state.useFront(false)); assertTrue(state.useFront(true)) }
            assertTrue(states.getValue("rear").mayFlip)
            assertTrue(FinderFacings(false, true).useFront(false))
            assertFalse(FinderFacings(true, false).useFront(true))
        }
    }

    @Test fun confirmedEmptyFinderOffersRetryAndRecoversOnSameProviderWithoutShutter() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val retryText = ctx.getString(R.string.spcam_retry)
        val missing = ctx.getString(R.string.spcam_unavailable)
        val provider = Any()
        var probes = 0
        var retries = 0
        var previewCount = 0
        compose.setContent {
            var revision by remember { mutableIntStateOf(0) }
            val facings = rememberFinderFacings(provider, revision) { key ->
                probes++
                revision > 0 && key === CameraSelector.DEFAULT_BACK_CAMERA
            }
            Box {
                CameraFinder(false,facings.none,false,false,null,false,GridMode.OFF,false,0f,true,0f,{},{},{_,_->},{},
                    onRetry = { retries++; revision++ }, countdown=0,onCancel={},curtain=null) { SideEffect { previewCount++ } }
            }
        }
        compose.onNodeWithText(missing).assertExists()
        compose.runOnIdle { assertEquals(2,probes); assertEquals(0,previewCount) }
        compose.onNodeWithText(retryText).performClick()
        compose.onNodeWithText(missing).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1,retries); assertEquals(4,probes); assertTrue(previewCount > 0) }
    }
}
