// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-port-mdpi")
class FinderJpegConsentDialogTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun exactJpegConfirmationDoesNotSendAFreshRawOrCaptureTwice() {
        val consent=ManualOpticFormatConsent()
        val dispatched=mutableListOf<Pair<CameraSaveChoice,FinderExposureFormat>>()
        val title=ApplicationProvider.getApplicationContext<Context>().getString(R.string.camera_manual_format_title)
        val jpeg=ApplicationProvider.getApplicationContext<Context>().getString(R.string.camera_manual_format_jpeg)
        compose.setContent { SpektraTheme(dark=true,dynamicColor=false) {
            if (consent.open) ManualOpticFormatDialog(onJpeg={
                val destination=consent.chooseJpeg(rememberForSession=false)
                if (destination!=null) dispatched+=destination to consent.forExposure(true,true,null,true)
            },onKeepRaw=consent::dismiss)
        } }
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.runOnIdle { assertFalse(consent.beforeShutter(CameraSaveChoice.APP_ONLY)) }
        compose.onNodeWithText(jpeg).performClick()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(CameraSaveChoice.APP_ONLY to FinderExposureFormat(false,null,false)),dispatched)
            assertNull(consent.chooseJpeg(false))
            assertTrue(consent.forExposure(true,false,null,true).fresh)
        }
    }
}
