// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import android.os.Looper
import androidx.camera.core.*
import androidx.camera.view.PreviewView
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.MutableLiveData
import com.google.common.util.concurrent.ListenableFuture
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Production CameraLens, real CameraX action and callback contract; no OEM hardware. */
@RunWith(RobolectricTestRunner::class) @Config(sdk=[35])
class CameraFocusLifecycleTest {
    private class Pending<T:Any>:ListenableFuture<T> {
        private var value:T?=null
        private val callbacks=mutableListOf<Pair<Runnable,Executor>>()
        fun deliver(v:T){value=v;callbacks.forEach{(r,e)->e.execute(r)};callbacks.clear()}
        override fun addListener(r:Runnable,e:Executor){if(value!=null)e.execute(r) else callbacks+=r to e}
        override fun get():T=requireNotNull(value)
        override fun get(timeout:Long,unit:TimeUnit):T=get()
        override fun cancel(b:Boolean)=false
        override fun isDone()=value!=null
        override fun isCancelled()=false
    }
    private inline fun <reified T> proxy(crossinline call:(String,Array<out Any?>)->Any?):T =
        Proxy.newProxyInstance(T::class.java.classLoader,arrayOf(T::class.java)){_,m,a->call(m.name,a?:emptyArray())} as T
    @Test fun fixedMeterOnlyStaleResultAndRepeatedRelease(){
        val actions=mutableListOf<FocusMeteringAction>()
        val futures=mutableListOf<Pending<FocusMeteringResult>>()
        var cancels=0
        val info=proxy<CameraInfo>{n,_->when(n){"getZoomState"->MutableLiveData<ZoomState>();"isFocusMeteringSupported"->true;else->null}}
        val ctl=proxy<CameraControl>{n,a->when(n){
            "startFocusAndMetering"->{actions+=a.first() as FocusMeteringAction;Pending<FocusMeteringResult>().also{futures+=it}}
            "cancelFocusAndMetering"->{cancels++;Pending<Void>()}
            else->null
        }}
        val camera=proxy<Camera>{n,_->when(n){"getCameraInfo"->info;"getCameraControl"->ctl;else->null}}
        val finder=PreviewView(RuntimeEnvironment.getApplication()).apply{layout(0,0,600,400)}
        val lens=CameraLens(camera,finder)
        lens.setFixedFocus(true);lens.meter(Offset(125f,135f),false)
        assertTrue(actions.single().meteringPointsAf.isEmpty());assertTrue(actions.single().meteringPointsAe.isNotEmpty())
        assertTrue(actions.single().autoCancelDurationInMillis>5000L)
        futures.last().deliver(FocusMeteringResult.create(false));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.METER_ONLY,lens.reading)
        lens.hideMeterIndicator();assertEquals(0,cancels)
        lens.setFixedFocus(false);lens.meter(Offset(125f,130f),false)
        assertTrue(actions.last().meteringPointsAf.isNotEmpty());lens.meter(Offset(310f,230f),true)
        futures[1].deliver(FocusMeteringResult.create(false));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.SEARCHING,lens.reading);assertEquals(0,cancels);assertFalse(lens.adjusting)
        futures.last().deliver(FocusMeteringResult.create(true));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.HELD,lens.reading)
        lens.release();lens.release();lens.close();assertEquals(1,cancels)
    }
    @Test fun contradictoryOpticsAndAbsentAfAreNotProof(){
        assertEquals(true,fixedFocusFact(0f,intArrayOf(0)));assertEquals(false,fixedFocusFact(5f,intArrayOf(0,1,4)))
        assertNull(fixedFocusFact(0f,intArrayOf(4)));assertNull(fixedFocusFact(null,intArrayOf(0)))
        assertEquals(FocusReading.REJECTED,meterOutcome(false,false,false))
        assertEquals(FocusReading.METER_ONLY_HELD,meterOutcome(true,true,false))
        assertEquals(FocusReading.REJECTED,meterOutcome(true,false,true))
    }
}
