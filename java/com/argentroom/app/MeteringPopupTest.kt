/* Argentroom — popup placement, gesture ownership and current edit. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.look.AutoExposureControl
import com.argentroom.app.look.MeteringPopupPositionProvider
import com.argentroom.app.silverphase.StudioFeedback
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class MeteringAnchorTest {
    @Test fun alignLeadingEdgesAndClampBothAxesWithLargeFontsAndSplitWindows() {
        var above: Boolean? = null
        val provider = MeteringPopupPositionProvider { above = it }
        val size = IntSize(320, 320)
        fun place(y: Int, h: Int, rtl: Boolean, width: Int = 128) = provider.calculatePosition(
            IntRect(36, y, 300, y + 48), size,
            if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, IntSize(width, h),
        )
        assertEquals(IntOffset(36, 28), place(180, 152, false))
        assertEquals(true, above)
        assertEquals(IntOffset(172, 84), place(36, 152, true))
        assertEquals(false, above)
        assertEquals(IntOffset(36, 0), place(180, 230, false))
        assertEquals(true, above)
        assertEquals(IntOffset(0, 90), place(112, 230, true, 315))
        assertEquals(false, above)
        assertEquals(IntOffset.Zero, place(112, 360, false, 400))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h540dp-port-mdpi")
class MeteringPopupTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val enabled = mutableStateOf(true)
    private val generation = mutableStateOf(0)
    private val changes = mutableListOf<Pair<Int, Boolean>>()
    private lateinit var scroll: ScrollState

    private fun show() {
        compose.setContent {
            val revision = generation.value
            SpektraTheme(dark = true, dynamicColor = false) {
                StudioFeedback(systemMotionOff = false, reduceMotion = true, hapticsEnabled = false) {
                    scroll = rememberScrollState(initial = 128)
                    Column(Modifier.verticalScroll(scroll)) {
                        Spacer(Modifier.height(350.dp))
                        AutoExposureControl(
                            enabled.value, "matrix", listOf("matrix", "average"),
                            onAutoExposureChange = {
                                enabled.value = it
                                changes += revision to it
                            },
                            onMethodChange = { fail("No meter change requested") },
                        )
                        Spacer(Modifier.height(600.dp))
                    }
                }
            }
        }
    }

    private fun named(id: Int) = compose.onNodeWithContentDescription(
        RuntimeEnvironment.getApplication().getString(id),
    )

    @Test fun afterUndoALongSwipeEnablesOnlyTheCurrentEditAndOnlyOnce() {
        show()
        compose.runOnIdle { generation.value = 1; enabled.value = false }
        named(R.string.widget_ae_description).performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, -42f)) }
            up()
        }
        val grip = named(R.string.widget_ae_drag_handle).assertIsDisplayed()
        assertTrue(grip.fetchSemanticsNode().size.height >= 48)
        grip.performSemanticsAction(SemanticsActions.Dismiss)
        named(R.string.widget_ae_drag_handle).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(enabled.value)
            assertEquals(listOf(1 to true), changes)
        }
        named(R.string.widget_ae_description).performClick()
        named(R.string.widget_ae_drag_handle).performClick()
        named(R.string.widget_ae_drag_handle).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(1 to true), changes) }
    }

    @Test fun aDownwardSwipeStillScrollsTheEditor() {
        show()
        val before = compose.runOnIdle { scroll.value }
        named(R.string.widget_ae_description).performTouchInput {
            down(center)
            repeat(3) { moveBy(Offset(0f, 26f)) }
            up()
        }
        compose.runOnIdle {
            assertTrue(scroll.value < before)
            assertTrue(changes.isEmpty())
        }
        named(R.string.widget_ae_drag_handle).assertDoesNotExist()
    }
}
