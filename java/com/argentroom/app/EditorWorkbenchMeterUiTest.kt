// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.argentroom.app.editor.EditorStageHost
import com.argentroom.app.editor.rememberEditorMeterDispatch
import com.argentroom.app.look.ExposureMeterAnchor
import com.argentroom.app.look.ParamsState
import com.argentroom.app.silverphase.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h780dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorWorkbenchMeterUiTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun realRemeasureButtonUsesDisplayedRevisionWithoutRecreatingThePanel() {
        SpText.bind(RuntimeEnvironment.getApplication().resources)
        var rev by mutableIntStateOf(7)
        val sessions = mutableSetOf<EditorStageHost>()
        val readings = mutableListOf<Pair<String?, Int>>()
        val state = ParamsState().apply {
            autoExposure = true
            autoExposureMethod = "adaptive_matrix"
            meteringAnchor = ExposureMeterAnchor("adaptive_matrix", -.75f)
        }
        compose.setContent {
            // Plain revision belongs to this published frame, not the lifetime of the session.
            val published = rev
            val dispatch = rememberEditorMeterDispatch { method -> readings.add(method to published) }
            val panel = remember(state) { object : EditorStageHost(state, { emptyList() }, { false }) {
                override val isRaw = true
                override val imageAspect = 1.5f
                override val enabled = true
                override fun setMeteringMethod(method: String?) { dispatch(method) }
                override fun interaction(active: Boolean) = Unit
                override fun openMaterials(paper: Boolean) = Unit
                override fun materialOrigin(paper: Boolean, origin: SpOrigin) = Unit
                @Composable override fun ColumnScope.cropControls() = Unit
            } }
            SideEffect { sessions.add(panel) }
            Column { SpMeteringControls(panel) }
        }
        val remeasure = compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.meter_remeter))
        remeasure.performClick()
        compose.runOnIdle { rev = 11 }
        compose.waitForIdle()
        remeasure.performClick()
        compose.runOnIdle {
            assertEquals(1, sessions.size)
            assertEquals(listOf("adaptive_matrix" to 7, "adaptive_matrix" to 11), readings)
        }
    }
}
