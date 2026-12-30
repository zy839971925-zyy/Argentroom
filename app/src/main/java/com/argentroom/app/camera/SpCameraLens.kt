// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.os.Handler
import android.os.Looper
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.core.content.ContextCompat
import com.argentroom.app.R
import com.argentroom.app.camera.maxraw.NativeExposureIntent
import com.argentroom.app.camera.maxraw.freezeNativeExposure
import java.util.concurrent.TimeUnit

/** This is the sensor's AE compensation index. It is not film EV. Keep
 * integer steps through submission and use the rational step for display. */
internal data class SensorExposure(val index: Int, val first: Int, val last: Int, val step: Float) {
    val ev: Float get() = index * step
    val canDecrease: Boolean get() = index > first
    val canIncrease: Boolean get() = index < last

    fun accepts(value: Int): Boolean = value in first..last && value != index

    companion object {
        fun read(current: Int, low: Int, high: Int, fraction: Float): SensorExposure? =
            if (low >= high || 0 !in low..high || current !in low..high ||
                !fraction.isFinite() || fraction <= 0f
            ) null else SensorExposure(current, low, high, fraction)
    }
}

/** Only the most recent request on the current camera may paint feedback. */
internal class LensToken {
    private var sequence = 0L
    private var active = true
    fun next(): Long = ++sequence
    fun accepts(id: Long) = active && sequence == id
    fun close() { active = false }
}

/** A missing or failed zoom acknowledgement must not promote a physically
 * full-sensor DNG to a shot that was framed as a cropped JPEG. */
internal fun rawMatchesFraming(actual: Float?, confirmed: Boolean, waiting: Boolean): Boolean =
    confirmed && !waiting && actual == 1f

/**
 * Pure generation/sequence state machine for asynchronous zoom commands.
 * Invalidates timed-out or superseded tokens so late futures cannot mutate
 * confirmation state or trigger spurious error banners.
 */
internal class ZoomCommandTracker(initialRatio: Float?) {
    private val token = LensToken()
    private var queuedRatio: Float? = null
    private var submittedRatio: Float? = null
    private var hasRequestedZoom: Boolean = false
    var pending: Boolean = false
        private set
    var dragging: Boolean = false
        private set
    var confirmed: Boolean = initialRatio != null && initialRatio.isFinite() && initialRatio > 0f
        private set
    val confirmedUnity: Boolean get() = confirmed && desiredRatio == 1f
    var desiredRatio: Float = initialRatio ?: 1f
        private set

    fun setDragging(active: Boolean) {
        dragging = active
    }

    /** Sync initial camera-reported zoom before any user command; never overrides failed/timed-out commands. */
    fun observeReported(reported: Float?): Boolean {
        if (hasRequestedZoom || pending || dragging || reported == null || !reported.isFinite() || reported <= 0f) {
            return false
        }
        val changed = desiredRatio != reported || confirmedUnity != (reported == 1f)
        desiredRatio = reported
        confirmed = true
        return changed
    }

    /** Coalesce high-frequency pinch/drag bursts to at most 1 in-flight request + 1 latest tail. */
    fun enqueue(ratio: Float): Long? {
        if (!ratio.isFinite() || ratio<=0f) return null
        if (ratio==desiredRatio && (pending || confirmed)) return null
        hasRequestedZoom = true
        if (pending) {
            // Reversing to an already submitted target withdraws the obsolete
            // tail rather than scheduling the same CameraControl call twice.
            queuedRatio = ratio.takeUnless { it==submittedRatio }
            desiredRatio = ratio
            confirmed = false
            return null
        }
        return start(ratio)
    }

    fun takeQueued(): Float? {
        val next = queuedRatio
        queuedRatio = null
        return next
    }

    fun start(ratio: Float): Long {
        hasRequestedZoom = true
        desiredRatio = ratio
        submittedRatio=ratio
        confirmed = false
        pending = true
        return token.next()
    }

    /** Returns true if [id] was still current and updated state; false if stale. */
    fun complete(id: Long, ratio: Float, ok: Boolean): Boolean {
        if (!pending || submittedRatio!=ratio || !token.accepts(id)) return false
        submittedRatio=null
        pending = false
        confirmed = ok && ratio == desiredRatio && queuedRatio == null
        return true
    }

    /** Timeout invalidates the active token so any late callback is ignored. */
    fun timeout(): Boolean {
        if (!pending) return false
        token.next()
        submittedRatio=null
        queuedRatio = null
        pending = false
        confirmed = false
        return true
    }

    fun close() {
        token.close()
        submittedRatio=null
        queuedRatio = null
        pending = false
        dragging = false
        confirmed = false
    }

    fun atUnity(reported: Float?): Boolean =
        !dragging && rawMatchesFraming(reported, confirmedUnity, pending)
}

@Stable
internal class CameraLens(private val device: Camera, private val finder: PreviewView) {
    private val executor = ContextCompat.getMainExecutor(finder.context.applicationContext)
    private val focusToken=LensToken()
    private var fixedFocus:Boolean?=null
    private var focusTrigger=FocusTriggerKind.UNKNOWN
    private var knownFocusOptic:String?=null
    private var knownPhysicalTransitions:Long?=null
    private var ownsMeterRequest=false
    private var ownsAfTrigger=false
    fun setFixedFocus(value:Boolean?){setFocusCapability(value,focusTrigger,knownFocusOptic)}
    fun setFocusCapability(fixed:Boolean?,trigger:FocusTriggerKind,optic:String?,physicalTransitions:Long?=null){
        if(physicalTransitions!=null&&knownPhysicalTransitions?.let{physicalTransitions<it}==true)return
        val passedThroughAnother=physicalTransitions!=null&&knownPhysicalTransitions?.let{physicalTransitions>it}==true
        val changed=passedThroughAnother||(optic!=null&&knownFocusOptic!=null&&optic!=knownFocusOptic)
        val knownNoScan=fixed==true||trigger==FocusTriggerKind.CONTINUOUS_ONLY||trigger==FocusTriggerKind.NO_MANUAL_SCAN
        val invalidTrigger=knownNoScan&&ownsAfTrigger
        if(changed||invalidTrigger){
            // The old sensor's focus region/lock is not a new sensor's.
            // Invalidate once on a *positive* identity/capability change,
            // never on each zoom frame or a temporarily missing result.
            release();clearFilmSpot()
            com.argentroom.app.diagnostics.Diag.i("camera meter identityChanged=$changed oldTriggerRefused=$invalidTrigger")
        }
        if(optic!=null)knownFocusOptic=optic
        if(physicalTransitions!=null)knownPhysicalTransitions=physicalTransitions
        fixedFocus=fixed
        focusTrigger=trigger
    }
    private fun cancelOwnedMeter(){
        if(!ownsMeterRequest)return
        ownsMeterRequest=false
        ownsAfTrigger=false
        runCatching { device.cameraControl.cancelFocusAndMetering() }
    }
    /** UI timers clear their indicator only; CameraX owns timed 3A recovery.
     * A second cancel from a visual timeout can reset continuous AF again. */
    fun hideMeterIndicator(){
        point=null
        reading=FocusReading.METERED
    }
    private val exposureToken = LensToken()
    private val zoomTracker = ZoomCommandTracker(device.cameraInfo.zoomState.value?.zoomRatio)
    var point by mutableStateOf<Offset?>(null)
        private set
    private data class FilmPoint(val point:CameraFilmSpot,val zoom:Float,val width:Int,val height:Int)
    private var filmPoint by mutableStateOf<FilmPoint?>(null)
    fun clearFilmSpot(){filmPoint=null}
    fun currentFilmSpot():CameraFilmSpot?=filmPoint?.takeIf{
        finder.width==it.width&&finder.height==it.height&&confirmedRatio()==it.zoom
    }?.point
    fun filmSpotOffset():Offset?=currentFilmSpot()?.let{Offset(it.x*finder.width,it.y*finder.height)}
    var reading by mutableStateOf(FocusReading.METERED)
        private set
    var focusSequence by mutableIntStateOf(0)
        private set
    var exposure by mutableStateOf(readExposure())
        private set
    var settingExposure by mutableStateOf(false)
        private set
    var settingZoom by mutableStateOf(false)
        private set
    var zoomingGesture by mutableStateOf(false)
        private set
    private var meterDragging by mutableStateOf(false)
    fun updateMeterDrag(value: Boolean) { meterDragging = value }
    private var queuedExposure: Int? = null
    val adjusting: Boolean get() = settingZoom || settingExposure || zoomingGesture || meterDragging
    private val timer = Handler(Looper.getMainLooper())
    private val expireExposure = Runnable {
        if (settingExposure) {
            // Advance token so a late exposure future cannot overwrite state after timeout.
            exposureToken.next()
            queuedExposure = null
            settingExposure = false
            exposure = readExposure()
            issue = R.string.camera_drive_sensor_unavailable
        }
    }
    private val expireZoom = Runnable {
        if (zoomTracker.timeout()) {
            com.argentroom.app.diagnostics.Diag.w("zoom timeout ratio=$desiredZoom")
            syncZoomState()
            settingZoom = false
            issue = R.string.camera_drive_zoom_failed
        }
    }
    var issue by mutableStateOf<Int?>(null)
        private set

    private fun readExposure(): SensorExposure? = runCatching {
        val e = device.cameraInfo.exposureState
        if (!e.isExposureCompensationSupported) return null
        val range = e.exposureCompensationRange
        SensorExposure.read(e.exposureCompensationIndex, range.lower, range.upper, e.exposureCompensationStep.toFloat())
    }.getOrNull()

    fun consumeIssue() { issue = null }

    // Finder pinch input can arrive several times in one vsync. Combine those
    // packets before exposing Compose state and before calling CameraControl.
    // ZoomCommandTracker then limits slow HALs to one in-flight request + tail.
    private val pinchFrames=FinderZoomFrames()
    var reducedMotion=false
    private var followTarget:Float?=null
    private var lastStepMs=0L
    private var framePending=false
    private val followFrame=Runnable { advanceGesture() }
    private fun advanceGesture(){
        framePending=false
        val target=followTarget?:return
        val now=android.os.SystemClock.uptimeMillis()
        val next=if(reducedMotion)target else followZoom(desiredZoom,target,now-lastStepMs)
        lastStepMs=now
        zoom(next)
        if(next==target)followTarget=null
        else {
            framePending=true
            finder.postOnAnimation(followFrame)
        }
    }
    fun gestureZoom(value:Float){
        if(!value.isFinite() || value<=0f)return
        if(!zoomingGesture || reducedMotion){zoom(value);return}
        followTarget=value
        if(!framePending)advanceGesture()
    }
    private val presentPinch=Runnable { pinchFrames.drain()?.let(::gestureZoom) }
    fun previewPinch(value:Float) {
        if(pinchFrames.offer(value)) finder.postOnAnimation(presentPinch)
    }
    fun cancelPinchFrame(){finder.removeCallbacks(presentPinch);pinchFrames.cancel()}
    private fun finishPinchFrame(){
        finder.removeCallbacks(presentPinch)
        pinchFrames.drain()?.let(::zoom)
    }
    fun setZoomDragging(active: Boolean) {
        if(active && !zoomingGesture)lastStepMs=android.os.SystemClock.uptimeMillis()-12
        if(!active){
            finder.removeCallbacks(followFrame)
            framePending=false
            val last=followTarget
            followTarget=null
            last?.let(::zoom)
            finishPinchFrame()
        }
        zoomTracker.setDragging(active)
        zoomingGesture = active
    }

    fun atUnityZoom() = zoomTracker.atUnity(device.cameraInfo.zoomState.value?.zoomRatio)

    /** Read actual hardware state at shutter admission, not a prior composition frame. */
    fun confirmedRatio(): Float? = device.cameraInfo.zoomState.value?.zoomRatio?.takeIf {
        zoomTracker.confirmed && !zoomTracker.pending && !zoomTracker.dragging &&
            it.isFinite() && it > 0f && kotlin.math.abs(it - zoomTracker.desiredRatio) <= .0001f
    }

    /** Restore only the most recently acknowledged real hardware EV. */
    fun acknowledgedExposureEv(): Float? = runCatching {
        if(adjusting)return null
        val live=readExposure()?:return null
        val accepted=exposure?:return null
        live.ev.takeIf{live==accepted&&it.isFinite()}
    }.getOrNull()

    /** Freeze the actual acknowledged CameraX control AND a real preview
     * result. Nonzero exposure never transfers from a stale UI value alone. */
    fun confirmedNativeExposure(previewIndex: Int?): NativeExposureIntent? = runCatching {
        if (adjusting) return null
        val e = device.cameraInfo.exposureState
        if (!e.isExposureCompensationSupported) return freezeNativeExposure(exposure?.index,null,null,null,null)
        val step = e.exposureCompensationStep
        freezeNativeExposure(exposure?.index,e.exposureCompensationIndex,previewIndex,step.numerator,step.denominator)
    }.getOrNull()

    var desiredZoom by mutableFloatStateOf(zoomTracker.desiredRatio)
        private set
    var zoomConfirmed by mutableStateOf(zoomTracker.confirmed)
        private set

    private fun syncZoomState() {
        desiredZoom = zoomTracker.desiredRatio
        zoomConfirmed = zoomTracker.confirmed
    }

    fun observeZoom(reported: Float?) {
        if (zoomTracker.observeReported(reported)) syncZoomState()
    }

    fun setExposure(index: Int) {
        val before = exposure ?: return
        if (index !in before.first..before.last) return
        if (settingExposure) {
            queuedExposure = index
            return
        }
        if (!before.accepts(index)) return
        val token = exposureToken.next()
        settingExposure = true
        // One callback per setting, not one per touch packet. Accept late
        // sensor acknowledgements only until a newer request supersedes them.
        timer.removeCallbacks(expireExposure)
        timer.postDelayed(expireExposure, 2500L)
        fun finish(value: Int?) {
            if (!exposureToken.accepts(token)) return
            timer.removeCallbacks(expireExposure)
            settingExposure = false
            if (value == index) exposure = before.copy(index = index)
            else {
                exposure = readExposure()
                issue = R.string.camera_drive_sensor_unavailable
            }
            val next = queuedExposure
            queuedExposure = null
            if (next != null) setExposure(next)
        }
        runCatching {
            val task = device.cameraControl.setExposureCompensationIndex(index)
            task.addListener({ finish(runCatching { task.get() }.getOrNull()) }, executor)
        }.onFailure { finish(null) }
    }

    fun zoom(ratio: Float) {
        if (!ratio.isFinite() || ratio <= 0f) return
        if(ratio!=desiredZoom)clearFilmSpot()
        val token = zoomTracker.enqueue(ratio)
        syncZoomState()
        if (token == null) return
        dispatchZoom(token, ratio)
    }

    private fun dispatchZoom(token: Long, ratio: Float) {
        settingZoom = true
        timer.removeCallbacks(expireZoom)
        timer.postDelayed(expireZoom, 2500L)
        fun finish(ok: Boolean) {
            if (!zoomTracker.complete(token, ratio, ok)) return
            syncZoomState()
            timer.removeCallbacks(expireZoom)
            val tail = zoomTracker.takeQueued()
            if (tail != null) {
                val nextToken = zoomTracker.start(tail)
                syncZoomState()
                dispatchZoom(nextToken, tail)
                return
            }
            settingZoom = false
            if (!ok) {
                com.argentroom.app.diagnostics.Diag.w("zoom rejected ratio=$ratio")
                issue = R.string.camera_drive_zoom_failed
            }
        }
        runCatching {
            val task = device.cameraControl.setZoomRatio(ratio)
            task.addListener({
                finish(runCatching { task.get() }.isSuccess)
            }, executor)
        }.onFailure { finish(false) }
    }

    fun meter(at: Offset, hold: Boolean) {
        val w=finder.width;val h=finder.height
        if(w<=0||h<=0||!at.x.isFinite()||!at.y.isFinite()||at.x !in 0f..w.toFloat()||at.y !in 0f..h.toFloat())return
        val token = focusToken.next()
        val began=android.os.SystemClock.elapsedRealtime()
        point = at
        val z=confirmedRatio()
        filmPoint=if(w>0&&h>0&&z!=null&&at.x in 0f..w.toFloat()&&at.y in 0f..h.toFloat())
            FilmPoint(CameraFilmSpot(at.x/w,at.y/h,w.toFloat()/h),z,w,h) else null
        reading = FocusReading.SEARCHING
        focusSequence++
        var asksForAf=false
        fun result(ok: Boolean) {
            if (!focusToken.accepts(token)) return
            reading=meterOutcome(hold,ok,asksForAf)
            com.argentroom.app.diagnostics.Diag.i("camera meter request=$token asksAf=$asksForAf hold=$hold outcome=$reading elapsedMs=${android.os.SystemClock.elapsedRealtime()-began}")
            if(!ok)cancelOwnedMeter()
        }
        runCatching {
            val p = finder.meteringPointFactory.createPoint(at.x, at.y)
            val region=FocusMeteringAction.Builder(p,FocusMeteringAction.FLAG_AF).build()
            val supportsAfRegion=fixedFocus!=true && device.cameraInfo.isFocusMeteringSupported(region)
            asksForAf=supportsAfRegion && (focusTrigger==FocusTriggerKind.AUTO||focusTrigger==FocusTriggerKind.UNKNOWN)
            // CameraX 1.7's compatibility result can report success even
            // without AUTO mode. On a CAF-only optic keep the AF target
            // region but do not request a lock/trigger it cannot deliver.
            val useAfRegion=asksForAf||(supportsAfRegion&&focusTrigger==FocusTriggerKind.CONTINUOUS_ONLY)
            val threeA=(if(useAfRegion)FocusMeteringAction.FLAG_AF else 0) or
                FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB
            val request = FocusMeteringAction.Builder(p, threeA).apply {
                setLockingMode(if(asksForAf)FocusMeteringAction.FLAG_AF else 0)
                // CameraX 1.7.0 caps AF search at min(autoCancel, 5s).
                // Allow its full AF timeout and let the framework release it;
                // a UI timer must not abort a valid low-light focus search.
                if(hold)disableAutoCancel() else setAutoCancelDuration(6L,TimeUnit.SECONDS)
            }.build()
            if (!device.cameraInfo.isFocusMeteringSupported(request)) {
                result(false)
                return
            }
            val task = device.cameraControl.startFocusAndMetering(request)
            ownsMeterRequest=true
            ownsAfTrigger=asksForAf
            task.addListener({
                if (focusToken.accepts(token)) {
                    val reading = runCatching { task.get() }.getOrNull()
                    result(reading != null && (!asksForAf || reading.isFocusSuccessful))
                }
            }, executor)
        }.onFailure { result(false) }
    }

    fun expireSearch() {
        if (reading != FocusReading.SEARCHING) return
        focusToken.next()
        cancelOwnedMeter()
        reading = FocusReading.REJECTED
    }

    fun release() {
        focusToken.next()
        cancelOwnedMeter()
        point = null
        reading = FocusReading.METERED
    }

    fun close() {
        cancelPinchFrame()
        finder.removeCallbacks(followFrame)
        followTarget=null
        framePending=false
        timer.removeCallbacks(expireExposure)
        timer.removeCallbacks(expireZoom)
        clearFilmSpot()
        release()
        focusToken.close()
        zoomTracker.close()
        syncZoomState()
        queuedExposure = null
        exposureToken.close()
    }
}
