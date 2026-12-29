// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.export.BatchExportProgress
import com.argentroom.app.export.BatchExportTracker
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
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraArchiveDevelopUiTest {
    @get:Rule(order=0) val activity=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private fun mount() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true) {
                    Box(Modifier.fillMaxSize()) {
                        CameraOriginalArchiveDialog(onClose={},onOpenInEditor={error("batch must not open editor")})
                    }
                }
            }
        }
    }
    private fun proof(name:String) {
        if(System.getenv("ARGENTROOM_ARCHIVE_DEVELOP_PROOFS")!="1")return
        val bitmap=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File("build/reports/archive-develop").also{it.mkdirs()}.resolve(name).outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
    @Test fun actualArchiveSelectionConfirmationAndBackAtTwoTimesText() {
        bindCameraTestProviders(app);val originals=batchProjectOriginals(app)
        mount()
        val list=compose.onNodeWithTag("camera.archive.list")
        val select=hasText(app.getString(R.string.camera_batch_enter_selection))
        compose.waitUntil(10_000){runCatching{list.performScrollToNode(select);true}.getOrDefault(false)}
        compose.onNode(select).performClick()
        val all=hasText(app.getString(R.string.camera_batch_select_all,3))
        list.performScrollToNode(all);compose.onNode(all).performClick()
        val action=compose.onNodeWithTag("camera.archive.develop")
        action.assertIsDisplayed().assertHasClickAction().performClick()
        compose.onNodeWithText(app.getString(R.string.archive_develop_title)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.archive_develop_brief)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.archive_develop_start_action)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.archive_develop_contract)).assertExists()
        assertEquals(originals.size,CameraOriginalArchive.list(app).originals.size)
        assertNull(BatchExportTracker.state.value)
        proof("selection-confirmation-2x.png")
        compose.onNodeWithTag("camera.archive.develop.back").assertIsDisplayed().performClick()
        action.assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.archive_develop_selected,3)).assertExists()
        assertNull(BatchExportTracker.state.value)
    }
    // Result UI uses actual tracker data shape; no claim of renderer execution from this test.
    @Test fun visiblePerPhotoResultsAndDoneAtLargeText() {
        bindCameraTestProviders(app)
        val p=BatchExportProgress(172L,3,1,1,null,true,cancelled=true,
            archiveRows=listOf(ArchiveDevelopRow("A.dng",ArchiveDevelopOutcome.PUBLISHED),
                ArchiveDevelopRow("B.jpg",ArchiveDevelopOutcome.MISSING_ORIGINAL),
                ArchiveDevelopRow("C.dng",ArchiveDevelopOutcome.NOT_RUN)))
        BatchExportTracker.publish(p)
        // A later unrelated export has replaced the ordinary tracker.
        val other=BatchExportProgress(173L,1,1,0,null,true)
        BatchExportTracker.publish(other)
        try {
            mount()
            val list=compose.onNodeWithTag("camera.archive.develop.results")
            for(label in listOf(R.string.archive_develop_published,R.string.archive_develop_missing,R.string.archive_develop_not_run)) {
                val row=hasText(app.getString(label))
                list.performScrollToNode(row);compose.onNode(row).assertIsDisplayed()
            }
            proof("result-2x.png")
            compose.onNodeWithText(app.getString(R.string.tool_done)).assertIsDisplayed().performClick()
            assertNull(BatchExportTracker.archiveState.value)
            assertEquals(other,BatchExportTracker.state.value)
        }finally{BatchExportTracker.acknowledge(other);BatchExportTracker.acknowledgeArchive(p)}
    }
}
