// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.editor.ExportMask
import com.argentroom.app.export.ExportMaskTags
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportRuntimeState
import com.argentroom.app.export.ExportSourceIdentity
import com.argentroom.app.export.ExportStage
import com.argentroom.app.export.ExportTerminalOutcome
import com.argentroom.app.export.ExportWorkRuntime
import com.argentroom.app.export.withTrayPhoto
import android.provider.Settings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.robolectric.RuntimeEnvironment
import com.argentroom.app.render.retirePreviewBitmap
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h800dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportPlateContinuityTest{
    @get:Rule(order=0)val host=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private fun screenshot(name:String):Bitmap{
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/reports/desk-proofs",name).also{it.parentFile!!.mkdirs()}
            .outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        return bitmap
    }
    @Test fun realPreviewIsVisibleWhenMotionIsReducedAndCannotJumpAtRetirement(){
        val a=Bitmap.createBitmap(180,240,Bitmap.Config.ARGB_8888).apply{
            for(y in 0 until height)for(x in 0 until width)setPixel(x,y,if(y<120)Color.rgb(38,99,134)else Color.rgb(220,141,60))
        }
        val b=Bitmap.createBitmap(240,180,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.MAGENTA)}
        var photo by mutableStateOf(a)
        var showing by mutableStateOf(true)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,1f)){
                    if(showing)ExportMask(runId=19,onCancel={},photo=photo)
                }
            }
        }
        compose.waitForIdle()
        val firstPixels=screenshot("real-export-reduced.png")
        val plate=compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME)
        plate.assertIsDisplayed()
        val before=plate.fetchSemanticsNode().boundsInRoot
        val beforeStage=compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot
        println("Actual plate $before, stage $beforeStage")
        assertTrue(before.height>=150)
        assertEquals(.75f,before.width/before.height,.02f)
        val x=(before.left+before.width*.25f).toInt()
        val upper=(before.top+before.height*.25f).toInt()
        val lower=(before.top+before.height*.75f).toInt()
        assertEquals(Color.rgb(38,99,134),firstPixels.getPixel(x,upper))
        assertEquals(Color.rgb(220,141,60),firstPixels.getPixel(x,lower))
        compose.runOnIdle{
            photo=b
            retirePreviewBitmap(a)
            assertFalse("Active export retains its displayed source",a.isRecycled)
        }
        compose.waitForIdle()
        assertEquals(before,plate.fetchSemanticsNode().boundsInRoot)
        assertEquals(beforeStage,compose.onNodeWithTag(ExportMaskTags.STAGE).fetchSemanticsNode().boundsInRoot)
        val frozenPixels=screenshot("real-export-retired-same-source.png")
        assertEquals(firstPixels.getPixel(x,upper),frozenPixels.getPixel(x,upper))
        assertEquals(firstPixels.getPixel(x,lower),frozenPixels.getPixel(x,lower))
        compose.runOnIdle{showing=false}
        compose.waitForIdle()
        assertTrue("The export display releases its original preview",a.isRecycled)
        assertFalse("The new preview never adopted by this export is not recycled",b.isRecycled)
        b.recycle()
    }

    @Test @Config(qualifiers="de-rDE-w320dp-h640dp-port-mdpi")
    fun largeTextRealStageChangesKeepThePreviewAndCancelStationary(){
        val app=RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setFontScale(2f)
        val runtime=ExportWorkRuntime
        val changes=Channel<ExportStage>(Channel.UNLIMITED)
        val unwind=CompletableDeferred<Unit>()
        val id=checkNotNull(runtime.launch(app,ExportFormat.JPEG,0L,ExportSourceIdentity.UNBOUND,trace=null){
            try {
                for(stage in changes) runtime.reportStage(stage)
            } finally {
                withContext(NonCancellable) { unwind.await() }
            }
            ExportTerminalOutcome.Cancelled(ExportFormat.JPEG,0,0)
        })
        val photo=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        try{
            compose.setContent{
                SpektraTheme(dark=true,dynamicColor=false){
                    CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                        ExportMask(runId=id,onCancel={runtime.cancel(id)},photo=photo)
                    }
                }
            }
            compose.waitForIdle()
            screenshot("real-export-initial-large.png")
            val ids=listOf(ExportMaskTags.PHOTO_FRAME,ExportMaskTags.STAGE,ExportMaskTags.PROGRESS,ExportMaskTags.CANCEL)
            fun measure()=ids.map{compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot}
            val before=measure()
            println("Initial stage geometry: $before")
            val observed=mutableListOf(before)
            for(stage in ExportStage.entries){
                compose.runOnIdle{changes.trySend(stage).getOrThrow()}
                compose.waitUntil(5000){runtime.activeStage.value?.stage==stage}
                val next=measure()
                observed+=next
                println("$stage geometry: $next")
                compose.onNodeWithText(app.getString(stage.label)).assertIsDisplayed()
            }
            screenshot("real-export-finalize-large.png")
            compose.onNodeWithText(app.getString(R.string.editor_export_cancel)).performClick()
            compose.onNodeWithText(app.getString(R.string.export_stage_cancelling)).assertIsDisplayed()
            val final=measure()
            observed+=final
            println("CANCELLING geometry: $final")
            for(next in observed){
                // Actual photo and Cancel should not jump across statuses.
                assertEquals(before[0],next[0])
                assertEquals(before[2],next[2])
                assertEquals(before[3],next[3])
            }
        }finally{
            changes.close()
            runtime.cancel(id)
            unwind.complete(Unit)
            runBlocking{withTimeout(10000){runtime.state.first{it is ExportRuntimeState.Finished}}}
            runtime.claimFinished(id)
        }
    }

    @Test fun shaderFailureReleasesOnlyThePrivateCopy(){
        val a=Bitmap.createBitmap(1280,960,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
        lateinit var copy:Bitmap
        assertThrows(IllegalStateException::class.java){
            withTrayPhoto(a){privateCopy->
                copy=privateCopy
                assertNotSame(a,copy);assertEquals(720,copy.width);assertEquals(540,copy.height)
                assertEquals(Color.GREEN,copy.getPixel(300,200))
                throw IllegalStateException("test shader compilation failure")
            }
        }
        assertTrue(copy.isRecycled)
        assertFalse(a.isRecycled);assertEquals(Color.GREEN,a.getPixel(300,200))
        val owned=withTrayPhoto(a){it}!!
        assertNotSame(a,owned);assertFalse(owned.isRecycled)
        retirePreviewBitmap(owned)
        assertTrue(owned.isRecycled);assertFalse(a.isRecycled)
        a.recycle()
    }

    @Test fun systemAnimationDisabledStillShowsPhotoWithoutShader(){
        val app=RuntimeEnvironment.getApplication()
        val content=app.contentResolver
        val previous=Settings.Global.getFloat(content,Settings.Global.ANIMATOR_DURATION_SCALE,1f)
        val photo=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
        try{
            Settings.Global.putFloat(content,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
            compose.setContent{
                SpektraTheme(dark=true,dynamicColor=false){
                    CompositionLocalProvider(LocalSpReduceMotion provides false){
                        ExportMask(runId=47,onCancel={},photo=photo)
                    }
                }
            }
            compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).assertIsDisplayed()
            val plate=compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).fetchSemanticsNode().boundsInRoot
            assertTrue(plate.height>100)
            compose.onNodeWithTag(ExportMaskTags.CANCEL).assertIsDisplayed()
        }finally{
            Settings.Global.putFloat(content,Settings.Global.ANIMATOR_DURATION_SCALE,previous)
        }
    }

    @Test @Config(qualifiers="de-rDE-w600dp-h320dp-land-mdpi")
    fun shortLandscapeAtLargeTextHasCompleteImmediateCancelTarget(){
        RuntimeEnvironment.setFontScale(2f)
        val app=RuntimeEnvironment.getApplication()
        val photo=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        var stopped=0
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    ExportMask(runId=61,onCancel={stopped++},photo=photo)
                }
            }
        }
        compose.waitForIdle()
        screenshot("compact-landscape-export.png")
        val cancel=compose.onNodeWithTag(ExportMaskTags.CANCEL)
        val rect=cancel.fetchSemanticsNode().boundsInRoot
        println("actual Cancel $rect")
        cancel.assertIsDisplayed()
        assertTrue(rect.height>=48f && rect.bottom<=320f)
        compose.onNodeWithTag(ExportMaskTags.PHOTO_FRAME).assertIsDisplayed()
        compose.onNodeWithTag(ExportMaskTags.PROGRESS).performScrollTo().assertIsDisplayed()
        assertEquals(rect,cancel.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText(app.getString(R.string.editor_export_cancel)).performTouchInput{click()}
        compose.runOnIdle{assertEquals(1,stopped)}
    }
}
