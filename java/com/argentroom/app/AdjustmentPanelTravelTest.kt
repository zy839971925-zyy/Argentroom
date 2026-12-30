/* Argentroom: physical and accessible panel control act on the same current edit. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.AdjustmentPanel
import com.argentroom.app.editor.Category
import com.argentroom.app.editor.PanelOverlay
import com.argentroom.app.silverphase.StudioFeedback
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
class AdjustmentPanelTravelTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val tall = mutableStateOf(false)
    private val opened = mutableStateOf(true)
    private val revision = mutableStateOf(1)
    private val changes = mutableListOf<String>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val title get() = app.getString(Category.EXPOSURE.labelRes)

    private fun mount(hinge: Boolean = false) {
        val dim = mutableStateOf(false)
        compose.setContent {
            val current = revision.value
            SpektraTheme(dark = true, dynamicColor = false) {
                StudioFeedback(systemMotionOff = false, reduceMotion = true, hapticsEnabled = false) {
                    Box(Modifier.fillMaxSize()) {
                        PanelOverlay(visible = opened.value, dimming = dim) {
                            AdjustmentPanel(
                                Category.EXPOSURE, modifier = Modifier.testTag("tray"),
                                onDismiss = { changes += "$current:close"; opened.value = false },
                                tall = tall.value, onTallChange = {
                                    changes += "$current:$it"
                                    tall.value = it
                                },
                                fixedHeight = if (hinge) 270.dp else null,
                            ) { Spacer(Modifier.height(720.dp)) }
                        }
                    }
                }
            }
        }
    }

    private fun height() = compose.onNodeWithTag("tray").fetchSemanticsNode().size.height
    private fun handle() = compose.onNodeWithContentDescription(app.getString(R.string.editor_panel_title, title))

    private fun SemanticsNodeInteraction.slide(delta: Float) = performTouchInput {
        down(center)
        repeat(3) { moveBy(Offset(0f, delta / 3f)) }
        up()
    }

    @Test fun tapAndAccessibleActivationResizeThenDragAndDismissOperateOnTheCurrentEdit() {
        mount()
        val compact = height()
        val action = handle().assertIsDisplayed().fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals(app.getString(R.string.editor_panel_expand), action.label)
        handle().performTouchInput { click() }
        assertTrue(height() > compact)
        handle().performClick()
        assertEquals(compact, height())
        compose.runOnIdle { revision.value = 2 }
        handle().slide(-90f)
        assertTrue(height() > compact)
        handle().slide(90f)
        assertEquals(compact, height())
        handle().performSemanticsAction(SemanticsActions.Dismiss)
        compose.onNodeWithTag("tray").assertDoesNotExist()
        assertEquals(listOf("1:true", "1:false", "2:true", "2:false", "2:close"), changes)
    }

    @Test fun tabletopHeightIsFixedAndClosingNeverMutatesNextUnfoldedHeight() {
        tall.value = true
        mount(hinge = true)
        val label = app.getString(R.string.editor_close_panel_named, title)
        val grip = compose.onNodeWithContentDescription(label)
        assertEquals(270, height())
        grip.slide(-90f)
        assertEquals(270, height())
        grip.assertHasClickAction().performTouchInput { click() }
        compose.onNodeWithTag("tray").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(tall.value)
            assertEquals(listOf("1:close"), changes)
        }
    }
}
