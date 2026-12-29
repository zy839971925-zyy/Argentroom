// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.computeClipMask
import com.argentroom.app.editor.rememberClipMask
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
class ClipMaskOwnershipTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    private class QueuedDispatcher:CoroutineDispatcher(){
        private val tasks=LinkedBlockingQueue<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){tasks.add(block)}
        fun next():Runnable=checkNotNull(tasks.poll(10,TimeUnit.SECONDS))
    }

    @Test fun cancellationAfterMaskCompletionButBeforeCallerReturnRecyclesNativePixels(){
        val caller=QueuedDispatcher()
        val worker=QueuedDispatcher()
        val scope=CoroutineScope(Job()+caller)
        val src=Bitmap.createBitmap(32,16,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.WHITE)}
        var allocated:Bitmap?=null
        var delivered:Bitmap?=null
        val job=scope.launch{
            delivered=computeClipMask(src,worker){w,h->
                Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also{allocated=it}
            }
        }
        try{
            // Force the caller to suspend before processing; the produced
            // resource is real native Android Bitmap storage.
            caller.next().run()
            worker.next().run()
            val pending=checkNotNull(allocated)
            assertFalse(pending.isRecycled)
            val returnToCaller=caller.next()
            job.cancel();returnToCaller.run()
            while(!job.isCompleted)caller.next().run()
            assertNull(delivered)
            assertTrue("cancelled after complete mask must release native pixels",pending.isRecycled)
        }finally{
            scope.cancel()
            allocated?.takeUnless{it.isRecycled}?.recycle()
            src.recycle()
        }
    }

    @Test fun oldPresentedMaskRetiresOnlyAfterEveryReaderAndToggleOffReleasesNewMask(){
        val white=Bitmap.createBitmap(32,16,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.WHITE)}
        val black=Bitmap.createBitmap(32,16,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLACK)}
        var source by mutableStateOf(white)
        var enabled by mutableStateOf(true)
        val visible=java.util.concurrent.atomic.AtomicReference<Bitmap?>()
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                val mask=rememberClipMask(source,enabled)
                SideEffect{visible.set(mask)}
                Box{
                    mask?.let{frame->rememberLeasedImage(frame)?.let{Image(it,contentDescription="clip-mask")}}
                }
            }
        }
        fun awaitMask(condition:()->Boolean){
            // The host has a real background dispatcher and a paused Android
            // main looper. Drain its callbacks and apply the pending snapshot
            // just as an actual UI frame would; never substitute a fake mask.
            val end=System.nanoTime()+10_000_000_000L
            do {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.runOnIdle{androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()}
                compose.mainClock.advanceTimeByFrame()
                if(condition())return
                Thread.sleep(8)
            }while(System.nanoTime()<end)
            fail("Mask state did not settle: "+org.robolectric.shadows.ShadowLog.getLogsForTag("Spektra").map{it.msg})
        }
        try{
            awaitMask{visible.get()!=null}
            compose.onNodeWithContentDescription("clip-mask").assertIsDisplayed()
            val old=checkNotNull(visible.get())
            val oldColor=old.getPixel(0,0)
            val reader=checkNotNull(acquirePreviewLease(old))
            try{
                compose.runOnIdle{source=black;androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()}
                awaitMask{visible.get()!=null&&visible.get()!==old}
                val replacement=checkNotNull(visible.get())
                assertNotEquals(oldColor,replacement.getPixel(0,0))
                assertFalse(old.isRecycled)
                assertEquals(oldColor,reader.value.getPixel(0,0))
            }finally{reader.close()}
            awaitMask{old.isRecycled}
            val replacement=checkNotNull(visible.get())
            compose.runOnIdle{enabled=false;androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()}
            awaitMask{visible.get()==null&&replacement.isRecycled}
            compose.onNodeWithContentDescription("clip-mask").assertDoesNotExist()
        }finally{
            compose.runOnIdle{enabled=false}
            // Source bitmaps are independent, owned by the test.
            retirePreviewBitmap(white);retirePreviewBitmap(black)
        }
    }
}
