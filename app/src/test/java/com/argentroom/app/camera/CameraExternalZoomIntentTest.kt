// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraExternalZoomIntentTest {
    @Test fun explicitExternalWideGestureNeverSendsAnImpossibleZoomCommand(){
        fun lens(child:String)=CameraHardwareLens("lens:$child","0",child,false,null,1f,
            emptyList(),emptyList(),null)
        val wide=OpticAnchor(.64637f,lens("3"))
        val evenWider=OpticAnchor(.47f,lens("4"))
        val far=OpticAnchor(12f,lens("5"))
        val choices=listOf(wide,evenWider,far)
        assertNull(externalOpticAtRelease(choices,false,1f,8f,1f))
        assertNull(externalOpticAtRelease(choices,false,1f,8f,.98f))
        assertNull(externalOpticAtRelease(choices,false,1f,8f,.85f))
        assertEquals(wide,externalOpticAtRelease(choices,false,1f,8f,.64637f))
        assertEquals(evenWider,externalOpticAtRelease(choices,false,1f,8f,.47f))
        assertNull(externalOpticAtRelease(choices,true,1f,8f,.47f))
        assertNull(externalOpticAtRelease(choices,false,1f,8f,8.2f))
        assertEquals(far,externalOpticAtRelease(choices,false,1f,8f,12f))
        assertNull(externalOpticAtRelease(choices,false,.6f,8f,.64637f))
        val gesture=SpZoomTrack.from(.47f,12f,choices.map{it.ratio})!!.Gesture(1f)
        val commands=mutableListOf<Float>()
        repeat(100){gesture.move(-2f);gesture.drain()?.let{commands.add(it.coerceIn(1f,8f))}}
        assertEquals(.47f,gesture.requested,0f)
        assertTrue(commands.all{it in 1f..8f})
        assertEquals(evenWider,externalOpticAtRelease(choices,false,1f,8f,gesture.requested))
        // Reversing before release retains the original real lens and the
        // actual bounded zoom; cancellation is handled by the gesture owner.
        repeat(200){if(gesture.requested<1f){gesture.move(1f);gesture.drain()?.let{commands.add(it.coerceIn(1f,8f))}}}
        assertTrue(gesture.requested in 1f..8f)
        assertTrue(commands.all{it in 1f..8f})
        assertNull(externalOpticAtRelease(choices,false,1f,8f,gesture.requested))
    }
}
