// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.*
import com.argentroom.app.look.ParamsState
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.flow.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
/** Real Android Native Graphics layout and interaction proof, with a repository sample.
 * Fixed progress is UI-only; not an actual render-time or photo-quality assertion. */
class WorkbenchNativeProofUiTest {
 @get:Rule(order=0) val host=ComposeHostActivityRule()
 @get:Rule(order=1) val compose=createComposeRule()
 private val source=object:SpEditorHost {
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
 @Test fun normal()=render("normal",1f,false)
 @Test fun directSourceInfoSharesTheActualWorkbenchWithoutMovingExportOrPhoto()=
    render("source-info",1f,true,verifyInfo=true)
 @Test @Config(qualifiers="en-rUS-w320dp-h600dp-port-mdpi") fun large()=render("large",2f,true)
 @Test @Config(qualifiers="en-rUS-w600dp-h840dp-port-mdpi") fun medium()=render("medium",1f,true)
 private fun render(prefix:String,scale:Float,simple:Boolean,verifyInfo:Boolean=false) {
  val fixture="docs/images/camera-samples/sunset-platform.webp"
  val img=BitmapFactory.decodeFile(if(File(fixture).exists()) fixture else "../$fixture")!!
  val keys=SpUiKeys()
  val progress=MutableStateFlow(.73f)
  var active by mutableStateOf(false)
  var hidden by mutableStateOf(false)
  var held by mutableStateOf(false)
  var infoClicks=0
  var stage by mutableStateOf<SpStage?>(SpStage.CAMERA)
  val desk=EditorWorkspace(simple,true){}
  compose.setContent {
   SpektraTheme(dark=true,dynamicColor=false) {
    CompositionLocalProvider(LocalDensity provides Density(1f,scale), LocalEditorWorkspace provides desk) {
     SpPhoneEditorBody(stage=stage,onStage={stage=it},onClosePanel={stage=null},onResetStage={},
       tabsEnabled=true,chromeHidden=hidden,backEnabled=true,reduceMotion=true,reduceTransparency=false,
       materialsOpenForPaper=null,materialOrigin=null,onMaterialsDone={},toolsOpen=false,toolsTitle="Tools",
       toolsBack=null,onToolsClose={},onBack={},exportVisible=true,exportEnabled=!active,onExport={},
       menuItems={ emptyList() },quickActions=SpQuickActions(true,false,true,false,{},{},null,{},{ }),
       slots=SpPhoneSlots(empty=null,materialList={},panelContent={SpProcessControls(it,source,keys)},toolsContent={},
        status={SpExportStatus("ARG_0234.DNG","4080 × 3060",spS(if(held) R.string.sp_state_original else R.string.sp_state_preview),active,progress,comparing=held,
            onPhotoInfo=if(verifyInfo){{infoClicks++}}else null)},
        canvas={
         PreviewRegion(zoomRequests=emptyFlow(),preview=img,placeholder=null,before=img,busy=false,peekOriginal=held,onPhonePeek={held=it},
          decoding=false,exporting=active,renderErr=null,compareMode=false,showHistogram=false,showClipping=false,
          gpuEnabled=false,gpuProxy=null,gpuLut=null,gpuGain=1f,onPointPicked={_,_->},onOpenMagnifier={},
          renderKey=0,roiOverlay=null,onRoiSettled={},onRoiCleared={})
        }))
    }
   }
  }
  fun save(s:String) {
   compose.waitForIdle()
   if(System.getenv("ARGENTROOM_DESK_PROOFS")!="1")return
   val b=compose.onRoot().captureToImage().asAndroidBitmap()
   val path=File("build/reports/desk-proofs")
   path.mkdirs()
   File(path,"editor-workbench-$prefix-$s.png").outputStream().use {b.compress(Bitmap.CompressFormat.PNG,100,it)}
  }
  save("panel")
  if(verifyInfo){
   val info=compose.onNodeWithTag("ar_phone_photo_info").assertIsDisplayed().assertHasClickAction()
   val mode=compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.desk_simple),useUnmergedTree=true)
      .assertIsDisplayed()
   Assert.assertFalse(info.fetchSemanticsNode().touchBoundsInRoot.overlaps(mode.fetchSemanticsNode().boundsInRoot))
   Assert.assertTrue(info.fetchSemanticsNode().touchBoundsInRoot.height>=with(compose.density){48.dp.toPx()}-.5f)
   info.performClick()
   compose.runOnIdle{Assert.assertEquals(1,infoClicks);stage=null}
   compose.waitForIdle()
   val bottom=info.fetchSemanticsNode().boundsInRoot.bottom
   compose.runOnIdle{active=true}
   compose.waitForIdle()
   Assert.assertEquals(bottom,info.fetchSemanticsNode().boundsInRoot.bottom,.5f)
   compose.runOnIdle{active=false}
   compose.waitForIdle()
   Assert.assertEquals(bottom,info.fetchSemanticsNode().boundsInRoot.bottom,.5f)
   save("direct-info")
  }
  compose.runOnIdle {stage=null;active=true}
  save("export")
  val exporting=RuntimeEnvironment.getApplication().getString(R.string.editor_exporting)
  compose.onNodeWithText("73%",substring=true).assertIsDisplayed()
  compose.onNodeWithContentDescription(exporting).assertDoesNotExist()
  compose.runOnIdle {hidden=true}
  compose.onNodeWithContentDescription(exporting).assertIsDisplayed()
  compose.runOnIdle {active=false}
  save("immersive")
  compose.runOnIdle {hidden=false}
  compose.waitForIdle()
  compose.onRoot().performTouchInput { down(center) }
  compose.mainClock.advanceTimeBy(320)
  compose.runOnIdle {Assert.assertTrue(held)}
  save("hold")
  compose.onRoot().performTouchInput {advanceEventTime(320);up()}
  compose.runOnIdle {Assert.assertFalse(held)}
 }
}
