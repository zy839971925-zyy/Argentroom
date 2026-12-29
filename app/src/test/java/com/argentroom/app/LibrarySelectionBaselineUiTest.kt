// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.library.LibrarySelectionBar
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-port-mdpi")
class LibrarySelectionBaselineUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun compactChinese()=capture("zh390",1f)
    @Test @Config(qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
    fun compactLargeEnglish()=capture("en320-2x",2f)
    @Test @Config(qualifiers="en-rUS-w760dp-h640dp-land-mdpi")
    fun tablet()=capture("en760",1f)

    private fun capture(name:String,font:Float) {
        RuntimeEnvironment.setFontScale(font)
        val ctx=RuntimeEnvironment.getApplication()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    // Actual production selection dock, isolated over the existing
                    // app's real teaching photo; not an actual MediaStore listing.
                    Box(Modifier.fillMaxSize()) {
                        Image(painterResource(R.drawable.guide_harbour),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                        LibrarySelectionBar(true,{}, {}, {}, {}, {}, {},
                            Modifier.align(Alignment.BottomCenter).padding(bottom=20.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        listOf(R.string.library_paste_edit,R.string.album_add_to,R.string.tool_export_action,
            R.string.library_share,R.string.library_delete,R.string.library_select_all).forEach { id ->
            val label=ctx.getString(id)
            val displayed=compose.onNodeWithText(label).isDisplayed()
            println("selection-baseline:$name:$label:$displayed")
        }
        val b=compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/reports/selection-proof",name+".png").also { it.parentFile!!.mkdirs() }
            .outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }
}
