// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.argentroom.app.silverphase.*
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

/** Render the real desktop-style latitude instrument on a narrow phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorLatitudeGraphUiTest {
    @get:Rule(order=0) val activity=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    @Test fun tailFractionsAreReadableAtDoubleTypeAndEditingDoesNotPretendToBeMeasuring() {
        val app=RuntimeEnvironment.getApplication()
        SpText.bind(app.resources)
        val latitude=SpLatitude(DoubleArray(128).also{it[0]=.2;it[64]=.5;it[127]=.3},
            -16.0,16.0,-3.5,3.5,doubleArrayOf(-4.0,0.0,4.0),
            doubleArrayOf(.005,.2,.95),1.0,65536,0.5,true)
        var ui by mutableStateOf<SpLatitudeUi>(SpLatitudeUi.Ready(latitude,false))
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalDensity provides Density(1f,2f)) {
                    Box(Modifier.width(302.dp).testTag("latitude-graph")) { SpLatitudeSection(ui,{}) }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.sp_latitude_whole_scene)).assertIsDisplayed()
        val img=compose.onNodeWithTag("latitude-graph").captureToImage().asAndroidBitmap()
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val dir=File("build/reports/desk-proofs").apply{mkdirs()}
            dir.resolve("latitude-graph-320dp-2x.png").outputStream().use{
                assertTrue(img.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        for (p in listOf("20.0%","50.0%","30.0%")) {
            val results=mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(p,useUnmergedTree=true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(results)}
            val layout=results.single()
            assertFalse("latitude share $p: ${layout.size}, paragraph ${layout.multiParagraph.width}x${layout.multiParagraph.height}, h=${layout.didOverflowHeight}, w=${layout.didOverflowWidth}; ${layout.layoutInput.constraints}",layout.hasVisualOverflow)
        }
        compose.runOnIdle { ui=SpLatitudeUi.Ready(latitude,false,pausedByEdit=true) }
        compose.onNodeWithText(app.getString(R.string.sp_latitude_paused)).assertIsDisplayed()
        compose.runOnIdle { ui=SpLatitudeUi.Ready(latitude,true) }
        compose.onNodeWithText(app.getString(R.string.sp_latitude_refreshing)).assertIsDisplayed()
    }
}
