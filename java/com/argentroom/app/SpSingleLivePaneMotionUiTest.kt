// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.EditorWorkspace
import com.argentroom.app.editor.LocalEditorWorkspace
import com.argentroom.app.look.ParamsState
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpSingleLivePaneMotionUiTest{
    @get:Rule(order=0) val activity=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun bind(){SpText.bind(app.resources)}
    private fun frame(name:String){
        if(System.getenv("ARGENTROOM_PANE_MOTION_PROOFS")!="1")return
        val file=File("build/reports/pane-motion").apply{mkdirs()}.resolve(name+".png")
        file.outputStream().use{assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it))}
    }
    private fun action(stage:SpStage)=compose.onNodeWithContentDescription(app.getString(stage.titleRes))

    @Test fun actualEditorStageRailAndOnlyOneLiveProcessControlsDuringFrameSequence(){
        val fixture="docs/images/camera-samples/sunset-platform.webp"
        val image=BitmapFactory.decodeFile(if(File(fixture).exists())fixture else "../$fixture")!!
        val keys=SpUiKeys()
        val host=object:SpEditorHost{
            override val state=ParamsState()
            override val isRaw=false
            override val enabled=true
            override val imageAspect=1.5f
            override val filmId get()=state.filmProfile
            override val printId get()=state.printProfile
            override val scanFilm get()=state.scanFilm
            override fun setFilm(stock:SpStock){}
            override fun setPaper(stock:SpStock?){}
            override fun interaction(active:Boolean){}
            @Composable override fun ColumnScope.cropControls(){}
        }
        val mounted=mutableSetOf<SpStage>()
        var stage by mutableStateOf<SpStage?>(SpStage.CAMERA)
        var reducing by mutableStateOf(false)
        val progress=MutableStateFlow(0f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,1f),
                    LocalSpReduceMotion provides reducing,LocalEditorWorkspace provides EditorWorkspace(false,true){}){
                    SpPhoneEditorBody(stage=stage,onStage={stage=it},onClosePanel={stage=null},onResetStage={},
                        tabsEnabled=true,chromeHidden=false,backEnabled=true,reduceMotion=reducing,reduceTransparency=false,
                        materialsOpenForPaper=null,materialOrigin=null,onMaterialsDone={},toolsOpen=false,toolsTitle="",
                        toolsBack=null,onToolsClose={},onBack={},exportVisible=true,exportEnabled=true,onExport={},
                        menuItems={emptyList()},quickActions=SpQuickActions(true,false,true,false,{},{},null,{},{ }),
                        slots=SpPhoneSlots(
                            canvas={Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)},
                            status={SpExportStatus("ARG_0234.DNG","4080 × 3060",spS(R.string.sp_state_preview),false,progress)},
                            empty=null,materialList={},toolsContent={},
                            panelContent={st->
                                DisposableEffect(st){mounted.add(st);onDispose{mounted.remove(st)}}
                                SpProcessControls(st,host,keys)
                            }
                        ))
                }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread{assertEquals(setOf(SpStage.CAMERA),mounted)}
        val heading=SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val oldTitle=heading.and(hasText(app.getString(SpStage.CAMERA.titleRes)))
        val newTitle=heading.and(hasText(app.getString(SpStage.FILM.titleRes)))
        compose.onAllNodes(oldTitle,useUnmergedTree=true).assertCountEquals(1)
        frame("editor-before")
        compose.mainClock.autoAdvance=false
        try{
            action(SpStage.FILM).performClick()
            var elapsed=0L
            for(t in listOf(16L,64L,112L,224L,384L)){
                compose.mainClock.advanceTimeBy(t-elapsed);elapsed=t
                compose.runOnUiThread{assertEquals("exactly one stage active at time $t",setOf(SpStage.FILM),mounted)}
                action(SpStage.FILM).assertIsSelected()
                compose.onAllNodes(oldTitle,useUnmergedTree=true).assertCountEquals(0)
                compose.onAllNodes(newTitle,useUnmergedTree=true).assertCountEquals(1)
                frame("editor-film-%03d".format(t))
            }
            // Switch again before its next animation settles; there must be
            // no retired panel's gestures or semantics left behind.
            action(SpStage.OUTPUT).performClick()
            compose.mainClock.advanceTimeBy(48)
            compose.runOnUiThread{assertEquals(setOf(SpStage.OUTPUT),mounted)}
            action(SpStage.CAMERA).performClick()
            compose.mainClock.advanceTimeBy(32)
            compose.runOnUiThread{assertEquals(setOf(SpStage.CAMERA),mounted);reducing=true;Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeBy(32)
            compose.runOnUiThread{assertEquals(setOf(SpStage.CAMERA),mounted)}
            action(SpStage.CAMERA).assertIsSelected()
        }finally{compose.mainClock.autoAdvance=true;compose.waitForIdle()}
    }

    @Test
    @Config(qualifiers="ar-rSA-w320dp-h600dp-port-mdpi")
    fun rtlAndDoubleTextTargetIsImmediatelyActionableAndReducedMotionNeverReplays(){
        assertEquals(-1,spPaneDirection(0,2,true))
        assertEquals(1,spPaneDirection(2,0,true))
        assertEquals(0,spPaneDirection(-1,2,false))
        assertEquals(SpPaneFrame(1f,0f),spPaneFrame(.2f,-1,14f,true))
        assertEquals(SpPaneFrame(.76f,-14f),spPaneFrame(0f,-1,14f,false))
        var target by mutableIntStateOf(0)
        var reduce by mutableStateOf(false)
        var hits=0
        val mounted=mutableSetOf<Int>()
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalLayoutDirection provides LayoutDirection.Rtl){
                    Column(Modifier.fillMaxSize()){
                        SpSingleLivePane(target,target,reduce,Modifier.weight(1f).fillMaxWidth()){active->
                            DisposableEffect(active){mounted.add(active);onDispose{mounted.remove(active)}}
                            TextButton(onClick={hits++},modifier=Modifier.testTag("target.$active")){Text("Pane $active")}
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance=false
        try{
            compose.runOnUiThread{target=2;Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithTag("target.0").assertDoesNotExist()
            compose.onNodeWithTag("target.2").assertIsDisplayed().assertHasClickAction().performClick()
            compose.runOnUiThread{assertEquals(1,hits);assertEquals(setOf(2),mounted);reduce=true;Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeBy(32)
            compose.onNodeWithTag("target.2").assertIsDisplayed()
            compose.runOnUiThread{reduce=false;Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeBy(32)
            compose.runOnUiThread{assertEquals(setOf(2),mounted)}
            compose.onNodeWithTag("target.2").performClick()
            compose.runOnUiThread{assertEquals(2,hits)}
        }finally{compose.mainClock.autoAdvance=true}
    }

    /** This is a controller-level real running spring, not a fake duration.
     * Catch any old running geometry when the system changes to Reduce Motion. */
    @Test fun changingReduceMotionMidContainerMorphSettlesActualGeometry(){
        var reduced by mutableStateOf(false)
        lateinit var state:SpMorphState
        compose.setContent{
            val current=rememberSpMorphState(reduced)
            SideEffect{state=current}
            Box(Modifier.fillMaxSize())
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance=false
        try{
            compose.runOnUiThread{state.open();Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeBy(64)
            var intermediate=0f
            compose.runOnUiThread{
                intermediate=state.progress.value
                assertTrue("actual opening spring is moving: $intermediate",intermediate>0f&&intermediate<1f)
                reduced=true;Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeBy(32)
            compose.runOnUiThread{
                val actual=state.progress.value
                println("ACTUAL_CONTAINER_REDUCE before=$intermediate after=$actual fade=${state.fade.value} running=${state.progress.isRunning}")
                assertEquals("Reduce Motion must cancel old movement",1f,actual,.0001f)
                assertEquals(1f,state.fade.value,.0001f)
                assertFalse(state.progress.isRunning)
            }
        }finally{compose.mainClock.autoAdvance=true}
    }

    @Test fun reducedMotionKeepsActiveDragAndOnlyCurrentCloseMayComplete(){
        var reduced by mutableStateOf(false)
        var stale=0
        var current=0
        lateinit var state:SpMorphState
        compose.setContent{
            val actual=rememberSpMorphState(reduced)
            SideEffect{state=actual}
            Box(Modifier.fillMaxSize())
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance=false
        fun step(ms:Long=32L, action:()->Unit){
            compose.runOnUiThread{action();Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeBy(ms)
        }
        try{
            step(400){state.open()}
            step{state.track(.55f)}
            compose.runOnUiThread{
                assertEquals(.55f,state.gestureProgress,.0001f)
                assertEquals(.55f,state.progress.value,.0001f)
            }
            step{reduced=true}
            compose.runOnUiThread{
                assertEquals(1f,state.progress.value,.0001f)
                assertEquals(.55f,state.fade.value,.0001f)
                assertEquals(.55f,state.gestureProgress,.0001f)
                assertFalse(state.progress.isRunning)
            }
            step{state.track(.71f)}
            step{reduced=false}
            compose.runOnUiThread{
                assertEquals(1f,state.fade.value,.0001f)
                assertEquals(.71f,state.progress.value,.0001f)
                assertEquals(.71f,state.gestureProgress,.0001f)
            }
            step(400){state.release(0f){fail("Opening drag must not close")}}
            step(48){state.close{stale++}}
            step(48){state.open()}
            step(48){state.close{current++}}
            compose.runOnUiThread{
                assertTrue(state.progress.value in 0f..1f)
                assertTrue(state.progress.isRunning)
                assertEquals(0,stale);assertEquals(0,current)
            }
            step{reduced=true}
            compose.runOnUiThread{
                assertEquals(0f,state.progress.value,.0001f);assertEquals(0f,state.fade.value,.0001f)
                assertFalse(state.visible);assertFalse(state.progress.isRunning)
                assertEquals(0,stale);assertEquals(1,current)
            }
            step(400){reduced=false}
            compose.runOnUiThread{assertEquals(0,stale);assertEquals(1,current);assertFalse(state.visible)}
        }finally{compose.mainClock.autoAdvance=true}
    }
}
