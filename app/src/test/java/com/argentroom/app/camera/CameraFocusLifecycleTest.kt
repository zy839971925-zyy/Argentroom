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
    @Test fun autoCafMeterOnlyAndUnknownUseTruthfulPublicLockingModes(){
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
        val center=Offset(250f,200f)
        lens.setFocusCapability(false,FocusTriggerKind.AUTO,"public-main")
        lens.meter(center,true)
        assertEquals(FocusMeteringAction.FLAG_AF,actions.last().lockingMode)
        assertTrue(actions.last().meteringPointsAf.isNotEmpty())
        assertFalse(actions.last().isAutoCancelEnabled)
        assertFalse(lens.adjusting) // AF is never an ordinary shutter gate
        // Missing active-physical metadata alone neither resets the current
        // ticket nor claims another sensor. Actual positive change does.
        lens.setFocusCapability(null,FocusTriggerKind.UNKNOWN,null)
        assertEquals(0,cancels);assertEquals(FocusReading.SEARCHING,lens.reading)
        lens.setFocusCapability(false,FocusTriggerKind.CONTINUOUS_ONLY,"public-wide")
        assertEquals(1,cancels);assertNull(lens.point)
        futures[0].deliver(FocusMeteringResult.create(true));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.METERED,lens.reading)
        lens.setFocusCapability(false,FocusTriggerKind.CONTINUOUS_ONLY,"public-wide")
        assertEquals(1,cancels)
        lens.meter(center,true)
        assertEquals(0,actions.last().lockingMode)
        assertTrue(actions.last().meteringPointsAf.isNotEmpty())
        assertTrue(actions.last().meteringPointsAe.isNotEmpty())
        futures.last().deliver(FocusMeteringResult.create(false));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.METER_ONLY_HELD,lens.reading)
        // No AUTO availability does not imply the unsupported AF region
        // should be called a successful manual-focus trigger.
        lens.setFocusCapability(null,FocusTriggerKind.NO_MANUAL_SCAN,"public-wide")
        lens.meter(center,false)
        assertEquals(0,actions.last().lockingMode);assertTrue(actions.last().meteringPointsAf.isEmpty())
        futures.last().deliver(FocusMeteringResult.create(false));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.METER_ONLY,lens.reading)
        // Unknown remains able to make an ordinary attempt. If later
        // evidence proves no AUTO mode, invalidate that old AF ticket once.
        lens.setFocusCapability(null,FocusTriggerKind.UNKNOWN,null)
        lens.meter(center,false)
        assertEquals(FocusMeteringAction.FLAG_AF,actions.last().lockingMode)
        val stale=futures.last()
        lens.setFocusCapability(true,FocusTriggerKind.NO_MANUAL_SCAN,"public-wide")
        assertEquals(2,cancels);assertNull(lens.point)
        stale.deliver(FocusMeteringResult.create(true));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.METERED,lens.reading)
        lens.setFocusCapability(true,FocusTriggerKind.NO_MANUAL_SCAN,"public-wide")
        assertEquals(2,cancels)
        val submitted=actions.size
        lens.meter(Offset(-1f,200f),false);lens.meter(Offset(601f,200f),false)
        assertEquals(submitted,actions.size);assertFalse(lens.adjusting)
        lens.close();assertEquals(2,cancels)
    }

    @Test fun coalescedPhysicalRoundTripInvalidatesOneOldTicketEvenWhenLensReturns(){
        val futures=mutableListOf<Pending<FocusMeteringResult>>()
        var cancels=0
        val info=proxy<CameraInfo>{n,_->when(n){
            "getZoomState"->MutableLiveData<ZoomState>();"isFocusMeteringSupported"->true;else->null}}
        val ctl=proxy<CameraControl>{n,_->when(n){
            "startFocusAndMetering"->Pending<FocusMeteringResult>().also{futures+=it}
            "cancelFocusAndMetering"->{cancels++;Pending<Void>()}
            else->null
        }}
        val camera=proxy<Camera>{n,_->when(n){"getCameraInfo"->info;"getCameraControl"->ctl;else->null}}
        val finder=PreviewView(RuntimeEnvironment.getApplication()).apply{layout(0,0,600,400)}
        val lens=CameraLens(camera,finder)
        lens.setFocusCapability(false,FocusTriggerKind.AUTO,"a",0L)
        lens.meter(Offset(200f,150f),true)
        assertEquals(1,futures.size)
        lens.setFocusCapability(null,FocusTriggerKind.UNKNOWN,null,0L)
        assertEquals(0,cancels)
        // A -> B -> A while the UI was busy: the most recent identity
        // is unchanged, but the old focus ticket belongs to pre-switch optics.
        lens.setFocusCapability(false,FocusTriggerKind.AUTO,"a",2L)
        assertEquals(1,cancels);assertNull(lens.point)
        futures.single().deliver(FocusMeteringResult.create(true));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FocusReading.METERED,lens.reading)
        lens.setFocusCapability(false,FocusTriggerKind.AUTO,"a",2L)
        assertEquals(1,cancels)
        lens.meter(Offset(200f,150f),true)
        // An earlier queued observation must not rewind recognized continuity.
        lens.setFocusCapability(false,FocusTriggerKind.AUTO,"b",1L)
        assertEquals(1,cancels);assertNotNull(lens.point)
        futures.last().deliver(FocusMeteringResult.create(true));shadowOf(Looper.getMainLooper()).idle()
        assertFalse(lens.adjusting)
        lens.close()
    }

    @Test fun onlyPositiveBoundOpticsSupplyAfModeFacts(){
        fun l(parent:String,child:String?)=CameraHardwareLens("lens:$parent/$child",parent,child,false,23,5f,
            emptyList(),emptyList(),null,reportedLogicalMulti=false,focusTrigger=FocusTriggerKind.AUTO)
        val direct=l("standalone",null);val main=l("group","main");val wide=l("group","wide")
        val all=listOf(direct,main,wide)
        val auto=FinderSession("group",false,null)
        val pin=FinderSession("group",false,FinderOptic.from(wide))
        fun seen(id:String?,receipt:String?=null,parent:String="group")=CameraOpticsObservation(id,5f,1f,
            physicalOutputResultId=receipt,logicalCameraId=parent)
        assertEquals(direct,focusOpticEvidence(all,FinderSession("standalone",false,null),null,null))
        assertNull(focusOpticEvidence(all,auto,null,null))
        assertNull(focusOpticEvidence(all,auto,null,seen(null))) // no focal-only identity
        assertEquals(main,focusOpticEvidence(all,auto,null,seen("main")))
        assertEquals(wide,focusOpticEvidence(all,auto,null,seen("wide")))
        assertNull(focusOpticEvidence(all,auto,null,seen("wide",parent="old")))
        assertNull(focusOpticEvidence(all,pin,wide,seen("wide"))) // pinned needs its own result
        assertNull(focusOpticEvidence(all,pin,wide,seen("main","main")))
        assertEquals(wide,focusOpticEvidence(all,pin,wide,seen("wide","wide")))
        assertNull(focusOpticEvidence(all,pin,null,seen("wide","wide")))
        assertNull(focusOpticEvidence(all,auto,wide,seen("wide","wide")))
    }

    @Test fun publicAfModesDistinguishManualScanFromContinuousRegions(){
        assertEquals(FocusTriggerKind.UNKNOWN,focusTriggerFact(null))
        assertEquals(FocusTriggerKind.UNKNOWN,focusTriggerFact(intArrayOf()))
        assertEquals(FocusTriggerKind.AUTO,focusTriggerFact(intArrayOf(0,1,4)))
        assertEquals(FocusTriggerKind.CONTINUOUS_ONLY,focusTriggerFact(intArrayOf(0,4)))
        assertEquals(FocusTriggerKind.CONTINUOUS_ONLY,focusTriggerFact(intArrayOf(3)))
        assertEquals(FocusTriggerKind.NO_MANUAL_SCAN,focusTriggerFact(intArrayOf(0)))
        assertEquals(FocusTriggerKind.NO_MANUAL_SCAN,focusTriggerFact(intArrayOf(2,5)))
    }

    @Test fun contradictoryOpticsAndAbsentAfAreNotProof(){
        assertEquals(true,fixedFocusFact(0f,intArrayOf(0)));assertEquals(false,fixedFocusFact(5f,intArrayOf(0,1,4)))
        assertNull(fixedFocusFact(0f,intArrayOf(4)));assertNull(fixedFocusFact(null,intArrayOf(0)))
        assertEquals(FocusReading.REJECTED,meterOutcome(false,false,false))
        assertEquals(FocusReading.METER_ONLY_HELD,meterOutcome(true,true,false))
        assertEquals(FocusReading.REJECTED,meterOutcome(true,false,true))
    }
}
