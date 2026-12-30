/* Argentroom — test actual local catalogue search and camera selection. GPL-3.0-or-later. */
package com.argentroom.app.camera

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.look.LcPreset
import com.argentroom.app.silverphase.SpCatalog
import com.argentroom.app.silverphase.SpStockSearch
import com.argentroom.app.silverphase.SpText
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
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h680dp-port-mdpi")
class CameraRollSearchUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private fun label(id:Int)=app.getString(id)
    private fun proof(name:String) {
        if(System.getenv("ARGENTROOM_STUDIO_PROOFS")!="1")return
        val image=compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/reports/studio").apply{mkdirs()}.resolve("$name.png")
            .outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }
    @Test fun searchHasRealMetadataAndLCIsNotAnEmulsion() {
        val films=SpCatalog.films(app)
        assertTrue(films.size>100)
        val index=indexCameraRolls(app,films)
        assertEquals(films.map{it.id},index.map{it.stock.id})
        val words=SpStockSearch.tokens("富士 反转片")
        val hits=index.filter{it.search.matches(words)}.map{it.stock.id}
        assertTrue("fujifilm_velvia_100" in hits)
        assertFalse("kodak_portra_400" in hits)
        assertTrue(matchesCameraLook(SpStockSearch.tokens("徕卡 仿色")))
        assertFalse(matchesCameraLook(SpStockSearch.tokens("800t")))
    }

    @Test fun systemBackReturnsToTheBrowsedRollAndPixelOffsetWithoutLoadingIt() {
        SpText.bind(app.resources)
        val films=SpCatalog.films(app)
        val loaded=films[2].id
        val browsed=films[31].id
        var outerBack=0
        var picks=0
        lateinit var activity:androidx.activity.ComponentActivity
        var reduce by mutableStateOf(false)
        compose.setContent {
            val owner=androidx.activity.compose.LocalActivity.current as androidx.activity.ComponentActivity
            androidx.compose.runtime.SideEffect { activity=owner }
            androidx.activity.compose.BackHandler { outerBack++ }
            SpektraTheme(dark=true,dynamicColor=false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.argentroom.app.silverphase.LocalSpReduceMotion provides reduce) {
                    Box(Modifier.fillMaxWidth().height(236.dp)) {
                        FilmStrip(films,loaded,onPick={picks++})
                    }
                }
            }
        }
        val list=compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(31)
        list.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(32f,0f) }
        val card=compose.onNodeWithTag("camera.roll.$browsed")
        val start=card.assertIsDisplayed().getUnclippedBoundsInRoot().left.value
        assertTrue("card should be partially scrolled, not aligned at the start: $start",start<0)
        proof("camera-roll-search-browsed")
        val open=compose.onNodeWithContentDescription(label(R.string.camera_roll_search_title))
        for(still in listOf(false,true)) {
            compose.runOnIdle {reduce=still}
            open.performClick()
            val query=compose.onNodeWithTag("camera.roll.query")
            query.assertIsDisplayed()
            card.assertDoesNotExist()
            // System back here means the keyboard isn't claimed by the IME.
            compose.runOnIdle {activity.onBackPressedDispatcher.onBackPressed()}
            query.assertDoesNotExist()
            assertEquals("Back must return to the same film and offset",start,
                card.assertIsDisplayed().getUnclippedBoundsInRoot().left.value,1f)
            compose.runOnIdle {assertEquals(0,picks);assertEquals(0,outerBack)}
        }
        proof("camera-roll-search-returned")
        compose.runOnIdle {activity.onBackPressedDispatcher.onBackPressed();assertEquals(1,outerBack)}
    }

    @Test fun cameraSearchOnlyLoadsTheChosenRollAndCancellationDoesNotChangeIt() {
        SpText.bind(app.resources)
        val films=SpCatalog.films(app)
        var selected by mutableStateOf("cinestill_800t")
        val picks=mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                Box(Modifier.fillMaxWidth().height(236.dp)) {
                    FilmStrip(films,selected,onLook={picks.add(LcPreset.CARD)},onPick={selected=it.id;picks.add(it.id)})
                }
            }
        }
        val search=compose.onNodeWithContentDescription(label(R.string.camera_roll_search_title))
        search.assertIsDisplayed().performClick()
        val query=compose.onNodeWithTag("camera.roll.query")
        query.performTextInput("富士 Velvia 100")
        val wanted=hasTestTag("camera.roll.fujifilm_velvia_100")
        compose.waitUntil(8_000) { compose.onAllNodes(wanted).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle{assertTrue(picks.isEmpty());assertEquals("cinestill_800t",selected)}
        val star=compose.onNodeWithTag("camera.roll.star.fujifilm_velvia_100")
        star.assertIsDisplayed().performClick().assertIsOn()
        compose.onNodeWithTag("camera.roll.filter.favorites").performClick().assertIsOn()
        val fullTitle=checkNotNull(films.find { it.id=="fujifilm_velvia_100" }).name
        val typeset=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(fullTitle,useUnmergedTree=true).performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(typeset) }
        assertTrue("The film model suffix must remain visible",typeset.single().let { !it.hasVisualOverflow && !it.isLineEllipsized(it.lineCount-1) })
        proof("camera-roll-search-favorite")
        // Return to search-all before continuing the original select/cancel journey.
        compose.onNodeWithTag("camera.roll.filter.favorites").performClick().assertIsOff()
        star.performClick().assertIsOff()
        proof("camera-roll-search")
        compose.onNodeWithContentDescription(label(R.string.editor_cancel)).performClick()
        compose.runOnIdle{assertTrue(picks.isEmpty())}
        search.performClick()
        query.performTextInput("Velvia 100")
        compose.waitUntil(8_000) { compose.onAllNodes(wanted).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(wanted).performClick()
        compose.runOnIdle{assertEquals(listOf("fujifilm_velvia_100"),picks);assertEquals("fujifilm_velvia_100",selected)}
        query.assertDoesNotExist()
        compose.onNode(wanted).assertIsDisplayed().assertIsSelected()
    }
}
