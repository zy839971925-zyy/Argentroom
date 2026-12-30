// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.library.*
import com.argentroom.app.settings.StudioStyle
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-port-mdpi")
class LibrarySelectionDockUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val labels=listOf(R.string.tool_export_action,R.string.library_share,R.string.library_select_all,
        R.string.album_add_to,R.string.library_paste_edit,R.string.library_delete)
    private fun text(id:Int)=RuntimeEnvironment.getApplication().getString(id)
    @Test fun compactChinese()=capture("zh390",1f,false)
    @Test @Config(qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
    fun compactLargeEnglish()=capture("en320-2x",2f,true)
    @Test @Config(qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
    fun compactLargeEnglishNormalMotion()=capture("en320-2x-motion",2f,true,reduce=false)
    @Test @Config(qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
    fun glassKeepsTheSameActionsWithReducedMotion()=capture("en320-2x-glass",2f,true,glass=true)
    @Test @Config(qualifiers="en-rUS-w760dp-h640dp-land-mdpi")
    fun tablet()=capture("en760",1f,false,allDirect=true)
    @Test fun glyphsArriveInReadingOrderAndFinishWithin240ms() {
        for (slot in 0..6) {
            assertEquals(0f, dockGlyphPhase(0f, slot), 0f)
            assertEquals(1f, dockGlyphPhase(240f, slot), 0f)
            for (ms in 1..240) {
                val p = dockGlyphPhase(ms.toFloat(), slot)
                assertTrue(p in 0f..1f)
                assertTrue(p >= dockGlyphPhase(ms - 1f, slot))
                assertTrue(p >= dockGlyphPhase(ms.toFloat(), slot + 1))
            }
        }
        assertTrue(dockGlyphPhase(40f, 0) > dockGlyphPhase(40f, 4))
    }

    @Test fun exactWidthPartitionKeepsAnExplicitRouteForEveryAction(){
        assertEquals(6,libraryDockDirectCount(List(6){56},64,336))
        assertEquals(4,libraryDockDirectCount(List(6){56},64,335))
        assertEquals(2,libraryDockDirectCount(listOf(82,73,110,121,130,68),65,260))
        assertEquals(0,libraryDockDirectCount(listOf(100,80),65,70))
    }

    private fun save(name:String,node:SemanticsNodeInteraction=compose.onRoot()){
        val b=node.captureToImage().asAndroidBitmap()
        File("build/reports/selection-proof",name+".png").also { it.parentFile!!.mkdirs() }
            .outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }
    private fun capture(name:String,font:Float,expectMore:Boolean,allDirect:Boolean=false,reduce:Boolean=true,glass:Boolean=false) {
        RuntimeEnvironment.setFontScale(font)
        var enabled by mutableStateOf(false)
        var measured by mutableStateOf(0.dp)
        var bottom=0.dp
        val invoked=mutableListOf<Int>()
        fun record(id:Int):()->Unit={invoked += id}
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false,studioStyle=if(glass)StudioStyle.GLASS else StudioStyle.MATERIAL) {
                CompositionLocalProvider(LocalSpReduceMotion provides reduce,
                    LocalLibrarySelectionDockHeight provides measured.takeIf{it>0.dp}) {
                    val density=LocalDensity.current
                    val b=libraryGridBottomPadding()
                    SideEffect { bottom=b }
                    Box(Modifier.fillMaxSize()) {
                        // Real production dock over the app's existing teaching photograph.
                        // Isolated native screenshot; not a physical MediaStore or tablet.
                        Image(painterResource(R.drawable.guide_harbour),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                        LibrarySelectionBar(enabled,record(R.string.library_paste_edit),record(R.string.library_share),
                            record(R.string.library_select_all),record(R.string.album_add_to),
                            record(R.string.tool_export_action),record(R.string.library_delete),
                            Modifier.align(Alignment.BottomCenter).onSizeChanged{measured=with(density){it.height.toDp()}}
                                .padding(bottom=20.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(measured>0.dp)
        assertEquals(measured+12.dp,bottom)
        val more=compose.onNodeWithTag("ar_library_selection_more")
        val hasMore=more.isDisplayed()
        if(expectMore) assertTrue(hasMore)
        if(allDirect) assertFalse(hasMore)
        // High-frequency actions remain discoverable on the real narrow layout.
        compose.onNodeWithText(text(R.string.tool_export_action)).assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText(text(R.string.library_share)).assertIsDisplayed().assertIsEnabled()
        save(name)
        val dock=compose.onNodeWithTag("ar_library_selection_dock")
        val frozen=dock.getUnclippedBoundsInRoot()
        fun reveal(id:Int):SemanticsNodeInteraction {
            val item=compose.onNodeWithText(text(id))
            if(!item.isDisplayed()) {
                more.assertIsDisplayed().performClick()
                compose.waitForIdle()
            }
            item.assertIsDisplayed()
            val touch = item.fetchSemanticsNode().touchBoundsInRoot
            val minimum = with(compose.density){48.dp.toPx()}
            assertTrue("At least a 48dp hit target for "+text(id),touch.height+1 >= minimum && touch.width+1 >= minimum)
            return item
        }
        // Disabled function cannot fire and doesn't move any controls.
        reveal(R.string.library_paste_edit).assertIsNotEnabled()
        if(hasMore) {
            val popup=compose.onAllNodes(isPopup()).fetchSemanticsNodes()
            if(popup.isNotEmpty()) {
                save(name+"-menu",compose.onNode(isPopup()))
                // Delete is last and therefore in the same overflow, if
                // the preceding disabled Paste is there. This calls a test
                // counter, never a photo delete.
                compose.onNodeWithText(text(R.string.library_delete)).performClick()

            }
        }
        compose.runOnIdle { enabled=true; invoked.clear() }
        compose.waitForIdle()
        assertEquals(frozen,dock.getUnclippedBoundsInRoot())
        // Every original command is accessible via one direct action or the
        // explicit More menu. No off-screen swipes required, each invoked once.
        for(id in labels){
            reveal(id).assertIsEnabled().performClick()
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(labels,invoked) }
    }
}
