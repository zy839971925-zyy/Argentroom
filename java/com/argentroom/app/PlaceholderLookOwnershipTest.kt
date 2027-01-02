// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import com.argentroom.app.look.PlaceholderLook
import com.argentroom.engine.RenderCancellation
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual fresh Android Bitmap resources and the same production delivery
 * function used by thumbnail/film-strip rendering. No native hardware or
 * device-framerate claim. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceholderLookOwnershipTest {
    private fun fresh() = Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)

    @Test fun aPublishedBitmapRemainsReadableAndAnUnpublishedOneIsRecycled() {
        val displayed=fresh()
        val a=PlaceholderLook.Look(displayed,0L)
        PlaceholderLook.report(a,published=true,cancelled=false)
        PlaceholderLook.report(a,published=false,cancelled=true)
        assertFalse("a late cancellation may not reclaim the displayed value",displayed.isRecycled)
        assertEquals(32,displayed.width)
        displayed.recycle()

        for(cancelled in listOf(false,true)){
            val owned=fresh()
            val b=PlaceholderLook.Look(owned,0L)
            PlaceholderLook.report(b,published=false,cancelled=cancelled)
            PlaceholderLook.report(b,published=false,cancelled=cancelled)
            assertTrue("private output must be released in either drop case",owned.isRecycled)
        }
    }

    @Test fun actualPublicationHelperNeverDisposesACachedOrVisibleBitmap() {
        val untouched=fresh()
        var statusReads=0
        PlaceholderLook.publishIfCurrent(PlaceholderLook.Look(untouched,0L),
            active={++statusReads == 1}) { fail("cancelled strip may not publish"); false }
        assertTrue(untouched.isRecycled)

        val cached=fresh(); var owner:Bitmap?=null; statusReads=0
        PlaceholderLook.publishIfCurrent(PlaceholderLook.Look(cached,0L),
            active={++statusReads == 1},cache={owner=it}) { fail("cancelled UI may not publish"); false }
        assertSame(cached,owner);assertFalse(cached.isRecycled);cached.recycle()

        val visible=fresh();owner=null
        PlaceholderLook.publishIfCurrent(PlaceholderLook.Look(visible,0L),active={true}) {owner=it;true}
        assertSame(visible,owner);assertFalse(visible.isRecycled);visible.recycle()

        val superseded=fresh()
        PlaceholderLook.publishIfCurrent(PlaceholderLook.Look(superseded,0L),active={true}) {false}
        assertTrue(superseded.isRecycled)
    }

    @Test fun inFlightNativeStopRetiresTheLateBitmapExactlyOnce() = runBlocking {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val token=AtomicReference<RenderCancellation>()
        val owned=fresh()
        val received=AtomicReference<PlaceholderLook.Look?>()
        val job=launch(Dispatchers.Default){
            received.set(PlaceholderLook.produce(Dispatchers.IO){cancel->
                token.set(cancel);entered.countDown()
                check(release.await(10,TimeUnit.SECONDS))
                // Simulate a native call returning success right as cancellation
                // arrives. The actual Android image remains exclusively owned.
                PlaceholderLook.Look(owned,0L)
            })
        }
        try {
            assertTrue(entered.await(10,TimeUnit.SECONDS))
            job.cancel()
            assertTrue(token.get().isCancellationRequested)
        } finally {
            release.countDown()
        }
        job.cancelAndJoin()
        assertNull(received.get())
        assertTrue(owned.isRecycled)
    }

    private class QueuedDispatcher:CoroutineDispatcher(){
        private val tasks=LinkedBlockingQueue<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){tasks.add(block)}
        fun next():Runnable=requireNotNull(tasks.poll(10,TimeUnit.SECONDS)){"return continuation not dispatched"}
    }

    @Test fun dispatcherReturnCancellationCannotLoseTheUnclaimedBitmap() {
        val caller=QueuedDispatcher()
        val scope=CoroutineScope(Job()+caller)
        val parked=CountDownLatch(1)
        val returned=AtomicReference<PlaceholderLook.Look?>()
        val owned=fresh()
        val job=scope.launch{
            returned.set(PlaceholderLook.produce(Dispatchers.Default){
                check(parked.await(10,TimeUnit.SECONDS))
                PlaceholderLook.Look(owned,0L)
            })
        }
        caller.next().run()
        parked.countDown()
        val resume=caller.next()
        job.cancel()
        resume.run()
        while(!job.isCompleted)caller.next().run()
        assertNull(returned.get())
        assertTrue("withOwnedContext must retire the actual private bitmap",owned.isRecycled)
        scope.cancel()
    }

    @Test fun successfulHandoffLeavesOnlyTheCallerWithDisposalAuthority() = runBlocking {
        val owned=fresh()
        val result=PlaceholderLook.produce(Dispatchers.Default){PlaceholderLook.Look(owned,0L)}
        assertSame(owned,result.bitmap)
        assertFalse(owned.isRecycled)
        PlaceholderLook.report(result,published=false,cancelled=false)
        assertTrue(owned.isRecycled)
    }
}
