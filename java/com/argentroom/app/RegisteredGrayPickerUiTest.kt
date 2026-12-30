// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.*
import com.argentroom.app.render.*
import com.argentroom.app.source.SourceKind
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.engine.CameraParams
import com.argentroom.engine.FilmEdgeParams
import com.argentroom.engine.IoParams
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import kotlinx.coroutines.CoroutineDispatcher
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="en-rUS-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RegisteredGrayPickerUiTest {
    @get:Rule(order=0)val host=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val ctx get()=RuntimeEnvironment.getApplication()
    private class HeldWorker:CoroutineDispatcher(){
        val pending=ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){pending.add(block)}
        fun release(){while(true){(pending.poll()?:return).run()}}
    }
    private data class Mounted(
        val session:EditorSession,val screen:EditorScreenState,val tool:EditorToolViewModel,
        val worker:HeldWorker,val before:Bitmap,val developed:Bitmap,
    )
    private fun mount(ready:Boolean=true,exposure:Boolean=false):Mounted{
        val session=EditorSession(null,90,EditorSourceState("content://gray/current",SourceKind.RAW,"Current",false))
        val state=session.params
        val screen=EditorScreenState();val tool=EditorToolViewModel();val worker=HeldWorker()
        val center=.78f to .28f;val extent=(1f/3.4f) to (1f/3.4f)
        state.crop=true;state.cropCenter=center;state.cropSize=extent
        state.creativeWbTemp=0f;state.creativeWbTint=0f
        state.filmProfile="kodak_vision3_500t";state.balanceToFilmStock=false
        val k=DecodedSourceCache.Request(session.source.value.uri,session.source.value.kind.name,false,
            state.rawWhiteBalance,state.rawTemperature,state.rawTint,0f,0f,"",90,1024,
            state.rawHotPixels,state.rawChromaNoise,state.straightenDegrees,state.cameraJpegBaseOnly,false)
        val width=153;val height=204;val box=engineCropBox(width,height,center,extent)
        val b=ByteBuffer.allocateDirect(width*height*12).order(ByteOrder.nativeOrder())
        for(y in 0 until height)for(x in 0 until width){
            if(x in box.x0 until box.x0+box.width&&y in box.y0 until box.y0+box.height)
                floatArrayOf(.44f,.34f,.25f).forEach(b::putFloat)
            else floatArrayOf(.20f,.32f,.49f).forEach(b::putFloat)
        };b.rewind()
        val t=screen.sourceCache.beginRequest(k);screen.sourceCache.publish(t,LinearImage(b,width,height))
        val g=GradeCache.Key(SpektraParams(filmProfile=state.filmProfile,printProfile="kodak_2383",
            io=IoParams(crop=true,cropCenter=center,cropSize=extent),
            camera=CameraParams(filmEdge=FilmEdgeParams(active=true,format="120_645"))),
            GradeCache.DecodeKey(k.uri,k.kind,k.whiteBalance,k.temperature,k.tint,0f,0f,"",90,1024,
                k.hotPixels,k.chromaNoise,k.straightenDegrees,k.jpegBaseOnly,k.rawAreaPreview))
        val before=checkNotNull(screen.sourceCache.acquire(t)).use{OriginalPreview.prepare(it,g,null)}
        before.markSettled(7);screen.beforePreviewState.value=before
        val anchor=checkNotNull(before.graySamplingAnchor(k.uri,k.kind,7))
        assertTrue(anchor.matchesCurrent(session,ctx,false))
        val developed=Bitmap.createBitmap(80,96,Bitmap.Config.ARGB_8888).apply{eraseColor(android.graphics.Color.BLUE)}
        tool.onAction(if(exposure)EditorToolAction.PickExposure else EditorToolAction.PickNeutral)
        val status=mutableStateOf("Ready")
        compose.setContent{
            val ui by tool.uiState.collectAsState()
            val scope=rememberCoroutineScope()
            SpektraTheme(dark=true,dynamicColor=false){
                Box(Modifier.fillMaxSize()){
                    EditorToolOverlays(screen,session,AppDispatchers(default=worker),tool,ctx,scope,ui,
                        developed,false,ui.sampleOpen&&ready,anchor,ui.sampleOpen&&!ready,before.bitmap,false,status)
                }
            }
        }
        return Mounted(session,screen,tool,worker,before.bitmap,developed)
    }
    private fun pick(){
        val canvas=compose.onNodeWithContentDescription(ctx.getString(R.string.tool_sample_canvas_desc))
        val action=canvas.fetchSemanticsNode().config[SemanticsActions.CustomActions].single{
            it.label==ctx.getString(R.string.tool_sample_center)
        }
        compose.runOnIdle{assertTrue(action.action())}
        compose.onNodeWithContentDescription(ctx.getString(R.string.tool_apply)).performClick()
    }
    @Test fun actualPickerUsesVisibleBeforeCropAndPublishesOneSuccessfulGrayAdjustment(){
        val m=mount()
        try{
            compose.onNodeWithText(ctx.getString(R.string.editor_sample_hint_wb_registered)).assertIsDisplayed()
            pick()
            compose.waitUntil(10_000){m.worker.pending.isNotEmpty()}
            m.worker.release()
            compose.waitUntil(10_000){m.session.params.creativeWbTemp<0f}
            compose.runOnIdle{
                assertFalse(m.tool.current.sampleOpen)
                assertTrue(m.session.params.creativeWbTemp<0f)
            }
        }finally{m.worker.release();m.screen.release();m.before.recycle();m.developed.recycle()}
    }
    @Test fun pendingReferenceIsModalAndCanBeCancelledWithoutSampling(){
        val m=mount(ready=false)
        try{
            compose.onNodeWithText(ctx.getString(R.string.editor_sample_wait_reference)).assertIsDisplayed()
            compose.onNodeWithContentDescription(ctx.getString(R.string.tool_apply)).assertDoesNotExist()
            compose.onNodeWithText(ctx.getString(R.string.tool_cancel)).performClick()
            compose.waitForIdle()
            compose.runOnIdle{
                assertFalse(m.tool.current.sampleOpen)
                assertEquals(0f,m.session.params.creativeWbTemp,0f)
                assertTrue(m.worker.pending.isEmpty())
            }
        }finally{m.worker.release();m.screen.release();m.before.recycle();m.developed.recycle()}
    }
    @Test fun oldConfirmedPickerCannotOverwriteUserAdjustmentWhileWorkerPending(){
        val m=mount()
        try{
            pick()
            compose.waitUntil(10_000){m.worker.pending.isNotEmpty()}
            compose.runOnIdle{m.session.params.creativeWbTemp=71f;m.session.params.creativeWbTint=-22f}
            m.worker.release()
            compose.waitForIdle()
            compose.runOnIdle{
                assertEquals(71f,m.session.params.creativeWbTemp,0f)
                assertEquals(-22f,m.session.params.creativeWbTint,0f)
                assertFalse(m.tool.current.sampleOpen)
            }
        }finally{m.worker.release();m.screen.release();m.before.recycle();m.developed.recycle()}
    }
    @Test fun actualPointPickerUsesTheCroppedLinearOriginalAndNotTheDevelopedBlueBitmap(){
        val m=mount(exposure=true)
        try{
            compose.onNodeWithText(ctx.getString(R.string.editor_sample_hint_exposure)).assertIsDisplayed()
            pick()
            compose.waitUntil(10_000){m.worker.pending.isNotEmpty()}
            m.worker.release()
            compose.waitUntil(10_000){m.session.params.meteringAnchor!=null}
            compose.runOnIdle{
                val state=m.session.params
                val anchor=checkNotNull(state.meteringAnchor)
                val expected=(kotlin.math.ln(.184/(.288*.44+.7119*.34+.0001*.25))/kotlin.math.ln(2.0)).toFloat()
                assertEquals(expected,anchor.ev,.00001f)
                assertEquals("spot_point",state.autoExposureMethod)
                assertTrue(state.autoExposure)
                assertEquals(90,anchor.rotation)
                assertEquals(.78f,anchor.x!!,.015f);assertEquals(.28f,anchor.y!!,.015f)
                assertEquals(0f,state.creativeWbTemp,0f)
                assertFalse(m.tool.current.sampleOpen)
            }
        }finally{m.worker.release();m.screen.release();m.before.recycle();m.developed.recycle()}
    }
    @Test fun pendingPointCannotOverwriteLaterExposureOrDismissedReference(){
        val m=mount(exposure=true)
        try{
            pick()
            compose.waitUntil(10_000){m.worker.pending.isNotEmpty()}
            compose.runOnIdle{m.session.params.exposureCompensationEv=1.25f}
            m.worker.release()
            compose.waitForIdle()
            compose.runOnIdle{
                assertNull(m.session.params.meteringAnchor)
                assertNotEquals("spot_point",m.session.params.autoExposureMethod)
                assertEquals(1.25f,m.session.params.exposureCompensationEv,0f)
            }
        }finally{m.worker.release();m.screen.release();m.before.recycle();m.developed.recycle()}
    }

}
