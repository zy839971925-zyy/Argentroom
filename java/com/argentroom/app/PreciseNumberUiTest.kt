/* Argentroom — signed numeric adjustments via the real Compose controls. GPLv3. */
package com.argentroom.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.silverphase.SpRulerRow
import com.argentroom.app.ui.NumericEntryDialog
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h540dp-port-mdpi")
class PreciseNumberUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private fun action(id: Int) = compose.onNodeWithText(app.getString(id))
    private fun input() = compose.onNode(hasSetTextAction())
    private fun changeSign() {
        compose.onNodeWithContentDescription(app.getString(R.string.widget_numeric_entry_sign_toggle))
            .assertIsDisplayed().performClick()
    }

    @Test fun exposureEntryReplacesTheReadoutAndCommitsOnceOnDone() {
        val value = mutableStateOf(-0.0)
        val values = mutableListOf<Double>()
        val title = app.getString(R.string.light_film)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                SpRulerRow(
                    title = title, value = value.value, lo = -4.0, hi = 4.0, defaultValue = 0.0,
                    onValue = { values += it; value.value = it },
                    onReset = { error("Unexpected reset") }, onInteraction = {},
                )
            }
        }
        compose.onNodeWithText("0.00").assertIsDisplayed()
        val label = app.getString(R.string.sp_enter_value, title)
        compose.onNodeWithContentDescription(label).performClick()
        compose.onNodeWithText(label).assertIsDisplayed()
        input().assertIsFocused().performTextInput("１．２５")
        changeSign()
        input().assertTextContains("-１．２５")
        input().performImeAction()
        input().assertDoesNotExist()
        compose.onNodeWithText("-1.25").performClick()
        input().performTextReplacement("9")
        action(R.string.sp_ok).assertIsNotEnabled()
        input().performImeAction()
        input().assertExists()
        action(R.string.sp_cancel).performClick()
        compose.onNodeWithText("-1.25").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(-1.25), values) }
    }

    @Test fun sliderDoesNotClampATypoBehindAnError() {
        val open = mutableStateOf(true)
        val values = mutableListOf<Float>()
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                if (open.value) NumericEntryDialog(
                    "EV", "0.00", -4f..4f, .25f, 2, { open.value = false }, { values += it },
                )
            }
        }
        input().assertIsFocused().performTextInput("11")
        action(R.string.widget_numeric_entry_set).assertIsNotEnabled()
        input().performImeAction()
        input().assertExists()
        input().performTextReplacement("＋０，７５")
        changeSign()
        action(R.string.widget_numeric_entry_set).assertIsEnabled().performClick()
        input().assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(-.75f), values) }
    }
}
