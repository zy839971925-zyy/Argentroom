// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.SimPart
import com.argentroom.app.editor.SimulationSection
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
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
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h640dp-port-mdpi",application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrintMidgrayReferenceUiTest{
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    @Test fun legacyModeIsVisibleAndCanBeExplicitlySwitchedBothWaysAt2xText(){
        val old=Presets.encode(ParamsState()).apply{
            getJSONObject("print").remove("midgrayReferenceModelVersion")
        }
        val s=ParamsState().also{Presets.decode(old,it);it.scanFilm=false;it.digitalIntermediate=false}
        val ctx=RuntimeEnvironment.getApplication()
        val label=ctx.getString(R.string.editor_print_reference_film_gamma)
        val legacy=ctx.getString(R.string.editor_print_reference_legacy)
        compose.setContent{
            MaterialTheme{
                CompositionLocalProvider(LocalDensity provides Density(1f,2f)){
                    Column(Modifier.size(320.dp,640.dp).verticalScroll(rememberScrollState())){
                        SimulationSection(s,emptyList(),emptyList(),{},{},{},{},{},part=SimPart.PRINT_EXPOSURE)
                    }
                }
            }
        }
        // The label is merged into one toggleable TalkBack row.
        val row=compose.onNodeWithText(label)
        row.performScrollTo().assertIsDisplayed().assertIsOff()
        compose.onNodeWithText(legacy).performScrollTo().assertIsDisplayed()
        screenshot("legacy")
        row.performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,s.toParams().printRender.midgrayReferenceModelVersion)}
        row.assertIsOn()
        compose.onNodeWithText(legacy).assertDoesNotExist()
        screenshot("corrected")
        row.performClick()
        compose.runOnIdle{assertEquals(0,s.toParams().printRender.midgrayReferenceModelVersion)}
        row.assertIsOff()
    }
    private fun screenshot(name:String){
        if(System.getenv("ARGENTROOM_PRINT_REFERENCE_UI_PROOFS")!="1")return
        val dir=File("build/reports/print-reference-ui").also{it.mkdirs()}
        val image=compose.onRoot().captureToImage().asAndroidBitmap()
        dir.resolve("reference-$name.png").outputStream().use{
            image.compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
