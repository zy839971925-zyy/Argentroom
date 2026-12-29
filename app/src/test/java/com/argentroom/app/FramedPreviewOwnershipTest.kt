// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.ui.SpektraTheme
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FramedPreviewOwnershipTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private class Queued:CoroutineDispatcher(){
        val tasks=LinkedBlockingQueue<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){tasks.add(block)}
        fun next():Runnable=checkNotNull(tasks.poll(10,TimeUnit.SECONDS))
    }

    @Test fun actualFramedBitmapCompletedBeforeReturnIsReleasedOnCancellation(){
        val caller=Queued();val worker=Queued();val scope=CoroutineScope(Job()+caller)
        val source=Bitmap.createBitmap(96,72,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
        val spec=FrameSpec(FilmBorder.PRINT_WHITE,FrameLook(width=.10f))
        var produced:Bitmap?=null;var delivered:Bitmap?=null
        val job=scope.launch{
            delivered=computeFramedPreviewBitmap(source,spec,160,null,worker){photo,style,edge,text->
                framedThumbnail(photo,style,edge,text).also{produced=it}
            }
        }
        try{
            caller.next().run();worker.next().run()
            val pending=checkNotNull(produced)
            assertNotSame(source,pending);assertFalse(pending.isRecycled)
            val resume=caller.next()
            job.cancel();resume.run()
            while(!job.isCompleted)caller.next().run()
            assertNull(delivered)
            assertTrue("unused complete framed render must release its native allocation",pending.isRecycled)
        }finally{
            scope.cancel();produced?.takeUnless{it.isRecycled}?.recycle()
            retirePreviewBitmap(source)
        }
    }
    @Test fun sameSourceWidthDragKeepsItsRealProofButNewSourceAndStyleNeverReuseIt(){
        val worker=Queued()
        val green=Bitmap.createBitmap(96,72,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
        val blue=Bitmap.createBitmap(96,72,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        var source by mutableStateOf<Bitmap?>(green)
        var spec by mutableStateOf(FrameSpec(FilmBorder.PRINT_WHITE,FrameLook(width=.10f)))
        val visible=java.util.concurrent.atomic.AtomicReference<Bitmap?>()
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                val proof=rememberOwnedFramedPreview(source,spec,160,null,worker)
                SideEffect{visible.set(proof)}
                Box{proof?.let{frame->rememberLeasedImage(frame)?.let{Image(it,contentDescription="real-frame-proof")}}}
            }
        }
        fun flush(){org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.runOnIdle{androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeByFrame();compose.waitForIdle()}
        fun await(condition:()->Boolean){
            val end=System.nanoTime()+10_000_000_000L
            do{flush();if(condition())return;Thread.sleep(8)}while(System.nanoTime()<end)
            fail("Framed result did not reach the actual composition")
        }
        fun change(block:()->Unit){
            compose.runOnIdle{block();androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()}
            flush()
        }
        try{
            flush()
            worker.next().run()
            await{visible.get()!=null}
            val first=checkNotNull(visible.get())
            val firstPixel=first.getPixel(first.width/2,first.height/2)
            assertEquals(Color.GREEN,firstPixel)
            val reader=checkNotNull(acquirePreviewLease(first))
            try{
                change{spec=spec.copy(look=spec.look.copy(width=.20f))}
                // Same physical image and style; no new render completed yet.
                assertSame(first,visible.get())
                compose.onNodeWithContentDescription("real-frame-proof").assertIsDisplayed()
                assertFalse(first.isRecycled)
                worker.next().run()
                await{visible.get()!=null&&visible.get()!==first}
                val wider=checkNotNull(visible.get())
                assertNotEquals(first.width to first.height,wider.width to wider.height)
                assertEquals(Color.GREEN,wider.getPixel(wider.width/2,wider.height/2))
                assertFalse(first.isRecycled)
                assertEquals(firstPixel,reader.value.getPixel(first.width/2,first.height/2))
            }finally{reader.close()}
            await{first.isRecycled}
            val wider=checkNotNull(visible.get())
            change{source=blue}
            // The new source is unresolved; old green proof cannot remain.
            assertNull(visible.get())
            compose.onNodeWithContentDescription("real-frame-proof").assertDoesNotExist()
            await{wider.isRecycled}
            worker.next().run()
            await{visible.get()!=null}
            val next=checkNotNull(visible.get())
            assertEquals(Color.BLUE,next.getPixel(next.width/2,next.height/2))
            change{spec=FrameSpec.NONE}
            await{visible.get()==null&&next.isRecycled}
            compose.onNodeWithContentDescription("real-frame-proof").assertDoesNotExist()
        }finally{
            change{source=null}
            retirePreviewBitmap(green);retirePreviewBitmap(blue)
        }
    }

}
