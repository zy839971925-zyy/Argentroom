// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.PreviewRegion
import com.argentroom.app.editor.ReferenceViewAccess
import com.argentroom.app.editor.rememberReferenceViewAccess
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReferenceViewAccessUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val res get() = RuntimeEnvironment.getApplication().resources
    private fun button(id: Int) = compose.onNodeWithContentDescription(res.getString(id), useUnmergedTree=false)
    private val inputColor = android.graphics.Color.rgb(22, 44, 118)
    private val printColor = android.graphics.Color.rgb(168, 64, 26)
    private fun frame(color: Int) = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun semanticActionSwitchesRealPixelsUntilReturnAndTouchStillEndsOnRelease() {
        val film = frame(printColor); val original = frame(inputColor)
        var split by mutableStateOf(false)
        var touch by mutableStateOf(false)
        val pointerEvents = mutableListOf<Boolean>()
        SpText.bind(res)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                val ref = rememberReferenceViewAccess("photo", original, true, split)
                val touchPeek: (Boolean) -> Unit = { if (it) ref.clear(); touch = it; pointerEvents += it }
                Column {
                    SpQuickActionStrip(SpQuickActions(false, false, true, split, {}, {}, null,
                        { split = !split }, touchPeek, true, ref), 1)
                    Box(Modifier.size(160.dp).testTag("proof-photo")) {
                        PreviewRegion(zoomRequests = emptyFlow(), preview = film, placeholder = null, before = original,
                            busy = false, decoding = false, exporting = false, renderErr = null, compareMode = split,
                            showHistogram = false, showClipping = false, gpuEnabled = false, gpuProxy = null,
                            gpuLut = null, gpuGain = 1f, onPointPicked = { _,_ -> }, onOpenMagnifier = {},
                            renderKey = 1, roiOverlay = null, onRoiSettled = {}, onRoiCleared = {},
                            peekOriginal = touch || ref.showing, onPhonePeek = touchPeek,
                            beforeIncludesArtisticBalance = true, reference = ref)
                    }
                }
            }
        }
        fun pixel() : Int {
            val b = compose.onNodeWithTag("proof-photo").captureToImage().asAndroidBitmap()
            return try { b.getPixel(b.width / 2, b.height / 2) } finally { b.recycle() }
        }
        val show = R.string.tool_viewer_adjusted_compare_label
        val back = R.string.ref_return_developed
        assertEquals(printColor, pixel())
        val long = button(show).fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals(res.getString(R.string.ref_show_input), long.label)
        button(show).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.mainClock.advanceTimeBy(1350)
        assertEquals(inputColor, pixel())
        assertEquals(res.getString(R.string.ref_state_input),button(back).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        button(back).performClick()
        assertEquals(printColor,pixel())
        assertTrue(pointerEvents.isEmpty()); assertFalse(split)
        button(show).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(900)
        assertEquals(inputColor, pixel())
        button(show).performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(printColor, pixel())
        assertEquals(listOf(true,false),pointerEvents)
        button(show).performClick().assertIsOn()
        button(show).performSemanticsAction(SemanticsActions.OnLongClick)
        button(R.string.ref_return_compare).performClick()
        button(show).assertIsOn()
    }

    @Test fun newSourceNewReferenceLossOfCapabilityOrLeavingForgetsThePinnedProof() {
        var source by mutableStateOf("A"); var pixels by mutableStateOf(Any())
        var allowed by mutableStateOf(true); var visible by mutableStateOf(true)
        lateinit var previous: ReferenceViewAccess
        var current: ReferenceViewAccess? = null
        compose.setContent { if (visible) {
            val access = rememberReferenceViewAccess(source, pixels, allowed, false)
            SideEffect { current = access }
        } }
        fun active() = compose.runOnIdle { current!! }
        previous = active(); previous.toggle(); assertTrue(previous.showing)
        compose.runOnIdle { source = "B" }; assertFalse(active().showing)
        previous.toggle(); previous.toggle(); assertFalse(active().showing)
        active().toggle(); compose.runOnIdle { pixels = Any() }; assertFalse(active().showing)
        active().toggle(); compose.runOnIdle { allowed = false }
        active().toggle(); assertFalse(active().showing)
        compose.runOnIdle { allowed = true }; assertFalse(active().showing); active().toggle()
        compose.runOnIdle { visible = false }; compose.waitForIdle()
        compose.runOnIdle { visible = true }; assertFalse(active().showing)
    }
}
