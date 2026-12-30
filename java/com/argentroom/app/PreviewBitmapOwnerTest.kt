// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import com.argentroom.app.render.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewBitmapOwnerTest{
    private class Queued:CoroutineDispatcher(){
        private val tasks=LinkedBlockingQueue<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){tasks.add(block)}
        fun next():Runnable=checkNotNull(tasks.poll(10,TimeUnit.SECONDS))
    }
    @Test fun decodedButUndeliveredNativeBitmapIsDeterministicallyRetired(){
        val caller=Queued();val worker=Queued();val scope=CoroutineScope(Job()+caller)
        var produced:Bitmap?=null;var delivered:Bitmap?=null
        val job=scope.launch{
            delivered=produceOwnedPreviewBitmap(worker){
                Bitmap.createBitmap(720,480,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
                    .also{produced=it}
            }
        }
        try{
            caller.next().run();worker.next().run()
            val pending=checkNotNull(produced)
            assertFalse(pending.isRecycled)
            val resume=caller.next();job.cancel();resume.run()
            while(!job.isCompleted)caller.next().run()
            assertNull(delivered)
            assertTrue(pending.isRecycled)
        }finally{scope.cancel();produced?.takeUnless{it.isRecycled}?.recycle()}
    }
    @Test fun ownerReplacementAndCloseKeepOutgoingReadersAliveButRejectNewReaders(){
        val owner=PreviewBitmapOwner()
        val first=Bitmap.createBitmap(96,64,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
        val next=Bitmap.createBitmap(512,341,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        owner.replace(first)
        val held=checkNotNull(acquirePreviewLease(first))
        owner.replace(next)
        assertSame(next,owner.image)
        assertNull(acquirePreviewLease(first))
        assertFalse(first.isRecycled)
        assertEquals(Color.RED,held.value.getPixel(0,0))
        held.close();assertTrue(first.isRecycled)
        val second=checkNotNull(acquirePreviewLease(next))
        owner.close();assertNull(owner.image);assertFalse(next.isRecycled)
        second.close();assertTrue(next.isRecycled)
        val late=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888)
        owner.replace(late);assertTrue(late.isRecycled)
    }
}
