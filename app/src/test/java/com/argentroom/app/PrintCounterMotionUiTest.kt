// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import com.argentroom.app.export.ExportReading
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.text.NumberFormat
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="en-rUS-w320dp-h700dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrintCounterMotionUiTest {
    @get:Rule(order=0) val host = ComposeHostActivityRule()
    @get:Rule(order=1) val compose = createComposeRule()

    private fun snapshot(name: String): Bitmap {
        val b = compose.onNodeWithTag("counter-parent").captureToImage().asAndroidBitmap()
        val copy = b.copy(Bitmap.Config.ARGB_8888,false)
        File("build/reports/counter-proof",name + ".png").also { it.parentFile!!.mkdirs() }
            .outputStream().use { assertTrue(copy.compress(Bitmap.CompressFormat.PNG,100,it)) }
        return copy
    }
    private fun same(a: Bitmap,b: Bitmap,x0: Int = 0): Boolean {
        if (a.width!=b.width || a.height!=b.height) return false
        for (x in x0 until a.width) for(y in 0 until a.height) if(a.getPixel(x,y)!=b.getPixel(x,y)) return false
        return true
    }

    @Test fun numberChangeLeavesAffixAtSamePixelsAndLatestValueWinsWithoutMoreFrames() {
        var v by mutableStateOf(9)
        var reduce by mutableStateOf(false)
        val nf=NumberFormat.getPercentInstance(Locale.US)
        compose.setContent {
            MaterialTheme { Box(Modifier.testTag("counter-parent").background(Color.Black)) {
                ExportReading(nf.format(v/100.0),nf,
                    MaterialTheme.typography.titleMedium.copy(fontFamily=FontFamily.Monospace,fontFeatureSettings="tnum"),
                    Color.White,reduce=reduce)
            }}
        }
        val low=snapshot("01-nine")
        compose.mainClock.autoAdvance=false
        compose.runOnUiThread { v=10 }
        compose.mainClock.advanceTimeBy(64)
        val between=snapshot("02-nine-to-ten")
        compose.mainClock.advanceTimeBy(400)
        val ten=snapshot("03-ten")
        val x=low.width*2/3+1
        assertTrue("The actual percent ink remains stationary across a digit boundary",same(low,ten,x))
        assertTrue("The percent ink must stay fixed during the sweep",same(low,between,x))
        assertTrue((x until low.width).any { col -> (0 until low.height).any { y ->
            android.graphics.Color.red(low.getPixel(col,y))>150
        } })
        assertFalse("A new value is actually shown",same(low,ten))
        assertFalse("At 64ms there must be a real optical transition",same(between,ten))
        // Recompose the new reported value then draw it at a real vsync. The native
        // accessibility tree is published only after the Android view draw traversal.
        compose.runOnIdle { v=19 }; compose.mainClock.advanceTimeBy(32); snapshot("03a-nineteen")
        compose.runOnIdle { v=86 }; compose.mainClock.advanceTimeBy(32); snapshot("03b-retarget-86")
        compose.onNodeWithText("86%").assertExists("Current semantics after rapid reports: "+compose.onRoot().printToString())
        compose.runOnIdle { reduce=true }; compose.mainClock.advanceTimeBy(32)
        val snapped=snapshot("04-reduced-86")
        compose.mainClock.advanceTimeBy(600)
        assertTrue("Reduced motion cannot finish an old animation",same(snapped,snapshot("05-reduced-86-settled")))
        compose.onNodeWithText("86%").assertExists()
    }
    @Test fun rtlPercentIsOneAccessibleReadingAndKeepsItsBoundsAtLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        val nf=NumberFormat.getPercentInstance(Locale.forLanguageTag("ar-EG"))
        var v by mutableStateOf(9)
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme { Box(Modifier.testTag("counter-parent").background(Color.Black)) {
                    ExportReading(nf.format(v/100.0),nf,MaterialTheme.typography.headlineLarge,
                        Color.White,reduce=true)
                } }
            }
        }
        compose.onNodeWithText(nf.format(.09)).assertExists()
        val nine=snapshot("06-ar-nine")
        compose.runOnIdle { v=22 }
        compose.onNodeWithText(nf.format(.22)).assertExists()
        val two=snapshot("07-ar-twenty-two")
        assertEquals(nine.width,two.width); assertEquals(nine.height,two.height); assertFalse(same(nine,two))
    }
}
