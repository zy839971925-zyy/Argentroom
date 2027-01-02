// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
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
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h640dp-port-mdpi")
class GallerySelectionContinuityUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val rows=List(120){i->
        LibraryEntry("content://test/gallery/$i","roll-%03d.jpg".format(i),"image/jpeg",1000L,1L)
    }
    private val picked=mutableStateOf(emptySet<String>())
    private val reduced=mutableStateOf(false)
    private val opened=mutableListOf<String>()
    private val rangeTargets=mutableListOf<String>()
    private lateinit var scroll:LazyListState
    private fun mount(reduce:Boolean=false) {
        SpText.bind(RuntimeEnvironment.getApplication().resources)
        reduced.value=reduce
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalSpReduceMotion provides reduced.value,
                    LocalDensity provides Density(1f,2f)) {
                    scroll=rememberLazyListState()
                    val viewport=remember(scroll){LibraryGridViewport(scroll)}
                    LibraryGrid(rows,LibraryQuery(sort=LibrarySort.NAME,view=LibraryView.SQUARE),
                        emptyMap(),null,picked.value,
                        onOpen={opened+=it.toString()},
                        onToggleSelected={uri->
                            picked.value=if(uri in picked.value)picked.value-uri else picked.value+uri
                        },
                        onSelectRange={anchor,to,base->rangeTargets+=to;picked.value=selectionRange(rows,anchor,to,base)},
                        viewport=viewport)
                }
            }
        }
        compose.onNodeWithContentDescription(rows[0].name).assertIsDisplayed()
    }
    private fun proof(label:String) {
        if(System.getenv("ARGENTROOM_DESK_PROOFS")!="1")return
        val dir=File("build/reports/desk-proofs").apply{mkdirs()}
        val bitmap=compose.onNodeWithTag("ar_library_grid").captureToImage().asAndroidBitmap()
        dir.resolve("gallery-spring-$label.png").outputStream().use{
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
    private fun frameWidth():Float = compose.onNode(hasTestTag("ar_library_cell_frame")
        .and(hasAnyAncestor(hasContentDescription(rows[0].name))),useUnmergedTree=true)
        .fetchSemanticsNode().boundsInRoot.width
    private fun first()=compose.onNodeWithContentDescription(rows[0].name)
    @Test fun firstSelectionAndLastDeselectionAreTheSameReversibleSpring() {
        mount()
        compose.mainClock.autoAdvance=false
        try {
            val full=frameWidth()
            val hit=first().fetchSemanticsNode().touchBoundsInRoot
            first().performSemanticsAction(SemanticsActions.OnLongClick)
            compose.runOnIdle { assertTrue(rows[0].documentUri in picked.value) }
            // Sample each applied frame, not an arbitrary absolute 64ms:
            // the control clock can deliver recomposition before its animation
            // coroutine's first frame on Robolectric. A snap still fails because
            // it can never produce a true intermediate width.
            val opening=mutableListOf<Float>()
            repeat(12) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                opening += frameWidth()
                if(opening.last()<full-.5f && opening.last()>full-19.5f &&
                    opening.count{it<full-.5f&&it>full-19.5f}==1) proof("first-selection-moving")
            }
            assertTrue("first selection must traverse intermediate geometry: $full $opening",
                opening.any{it<full-.5f&&it>full-19.5f})
            assertEquals(hit,first().fetchSemanticsNode().touchBoundsInRoot)
            compose.mainClock.advanceTimeBy(450)
            compose.waitForIdle()
            val settled=frameWidth()
            assertEquals(full-20f,settled,1.2f)
            proof("selected")
            first().performClick()
            compose.runOnIdle { assertTrue(picked.value.isEmpty()) }
            val returning=mutableListOf<Float>()
            repeat(12) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                returning+=frameWidth()
                if(returning.last()>settled+.5f&&returning.last()<full-.5f &&
                    returning.count{it>settled+.5f&&it<full-.5f}==1) proof("last-deselection-returning")
            }
            assertTrue("last deselection returns through intermediate geometry: $settled $returning $full",
                returning.any{it>settled+.5f&&it<full-.5f})
            assertEquals(hit,first().fetchSemanticsNode().touchBoundsInRoot)
            compose.mainClock.advanceTimeBy(450)
            compose.waitForIdle()
            assertEquals(full,frameWidth(),.5f)
            compose.runOnIdle { assertTrue(picked.value.isEmpty());assertTrue(opened.isEmpty()) }
        } finally { compose.mainClock.autoAdvance=true }
    }

    @Test fun reducedMotionSnapsAndLongPressEdgeDragActuallyScrollsThenStops() {
        mount(reduce=true)
        val full=frameWidth()
        compose.mainClock.autoAdvance=false
        try {
            val grid=compose.onNodeWithTag("ar_library_grid")
            val gp=grid.fetchSemanticsNode().boundsInRoot
            val origin=first().fetchSemanticsNode().boundsInRoot.center-gp.topLeft
            grid.performTouchInput { down(origin) }
            compose.mainClock.advanceTimeBy(750)
            compose.runOnIdle { assertTrue(rows[0].documentUri in picked.value) }
            assertEquals(full-20f,frameWidth(),1.2f)
            // Pointer event time is separate from the frame clock. Supply a
            // stationary sample after the hold, then several actual drag
            // samples over another visible frame and down to the edge.
            grid.performTouchInput { advanceEventTime(750);moveTo(origin) }
            compose.mainClock.advanceTimeByFrame()
            val second=compose.onNodeWithContentDescription(rows[2].name)
                .fetchSemanticsNode().boundsInRoot.center-gp.topLeft
            grid.performTouchInput { moveTo(origin+Offset(0f,30f));moveTo(second) }
            compose.mainClock.advanceTimeBy(64)
            compose.runOnIdle {
                assertTrue("the real range gesture must dispatch before edge work: $rangeTargets",rangeTargets.isNotEmpty())
                assertTrue(scroll.canScrollForward)
            }
            grid.performTouchInput { moveTo(Offset(origin.x,gp.height*.8f));moveTo(Offset(origin.x,gp.height-5f)) }
            repeat(8){compose.mainClock.advanceTimeBy(48);compose.waitForIdle()}
            val after=compose.runOnIdle { scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset }
            assertTrue("real LazyColumn scrolled: $after range=$rangeTargets",after.first>0||after.second>0)
            compose.runOnIdle { assertTrue(picked.value.size>1); assertTrue(opened.isEmpty()) }
            grid.performTouchInput { moveTo(Offset(origin.x,gp.height*.5f)) }
            compose.mainClock.advanceTimeBy(64)
            val middle=compose.runOnIdle { scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset }
            compose.mainClock.advanceTimeBy(400)
            assertEquals(middle,compose.runOnIdle{scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset})
            grid.performTouchInput { up() }
            compose.mainClock.advanceTimeBy(250)
            assertEquals(middle,compose.runOnIdle{scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset})
            compose.runOnIdle { assertTrue(opened.isEmpty()) }
            proof("edge-drag")
        } finally { compose.mainClock.autoAdvance=true }
    }

    @Test fun actualCutoutAwareWideBarClearsTwoNearbyHolesWithLargeText() {
        lateinit var band:CutoutBand
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalDensity provides Density(1f,2f)) {
                    band=remember{CutoutBand(0)}
                    CutoutAwareBarRow(Modifier.width(300.dp).heightIn(min=60.dp),band,
                        navigation={Box(Modifier.size(48.dp).testTag("start").background(MaterialTheme.colorScheme.primary))},
                        title={Text("显影",maxLines=1)},
                        actions={
                            Box(Modifier.size(48.dp).testTag("end-1").background(MaterialTheme.colorScheme.secondary))
                            Box(Modifier.size(48.dp).testTag("end-2").background(MaterialTheme.colorScheme.secondary))
                        })
                }
            }
        }
        val start=compose.onNodeWithTag("start")
        start.assertIsDisplayed()
        compose.runOnIdle {
            val p=band.barTopLeft
            band.rects=listOf(AndroidRect(p.x+10,p.y,p.x+24,p.y+48),
                AndroidRect(p.x+42,p.y,p.x+60,p.y+48))
        }
        compose.waitForIdle()
        val p=start.fetchSemanticsNode().boundsInRoot
        assertTrue("nav must step over both physical cutouts: $p",p.left>=60f)
        val one=compose.onNodeWithTag("end-1").fetchSemanticsNode().boundsInRoot
        val two=compose.onNodeWithTag("end-2").fetchSemanticsNode().boundsInRoot
        assertTrue(p.right<=one.left&&one.right<=two.left)
    }
}
