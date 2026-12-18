/* Argentroom for Android — active export presentation is not a publication signal. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.export.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpExportStatus
import com.argentroom.app.ui.SpektraTheme
import java.text.NumberFormat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-mdpi")
class RunningExportUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun exercise(large: Boolean) {
        val flow = MutableStateFlow(0f)
        var clicks = 0
        val active = mutableStateOf(true)
        val resources = RuntimeEnvironment.getApplication().resources
        val numbers = NumberFormat.getPercentInstance(resources.configuration.locales[0])
        val label = resources.getString(R.string.sp_state_exporting)
        compose.setContent {
            CompositionLocalProvider(
                LocalSpReduceMotion provides large,
                LocalDensity provides Density(1f, if (large) 1.5f else 1f),
            ) {
                SpektraTheme(dark = true, dynamicColor = false) {
                    Column {
                        SpExportStatus(null, "6K", "idle", active.value, flow)
                        ExportSharePill(active.value, false, { clicks++ }, { clicks++ }, fractions = flow)
                        if (active.value) ExportProgressPill(large, fractions = flow)
                    }
                }
            }
        }
        fun expect(raw: Float, whole: Int) {
            compose.runOnIdle { flow.value = raw }
            compose.waitForIdle()
            val formatted = numbers.format(whole / 100.0)
            compose.onAllNodesWithText(formatted, useUnmergedTree = true).assertCountEquals(2)
            val status = if (whole > 0) "$label $formatted" else label
            compose.onNodeWithText("6K · $status").assertExists()
            compose.onNodeWithText(numbers.format(1.0), substring = true).assertDoesNotExist()
            val progress = SemanticsProperties.ProgressBarRangeInfo
            val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(progress), useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertEquals(2, nodes.size)
            assertTrue(nodes.all { it.config[progress].current in 0f..0.99f })
        }
        val stage = ExportProgressModel()
        stage.stage(ExportStage.ENCODE, 100L)
        expect(stage.value, 96)
        stage.encodeTick(13_100L)
        assertTrue(stage.value >= .99f)
        assertTrue(stage.value < ExportStage.PUBLISH.startFraction)
        expect(stage.value, 99)
        expect(1f, 99)
        compose.onNodeWithTag(EXPORT_PILL_EXPORT_TAG).performClick()
        compose.onNodeWithTag(EXPORT_PILL_SHARE_TAG).performClick()
        assertEquals(0, clicks)
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f)) expect(bad, 0)
        compose.runOnIdle { active.value = false }
        compose.waitForIdle()
        compose.onNodeWithText("6K · idle").assertExists()
        assertEquals(0, flow.subscriptionCount.value)
    }

    @Test fun stillEncodingIsNotSaved() = exercise(false)
    @Test @Config(qualifiers = "fr-rFR-w320dp-h720dp-mdpi")
    fun compactFrenchWithReducedMotion() = exercise(true)
    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-mdpi")
    fun compactChineseWithReducedMotion() = exercise(true)
}
