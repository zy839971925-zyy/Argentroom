package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.library.*
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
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
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryCompactFilterUiTest {
    @get:Rule(order=0) val hostActivity=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private var query by mutableStateOf(LibraryQuery(sort=LibrarySort.NAME,descending=false))
    private fun start(fontScale:Float,reduceMotion:Boolean=true) {
        // The actual popup is a separate window; set the system scale as
        // well as the parent CompositionLocal so its labels are truly large.
        RuntimeEnvironment.setFontScale(fontScale)
        assertEquals(fontScale,RuntimeEnvironment.getFontScale())
        compose.setContent {
            val density=LocalDensity.current.density
            SpektraTheme(dark=true,dynamicColor=false,studioStyle=StudioStyle.MATERIAL){
                CompositionLocalProvider(LocalDensity provides Density(density,fontScale),
                    LocalSpReduceMotion provides reduceMotion){
                    Box(Modifier.fillMaxSize()){
                        LibraryFindBar(query,{query=it},visibleCount=7,onOpenArchive={})
                    }
                }
            }
        }
        compose.waitForIdle()
    }
    private fun label(id:Int)=app.getString(id)
    private fun menu()=compose.onNodeWithTag("ar_library_filter_menu")
    private fun openMenu(){
        menu().assertIsDisplayed().assertHasClickAction().performClick()
        compose.waitForIdle()
    }
    private fun expect(value:LibraryFilter?){
        compose.runOnIdle{
            assertEquals(value,query.filter)
            assertEquals(LibrarySort.NAME,query.sort)
            assertFalse(query.descending)
            assertEquals("",query.text)
        }
    }
    @Test fun fiveFiltersRemainReachableAndCurrentChoiceIsVisibleAtDoubleType(){
        start(2f)
        assertTrue(libraryNeedsCompactFilter(296f,2f))
        menu().assertIsDisplayed()
        assertTrue(menu().fetchSemanticsNode().touchBoundsInRoot.height>=with(compose.density){48.dp.toPx()})
        compose.onNodeWithText("${label(R.string.library_filter_title)} · ${label(R.string.library_filter_all)}").assertIsDisplayed()
        openMenu()
        val choices=listOf(R.string.library_filter_all,R.string.library_filter_edited,R.string.library_filter_photo,
            R.string.library_filter_raw,R.string.library_filter_not_edited)
        choices.forEach{compose.onNodeWithText(label(it)).assertIsDisplayed().assertHasClickAction()}
        compose.onNodeWithText(label(R.string.library_filter_all)).assertIsSelected()
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val file=File("build/reports/desk-proofs/gallery-compact-filter-menu-2x.png")
            file.parentFile!!.mkdirs()
            // Popup is its own native root, so capture the real menu rather than a mock.
            compose.onNode(isPopup()).captureToImage().asAndroidBitmap().also{bitmap->
                file.outputStream().use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
            }
        }
        compose.onNodeWithText(label(R.string.library_filter_raw)).performClick()
        expect(LibraryFilter.RAW)
        compose.onNodeWithText("${label(R.string.library_filter_title)} · ${label(R.string.library_filter_raw)}").assertIsDisplayed()
        openMenu()
        compose.onNodeWithText(label(R.string.library_filter_raw)).assertIsSelected().performClick()
        expect(null)
        listOf(LibraryFilter.EDITED to R.string.library_filter_edited,LibraryFilter.PHOTO to R.string.library_filter_photo,
            LibraryFilter.NOT_EDITED to R.string.library_filter_not_edited).forEach{(value,id)->
            openMenu()
            compose.onNodeWithText(label(id)).performClick()
            expect(value)
        }
        openMenu()
        compose.onNodeWithText(label(R.string.library_filter_all)).performClick()
        expect(null)
        compose.onNode(isPopup()).assertDoesNotExist()
    }
    @Test fun ordinaryMotionStillClosesTheSingleLargeFilterMenuAfterChoosing(){
        start(2f,reduceMotion=false)
        openMenu()
        compose.onNodeWithText(label(R.string.library_filter_raw)).assertIsDisplayed().performClick()
        expect(LibraryFilter.RAW)
        compose.onNode(isPopup()).assertDoesNotExist()
        openMenu()
        compose.onNodeWithText(label(R.string.library_filter_raw)).assertIsSelected().performClick()
        expect(null)
        compose.onNode(isPopup()).assertDoesNotExist()
    }
    @Test @Config(qualifiers="en-rUS-w390dp-h700dp-port-mdpi")
    fun ordinaryTextRetainsTheDirectChipRail(){
        start(1f)
        assertFalse(libraryNeedsCompactFilter(366f,1f))
        menu().assertDoesNotExist()
        compose.onNodeWithTag("ar_library_filters",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.library_filter_edited)).assertIsDisplayed().performClick()
        expect(LibraryFilter.EDITED)
    }
}
