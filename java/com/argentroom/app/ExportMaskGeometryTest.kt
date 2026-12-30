/* Argentroom for Android — geometry and ordering contract for ExportMask / ExportPrintLayout. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.editor.ExportMask
import com.argentroom.app.export.ExportMaskTags
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-port-mdpi")
class ExportMaskGeometryTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun mountWithPhoto(
        aspect: Float?,
        fontScale: Float = 1f,
        onCancel: () -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalSpReduceMotion provides true,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                SpektraTheme(dark = true, dynamicColor = false) {
                    ExportMask(
                        runId = 7L,
                        onCancel = onCancel,
                        photoSlot = if (aspect != null) {
                            { m -> Box(m.background(Color(0xFF443322))) }
                        } else null,
                        photoAspectOverride = aspect,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun portraitOrderAndTightGapHoldAcrossAspectRatios() {
        var aspect by mutableStateOf(3f / 4f)
        compose.setContent {
            CompositionLocalProvider(
                LocalSpReduceMotion provides true,
                LocalDensity provides Density(LocalDensity.current.density, 1f),
            ) {
                SpektraTheme(dark = true, dynamicColor = false) {
                    ExportMask(
                        runId = 7L,
                        onCancel = {},
                        photoSlot = { m -> Box(m.background(Color(0xFF443322))) },
                        photoAspectOverride = aspect,
                    )
                }
            }
        }
        compose.waitForIdle()
        for (next in listOf(3f / 4f, 4f / 3f, 1f, 16f / 9f, 3f)) {
            compose.runOnIdle { aspect = next }
            compose.waitForIdle()
            val photo = compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).fetchSemanticsNode().boundsInRoot
            val stage = compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot
            val progress = compose.onNodeWithTag(ExportMaskTags.PROGRESS).fetchSemanticsNode().boundsInRoot
            val cancel = compose.onNodeWithTag(ExportMaskTags.CANCEL).fetchSemanticsNode().boundsInRoot

            assertTrue("aspect=$next photo.bottom=${photo.bottom} < stage.top=${stage.top}", photo.bottom < stage.top)
            assertTrue("aspect=$next stage.bottom=${stage.bottom} <= progress.top=${progress.top}", stage.bottom <= progress.top + 0.5f)
            assertTrue("aspect=$next progress.bottom=${progress.bottom} <= cancel.top=${cancel.top}", progress.bottom <= cancel.top + 0.5f)

            // Target 16 dp between actual photo bottom and stage text (mdpi: 1 px = 1 dp).
            val gap = stage.top - photo.bottom
            assertTrue("aspect=$next gap=$gap expected in 12..20", gap in 12f..20f)
            assertTrue("aspect=$next cancel touch height=${cancel.height}", cancel.height >= 48f)
            assertTrue("aspect=$next cancel inside screen bottom=${cancel.bottom}", cancel.bottom <= 800f)
            // Aspect ratio preserved within rounding tolerance.
            assertEquals(next, photo.width / photo.height, 0.08f)
        }
    }

    @Test fun noPhotoPathKeepsStageAboveProgressAboveCancel() {
        var cancelled = 0
        mountWithPhoto(aspect = null, onCancel = { cancelled++ })
        compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).assertDoesNotExist()
        val stage = compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot
        val progress = compose.onNodeWithTag(ExportMaskTags.PROGRESS).fetchSemanticsNode().boundsInRoot
        val cancel = compose.onNodeWithTag(ExportMaskTags.CANCEL).fetchSemanticsNode().boundsInRoot
        assertTrue(stage.bottom <= progress.top + 0.5f)
        assertTrue(progress.bottom <= cancel.top + 0.5f)
        compose.onNodeWithTag(ExportMaskTags.CANCEL).assertIsDisplayed()
        compose.onNodeWithTag("ar_export_real_stage").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "de-rDE-w320dp-h640dp-port-mdpi")
    fun narrowScreenAndLargeGermanTypeKeepCancelReachableAndOrderIntact() {
        var cancelled = 0
        mountWithPhoto(aspect = 4f / 3f, fontScale = 1.6f, onCancel = { cancelled++ })
        val photo = compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).fetchSemanticsNode().boundsInRoot
        val stage = compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot
        val progress = compose.onNodeWithTag(ExportMaskTags.PROGRESS).fetchSemanticsNode().boundsInRoot
        val cancel = compose.onNodeWithTag(ExportMaskTags.CANCEL).fetchSemanticsNode().boundsInRoot
        assertTrue(photo.bottom < stage.top)
        assertTrue(stage.bottom <= progress.top + 0.5f)
        assertTrue(progress.bottom <= cancel.top + 0.5f)
        assertTrue("Cancel must remain inside viewport: ${cancel.bottom}", cancel.bottom <= 640f)
        compose.onNodeWithTag(ExportMaskTags.CANCEL).performClick()
    }

    @Test @Config(qualifiers = "en-rUS-w844dp-h390dp-land-mdpi")
    fun landscapePlacesPhotoBesideControlsWithStageAboveProgressAboveCancel() {
        mountWithPhoto(aspect = 4f / 3f)
        val photo = compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).fetchSemanticsNode().boundsInRoot
        val stage = compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot
        val progress = compose.onNodeWithTag(ExportMaskTags.PROGRESS).fetchSemanticsNode().boundsInRoot
        val cancel = compose.onNodeWithTag(ExportMaskTags.CANCEL).fetchSemanticsNode().boundsInRoot
        assertTrue("photo right ${photo.right} <= stage left ${stage.left}", photo.right <= stage.left)
        assertTrue(stage.bottom <= progress.top + 0.5f)
        assertTrue(progress.bottom <= cancel.top + 0.5f)
        assertTrue(cancel.bottom <= 390f)
    }

    @Test @Config(qualifiers = "ar-rEG-w390dp-h800dp-port-mdpi")
    fun rtlPortraitKeepsPhotoStageProgressCancelOrder() {
        mountWithPhoto(aspect = 4f / 3f)
        val photo = compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).fetchSemanticsNode().boundsInRoot
        val stage = compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot
        val progress = compose.onNodeWithTag(ExportMaskTags.PROGRESS).fetchSemanticsNode().boundsInRoot
        val cancel = compose.onNodeWithTag(ExportMaskTags.CANCEL).fetchSemanticsNode().boundsInRoot
        assertTrue(photo.bottom < stage.top)
        assertTrue(stage.bottom <= progress.top + 0.5f)
        assertTrue(progress.bottom <= cancel.top + 0.5f)
        assertTrue((stage.top - photo.bottom) in 12f..20f)
    }
}
