// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h640dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawReferenceBrightnessButtonUiTest {
    @get:Rule(order=0) val activity = ComposeHostActivityRule()
    @get:Rule(order=1) val compose = createComposeRule()

    @Test fun actualButtonWrapsAtLargeTextAndCancellationStaysAvailable() {
        val app=RuntimeEnvironment.getApplication()
        var busy by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var taps=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),
                    LocalSpReduceMotion provides true) {
                    Box(Modifier.width(290.dp).testTag("reference-fit")) {
                        RawReferenceBrightnessButton(busy,enabled) { taps++;busy=!busy }
                    }
                }
            }
        }
        val match=app.getString(R.string.raw_reference_match)
        val cancel=app.getString(R.string.raw_reference_cancel)
        fun verifyText(value:String) {
            val result=mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(value,useUnmergedTree=true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(result)}
            val layout=result.single()
            assertFalse(layout.didOverflowHeight)
            for(i in value.indices) {
                val box=layout.getBoundingBox(i)
                assertTrue("visible glyph $i: $box size=${layout.size}", box.left>=-.5f&&
                    box.right<=layout.size.width+.5f&&box.top>=-.5f&&box.bottom<=layout.size.height+.5f)
            }
        }
        fun capture(label:String) {
            if(System.getenv("ARGENTROOM_DESK_PROOFS")!="1")return
            val dir=File("build/reports/desk-proofs").apply{mkdirs()}
            val bitmap=compose.onNodeWithTag("reference-fit").captureToImage().asAndroidBitmap()
            dir.resolve("raw-reference-$label-320dp-2x.png").outputStream().use{
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        verifyText(match);capture("match")
        compose.onNodeWithText(match).assertIsEnabled().performClick()
        compose.runOnIdle { enabled=false }
        verifyText(cancel);capture("cancel")
        compose.onNodeWithText(cancel).assertIsEnabled().performClick()
        compose.onNodeWithText(match).assertIsNotEnabled()
        assertEquals(2,taps)
    }
}
