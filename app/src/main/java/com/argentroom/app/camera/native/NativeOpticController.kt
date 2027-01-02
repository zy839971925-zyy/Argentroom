// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as M
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.MainThread
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.camera.freshraw.FreshPairStage
import androidx.annotation.RequiresApi
import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.rawDigestHex
import com.argentroom.app.camera.maxraw.syncMaximumRawDirectory
import com.argentroom.app.camera.maxraw.verifyMaximumBayerDng
import com.argentroom.app.diagnostics.Diag
import java.io.FileOutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class NativeOpticPhase { OPENING, CONFIGURING, READY, CAPTURING, WRITING, FAILED, CLOSING }
internal enum class NativeOpticFailure { OPEN, TUPLE, SESSION, TIMEOUT, FRAME, GEOMETRY, WRITE, QUEUE }
internal data class NativeOpticStatus(
    val phase:NativeOpticPhase=NativeOpticPhase.OPENING,
    val previewConfirmed:Boolean=false,
    val sourceOrientation:Int?=null,
    val actualFocalMm:Float?=null,
    val af:Int?=null,
    val ae:Int?=null,
    val awb:Int?=null,
    val started:Boolean=false,
    val trace:String?=null,
    val failure:NativeOpticFailure?=null,
    val retryTuple:Boolean=false,
    val failureDetail:String?=null,
    val lastQueued:Long?=null,
    val released:Boolean=false,
)

/** One explicit public physical-preview + still session. An independently
 * advertised ID is opened directly; a hidden child can only pin the two
 * physical output surfaces under its public parent. CameraX is not involved
 * in the native still metadata or file writer.
 *
 * All camera callbacks, one outstanding image + still result and the writer
 * share an owned Handler. UI may invalidate admission, but hardware ownership
 * is released exclusively after CameraDevice.onClosed (or synchronous open
 * rejection), with all images/readers and the writer finished.
 */
@RequiresApi(28)
internal class NativeOpticController private constructor(
    context:Context, val tuple:NativeOpticTuple, private val surface:Surface,
) {
    private val app=context.applicationContext
    private val manager=checkNotNull(app.getSystemService(CameraManager::class.java))
    private val main=Handler(Looper.getMainLooper())
    private val thread=HandlerThread("argent-native-optic").apply{start()}
    private val handler=Handler(thread.looper)
    private val mutable=MutableStateFlow(NativeOpticStatus())
    val state=mutable.asStateFlow()
    private val closeRequested=AtomicBoolean(false)
    private var opening=false
    private var device:CameraDevice?=null
    private var session:CameraCaptureSession?=null
    private var reader:ImageReader?=null
    private var characteristics:C?=null
    private var parentCharacteristics:C?=null
    private var configured=false
    private var stopping=false
    private var delivered=false
    private var previewUpdated=0L
    private val generation=nextGeneration.incrementAndGet()

    private data class Flight(
        val trace:String, val files:SpCameraCaptureFiles, var recipe:SpCameraRecipe, val orientation:Int,
        val appOnly:Boolean, val reviewToken:Long,
        var captureResult:R?=null, var image:Image?=null, var parentFrame:Long=-1, var submitted:Boolean=false,var completedFile:Boolean=false,
        var stage:String="waiting_frame",
    )
    private var flight:Flight?=null
    private val generationTag="generation=$generation"
    private fun safeId(id:String?)=diagnosticOpticId(id)?:"unknown"
    private fun log(message:String) = runCatching {
        Diag.i("native-optic $generationTag parent=${safeId(tuple.route.parent)} child=${safeId(tuple.route.child)} $message")
    }

    companion object {
        private val nextGeneration=java.util.concurrent.atomic.AtomicLong()
        @MainThread fun start(context:Context,tuple:NativeOpticTuple,surface:Surface):NativeOpticController? {
            if(!surface.isValid)return null
            val controller=NativeOpticController(context,tuple,surface)
            if(!NativeOpticOwnership.acquire(controller)){
                controller.thread.quitSafely();return null
            }
            controller.handler.post(controller::open)
            return controller
        }
    }

    // Opening is asynchronous, including the possibility of a late onOpened
    // after the screen has already left. Never "free" the owner on a timer.
    @SuppressLint("MissingPermission")
    private fun open(){
        if(closeRequested.get()){stop();return}
        try{
            val route=tuple.route
            check(route.parent in manager.cameraIdList)
            val parent=manager.getCameraCharacteristics(route.parent)
            check(if(route.child==null)parent.physicalCameraIds.isEmpty() else route.child in parent.physicalCameraIds)
            val source=if(route.child==null)parent else manager.getCameraCharacteristics(route.child)
            check(source.get(C.LENS_FACING)==M.LENS_FACING_BACK)
            val map=checkNotNull(source.get(C.SCALER_STREAM_CONFIGURATION_MAP))
            val normal=map.getOutputSizes(tuple.format.imageFormat)?.toList().orEmpty()
            val high=runCatching{map.getHighResolutionOutputSizes(tuple.format.imageFormat)?.toList().orEmpty()}.getOrDefault(emptyList())
            check(tuple.image in normal+high && tuple.preview in map.getOutputSizes(android.view.SurfaceHolder::class.java)?.toList().orEmpty())
            if(tuple.format==NativeOpticFormat.RAW){
                check(nativeBayerPattern(source.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))==tuple.route.bayer && tuple.route.bayer!=null)
                check(tuple.image in nativeDngNormalSizes(source,normal+high))
            }
            val turn=source.get(C.SENSOR_ORIENTATION)
            check(turn in listOf(0,90,180,270))
            parentCharacteristics=parent;characteristics=source
            mutable.update{it.copy(sourceOrientation=turn)}
            opening=true
            log("open requested format=${tuple.format} still=${tuple.image} preview=${tuple.preview}")
            manager.openCamera(route.parent,object:CameraDevice.StateCallback(){
                override fun onOpened(opened:CameraDevice){
                    opening=false;device=opened
                    if(stopping||closeRequested.get()){stop();return}
                    configure(opened)
                }
                override fun onDisconnected(closed:CameraDevice){
                    opening=false;device=closed
                    fail(NativeOpticFailure.SESSION,!configured)
                }
                override fun onError(closed:CameraDevice,error:Int){
                    opening=false;device=closed
                    log("camera-device-error=$error")
                    fail(if(configured) NativeOpticFailure.SESSION else NativeOpticFailure.OPEN,!configured)
                }
                override fun onClosed(closed:CameraDevice){
                    if(device===closed){device=null}
                    opening=false
                    if(!stopping)mutable.update{it.copy(phase=NativeOpticPhase.FAILED,failure=NativeOpticFailure.SESSION,retryTuple=!configured)}
                    stopping=true
                    // A device may terminate requests without still callbacks.
                    // Preserve a completed file, discard only an unexposed claim.
                    flight?.let{abortFlight(it,NativeOpticFailure.SESSION)}
                    finishReleased()
                }
            },handler)
            handler.postDelayed({
                if(opening&&!stopping)fail(NativeOpticFailure.TIMEOUT,true)
            },12_000)
        }catch(e:Exception){
            opening=false;log("open-refused ${e.javaClass.simpleName}")
            fail(NativeOpticFailure.OPEN,true)
        }catch(e:OutOfMemoryError){
            opening=false;fail(NativeOpticFailure.OPEN,true)
        }
    }

    private fun configure(opened:CameraDevice){
        try{
            mutable.update{it.copy(phase=NativeOpticPhase.CONFIGURING)}
            val images=ImageReader.newInstance(tuple.image.width,tuple.image.height,tuple.format.imageFormat,2)
            reader=images
            images.setOnImageAvailableListener({source->
                try{
                    val image=source.acquireNextImage()
                    if(image!=null)onImage(image)
                }catch(e:Exception){
                    log("reader-error ${e.javaClass.simpleName}")
                    if(!stopping)fail(NativeOpticFailure.FRAME,false)
                }
            },handler)
            val preview=OutputConfiguration(surface)
            val still=OutputConfiguration(images.surface)
            tuple.route.child?.let{preview.setPhysicalCameraId(it);still.setPhysicalCameraId(it)}
            opened.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                listOf(preview,still),java.util.concurrent.Executor{handler.post(it)},object:CameraCaptureSession.StateCallback(){
                    override fun onConfigured(s:CameraCaptureSession){
                        if(stopping||closeRequested.get()||device!==opened){s.close();stop();return}
                        session=s
                        try{
                            val request=builder(CameraDevice.TEMPLATE_PREVIEW,surface).build()
                            s.setRepeatingRequest(request,previewCallback,handler)
                        }catch(e:Exception){
                            log("preview-refused ${e.javaClass.simpleName}");fail(NativeOpticFailure.TUPLE,true)
                        }
                    }
                    override fun onConfigureFailed(s:CameraCaptureSession){
                        s.close();log("two-output-session-refused");fail(NativeOpticFailure.TUPLE,true)
                    }
                }))
            handler.postDelayed({
                if(!configured&&!stopping)fail(NativeOpticFailure.TIMEOUT,true)
            },10_000)
        }catch(e:Exception){
            log("configure-refused ${e.javaClass.simpleName}");fail(NativeOpticFailure.TUPLE,true)
        }catch(e:OutOfMemoryError){fail(NativeOpticFailure.TUPLE,true)}
    }

    private fun builder(template:Int,target:Surface):Q.Builder {
        val camera=checkNotNull(device)
        val child=tuple.route.child
        val b=if(child==null)camera.createCaptureRequest(template) else camera.createCaptureRequest(template,setOf(child))
        b.addTarget(target)
        val parent=checkNotNull(parentCharacteristics)
        val c=checkNotNull(characteristics)
        fun <T> optional(key:Q.Key<T>,value:T){
            // Physical control overrides are legal only if explicitly
            // advertised. Request defaults on a different HAL remain intact.
            if(child!=null&&parent.availablePhysicalCameraRequestKeys?.contains(key)==true)
                runCatching{b.setPhysicalCameraKey(key,value,child)}
            else if(parent.availableCaptureRequestKeys?.contains(key)==true)runCatching{b.set(key,value)}
        }
        optional(Q.CONTROL_ENABLE_ZSL,false)
        if(template==CameraDevice.TEMPLATE_STILL_CAPTURE&&tuple.format==NativeOpticFormat.RAW&&
            c.get(C.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES)?.contains(M.STATISTICS_LENS_SHADING_MAP_MODE_ON)==true)
            optional(Q.STATISTICS_LENS_SHADING_MAP_MODE,M.STATISTICS_LENS_SHADING_MAP_MODE_ON)
        val afModes=c.get(C.CONTROL_AF_AVAILABLE_MODES)
        if(afModes?.contains(M.CONTROL_AF_MODE_CONTINUOUS_PICTURE)==true)
            optional(Q.CONTROL_AF_MODE,M.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        // Ordinary map only, never CROPPED_RAW or MAXIMUM_RESOLUTION.
        if(Build.VERSION.SDK_INT>=31) optional(Q.SENSOR_PIXEL_MODE,M.SENSOR_PIXEL_MODE_DEFAULT)
        return b
    }

    @Suppress("DEPRECATION")
    private fun sourceResult(result:TotalCaptureResult):R? {
        val child=tuple.route.child
        if(Build.VERSION.SDK_INT>=31&&result.cameraId!=tuple.route.parent)return null
        if(child==null)return result
        val actual=if(Build.VERSION.SDK_INT>=31)result.physicalCameraTotalResults[child]
            ?.takeIf{it.cameraId==child} else result.physicalCameraResults[child]
        return actual?.takeIf{it.frameNumber==result.frameNumber}
    }

    @Suppress("DEPRECATION")
    private fun physicalResultsIds(result:TotalCaptureResult):String=
        (if(Build.VERSION.SDK_INT>=31)result.physicalCameraTotalResults.keys else result.physicalCameraResults.keys)
            .take(16).joinToString(","){safeId(it)}

    private val previewCallback=object:CameraCaptureSession.CaptureCallback(){
        override fun onCaptureCompleted(s:CameraCaptureSession,request:Q,result:TotalCaptureResult){
            if(stopping||s!==session)return
            val source=sourceResult(result)
            val focal=source?.get(R.LENS_FOCAL_LENGTH)?.takeIf{it.isFinite()&&it>0f}
            val confirmed=source!=null && !nativeFocalContradicts(tuple.route.focalChoices,focal)
            val now=SystemClock.elapsedRealtime()
            // No per-frame logging or state/recomposition. First frame
            // establishes the working session, independently of 3A state.
            if(!configured){
                configured=true
                log("preview-frame bound=$confirmed focal=$focal format=${tuple.format}")
                mutable.update{it.copy(phase=NativeOpticPhase.READY)}
            }
            if(now-previewUpdated<250L&&mutable.value.previewConfirmed==confirmed)return
            previewUpdated=now
            mutable.update{it.copy(previewConfirmed=confirmed,
                actualFocalMm=focal.takeIf{confirmed},
                af=source?.get(R.CONTROL_AF_STATE),ae=source?.get(R.CONTROL_AE_STATE),
                awb=source?.get(R.CONTROL_AWB_STATE))}
        }
    }

    /** A new native shutter is a still exposure, not a stream restart.
     * Metadata and source are frozen before request. AF/AE convergence and
     * optional preview physical receipt do not prevent a real still request. */
    @MainThread fun take(recipe:SpCameraRecipe,choice:CameraSaveChoice,deviceRotation:Int):Boolean{
        if(choice==CameraSaveChoice.REVIEW||closeRequested.get()||SpCameraDevelop.shots.value.count{it.phase.inProgress}>=CAMERA_QUEUE_LIMIT)return false
        val evidence=recipe.shotSettings?:return false
        val trace=newCaptureTrace()
        // A 3A metadata refresh alone must not swallow the user's shutter.
        while(true){
            val previous=mutable.value
            if(previous.phase!=NativeOpticPhase.READY||previous.released)return false
            if(mutable.compareAndSet(previous,previous.copy(phase=NativeOpticPhase.CAPTURING,started=false,trace=trace,failure=null,failureDetail=null,lastQueued=null)))break
        }
        val review=CameraReviewAttempts.arm()
        val raw=tuple.format==NativeOpticFormat.RAW
        handler.post{
            if(stopping||closeRequested.get()||flight!=null||session==null){
                log("trace=$trace rejected-before-request")
                fail(NativeOpticFailure.SESSION,false);return@post
            }
            var files:SpCameraCaptureFiles?=null
            var stage="freeze_settings"
            try{
                val c=checkNotNull(characteristics)
                val exif=checkNotNull(nativeRearExif(checkNotNull(c.get(C.SENSOR_ORIENTATION)),deviceRotation))
                val focal=tuple.route.focalChoices.singleOrNull()
                val optic=RequestedOpticReceipt(safeId(tuple.route.parent),tuple.route.child?.let(::safeId),
                    tuple.route.parent.takeIf{mutable.value.previewConfirmed}?.let(::safeId),
                    tuple.route.child?.takeIf{mutable.value.previewConfirmed}?.let(::safeId),
                    tuple.route.child?.takeIf{mutable.value.previewConfirmed}?.let(::safeId))
                val settings=evidence.forShutter(kotlin.random.Random.nextInt(1,1000000)).copy(
                    shutterEvidence=CameraShutterEvidence(if(raw)CapturePlanRoute.NATIVE_OPTIC_RAW else CapturePlanRoute.NATIVE_JPEG,
                        raw,false,1f,1f,tuple.route.equivalentMm,
                        tuple.route.equivalentMm.takeIf{mutable.value.previewConfirmed},mutable.value.actualFocalMm,
                        null,strictRaw=raw,requestedOptic=optic,trace=trace),
                    rawFraming=if(raw) CameraRawFraming(1f,listOf(tuple.image.width to tuple.image.height),focal,
                        strictFocalMatch=true,expectedOrientation=exif) else CameraRawFraming())
                val frozen=recipe.copy(shotSettings=settings,checkRawMeter=false)
                stage="claim_original"
                files=SpCameraStorage.newCapture(app)
                CameraReviewAttempts.bind(review,files.dng.name)
                // Dedicated RAW recovery uses exactly the configured size.
                val admission=SpCameraDevelop.shutterRequest(frozen,raw,choice==CameraSaveChoice.APP_ONLY,raw)
                stage="admission"
                files.recordNativeShutter(admission)
                val pending=Flight(trace,files,frozen,exif,choice==CameraSaveChoice.APP_ONLY,review)
                flight=pending
                val r=checkNotNull(reader)
                val request=builder(CameraDevice.TEMPLATE_STILL_CAPTURE,r.surface)
                if(!raw){
                    // JPEG HAL may rotate pixels or report standard EXIF
                    // orientation. Preserve the original encoded bytes.
                    val degrees=when(exif){6->90;3->180;8->270;else->0}
                    request.set(Q.JPEG_ORIENTATION,degrees)
                }
                request.setTag(trace)
                stage="submit_still"
                checkNotNull(session).capture(request.build(),stillCallback(pending),handler)
                pending.submitted=true
                log("trace=$trace request format=${tuple.format} previewConfirmed=${mutable.value.previewConfirmed} af=${mutable.value.af} ae=${mutable.value.ae} awb=${mutable.value.awb}")
                handler.postDelayed({
                    if(flight===pending){fail(NativeOpticFailure.TIMEOUT,false)}
                },CAPTURE_CALLBACK_TIMEOUT_MS)
            }catch(e:Exception){
                log("trace=$trace prepare-refused stage=$stage error=${e.javaClass.simpleName}")
                files?.discardUncapturedShutter()
                fail(if(stage=="submit_still")NativeOpticFailure.SESSION else NativeOpticFailure.WRITE,false)
            }catch(e:OutOfMemoryError){files?.discardUncapturedShutter();fail(NativeOpticFailure.WRITE,false)}
        }
        return true
    }

    private fun stillCallback(pending:Flight)=object:CameraCaptureSession.CaptureCallback(){
        private fun owns(s:CameraCaptureSession,request:Q)=flight===pending&&s===session&&request.tag==pending.trace&&!stopping
        override fun onCaptureStarted(s:CameraCaptureSession,request:Q,timestamp:Long,frameNumber:Long){
            if(!owns(s,request))return
            mutable.update{it.copy(started=true)}
        }
        override fun onCaptureCompleted(s:CameraCaptureSession,request:Q,result:TotalCaptureResult){
            if(!owns(s,request))return
            val source=sourceResult(result)
            if(source==null){
                val available=physicalResultsIds(result)
                log("trace=${pending.trace} same-frame-physical-result-missing parentFrame=${result.frameNumber} available=$available")
                fail(NativeOpticFailure.FRAME,false);return
            }
            pending.parentFrame=result.frameNumber;pending.captureResult=source
            rendezvous(pending)
        }
        override fun onCaptureFailed(s:CameraCaptureSession,request:Q,failure:CaptureFailure){
            if(!owns(s,request))return
            log("trace=${pending.trace} still-failed reason=${failure.reason} captured=${failure.wasImageCaptured()}")
            fail(NativeOpticFailure.FRAME,false)
        }
        override fun onCaptureBufferLost(s:CameraCaptureSession,request:Q,target:Surface,frameNumber:Long){
            if(owns(s,request)&&target==reader?.surface)fail(NativeOpticFailure.FRAME,false)
        }
    }

    private fun onImage(image:Image){
        val pending=flight
        if(stopping||pending==null){image.close();return}
        val expected=pending.captureResult?.get(R.SENSOR_TIMESTAMP)
        if(expected!=null&&expected!=image.timestamp){image.close();return}
        pending.image?.close()
        pending.image=image
        rendezvous(pending)
    }
    private fun rendezvous(pending:Flight){
        val image=pending.image?:return
        val result=pending.captureResult?:return
        if(!nativeSameFrame(pending.parentFrame,result.frameNumber,result.get(R.SENSOR_TIMESTAMP),image.timestamp,
                tuple.format.imageFormat,image.format,tuple.image.width,tuple.image.height,image.width,image.height)){
            log("trace=${pending.trace} discarded-mismatched-buffer frameMatch=${result.frameNumber==pending.parentFrame} "+
                "timestampMatch=${result.get(R.SENSOR_TIMESTAMP)==image.timestamp} actual=${image.width}x${image.height} format=${image.format}")
            pending.image=null;image.close()
            return
        }
        pending.image=null
        mutable.update{it.copy(phase=NativeOpticPhase.WRITING)}
        val raw=tuple.format==NativeOpticFormat.RAW
        try{
            val focal=result.get(R.LENS_FOCAL_LENGTH)?.takeIf{it.isFinite()&&it>0f}
            if(nativeFocalContradicts(tuple.route.focalChoices,focal)){
                // A positive contradictory same-frame focal report must not
                // become the expected focal of an independently calibrated
                // physical sensor. Missing optional metadata is not treated
                // as a contradiction; the normal DNG writer still validates.
                log("trace=${pending.trace} physical-focal-conflict actual=$focal listed=${tuple.route.focalChoices}")
                image.close();fail(NativeOpticFailure.FRAME,false);return
            }
            if(raw){
                pending.stage="ordinary_geometry"
                val pixelMode=if(Build.VERSION.SDK_INT>=31)result.get(R.SENSOR_PIXEL_MODE)else null
                val binning=if(Build.VERSION.SDK_INT>=31)result.get(R.SENSOR_RAW_BINNING_FACTOR_USED)else null
                val crop=if(Build.VERSION.SDK_INT>=34)result.get(R.SCALER_RAW_CROP_REGION)else null
                val sensor=checkNotNull(characteristics)
                val pre=sensor.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)
                val pixel=sensor.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val buffer=Rect(0,0,image.width,image.height)
                val imageCrop=image.cropRect
                val spuriousBinning=ignoreSpuriousOrdinaryBinning(sensor,pixelMode,binning)
                val reason=ordinaryGeometryIssue(pixelMode,if(spuriousBinning)false else binning,crop,imageCrop,buffer,pre,pixel,allowActiveAreaCrop=true)
                log("trace=${pending.trace} geometry=${reason?:"ok"} mode=$pixelMode binning=$binning spuriousFlag=$spuriousBinning "+
                    "rawCrop=$crop bufferCrop=$imageCrop pre=$pre pixels=$pixel actual=${image.width}x${image.height} "+
                    "iso=${result.get(R.SENSOR_SENSITIVITY)} exposureNs=${result.get(R.SENSOR_EXPOSURE_TIME)}")
                if(reason!=null){
                    pending.stage=reason
                    image.close()
                    // A single rejected RAW does not invalidate a working preview or
                    // submit another exposure. The photographer controls the next shot.
                    abortFlight(pending,NativeOpticFailure.GEOMETRY)
                    mutable.update{it.copy(phase=NativeOpticPhase.READY,started=false,
                        failure=NativeOpticFailure.GEOMETRY,
                        failureDetail="${reason} · ${buffer.width()}×${buffer.height()} · pixelMode=$pixelMode · binning=$binning")}
                    if(closeRequested.get())stop()
                    return
                }
                // The complete pixel-array buffer may legitimately mark
                // only its calibrated active area as valid. Keep the full
                // plane; independently require the DNG to encode that exact
                // ActiveArea whenever this narrow geometry exception is used.
                val activeArea=when {
                    // AOSP DngCreator normalizes a pre-correction-only frame's origin.
                    // Cross-check the actual emitted ActiveArea as well as the CFA and
                    // sampled pixels before admitting the contradictory HAL flag.
                    spuriousBinning && pre!=null && pre.width()==buffer.width() && pre.height()==buffer.height()->buffer
                    spuriousBinning && pre!=null->pre
                    imageCrop!=buffer->imageCrop
                    else->null
                }?.let{listOf(it.top,it.left,it.bottom,it.right)}
                writeRaw(pending,result,image,activeArea)
                pending.completedFile=true
                val native=focal?.let{
                    CameraNativeEvidence(CaptureExtent(image.width,image.height),tuple.route.parent,tuple.route.child,
                        image.timestamp,it,pixelMode,false,pending.orientation)
                }
                val settings=checkNotNull(pending.recipe.shotSettings)
                pending.recipe=pending.recipe.copy(shotSettings=settings.copy(nativeCapture=native,
                    rawFraming=settings.rawFraming.copy(expectedFocalMm=focal?:settings.rawFraming.expectedFocalMm)))
            } else {
                val written=writeJpeg(pending,image)
                pending.completedFile=true
                val jpegEvidence=runCatching{
                    CameraNativeJpegEvidence(CaptureExtent(image.width,image.height),written.first,
                        tuple.route.parent,tuple.route.child,result.frameNumber,focal,written.second)
                }.getOrNull()
                pending.recipe=pending.recipe.copy(shotSettings=pending.recipe.shotSettings?.copy(nativeJpegCapture=jpegEvidence))
            }
            log("trace=${pending.trace} same-frame=true frame=${result.frameNumber} source=${safeId(tuple.route.sensor)} focal=$focal actual=${image.width}x${image.height} format=${tuple.format}")
            image.close()
            pending.stage="develop_queue"
            val id=SpCameraDevelop.submit(app,pending.files,pending.recipe,raw,pending.appOnly,dedicatedRawOnly=raw)
            flight=null
            mutable.update{it.copy(phase=NativeOpticPhase.READY,lastQueued=id,started=false,
                failure=if(id==null)NativeOpticFailure.QUEUE else null)}
            if(closeRequested.get())stop()
        }catch(e:Exception){
            image.close();log("trace=${pending.trace} writer-refused stage=${pending.stage} error=${e.javaClass.simpleName} at=${e.stackTrace.firstOrNull()?.lineNumber}")
            fail(if(pending.stage=="ordinary_geometry")NativeOpticFailure.GEOMETRY else NativeOpticFailure.WRITE,false)
        }catch(e:OutOfMemoryError){
            image.close();fail(NativeOpticFailure.WRITE,false)
        }
    }

    private fun writeRaw(pending:Flight,result:R,image:Image,expectedActiveArea:List<Int>?){
        pending.stage="raw16_layout"
        check(image.format==ImageFormat.RAW_SENSOR&&image.planes.size==1)
        val plane=image.planes.single()
        val available=plane.buffer.remaining().toLong()
        log("trace=${pending.trace} raw16 stride=${plane.rowStride} pixelStride=${plane.pixelStride} available=$available")
        check(nativeRaw16Extent(image.width,image.height,plane.rowStride,plane.pixelStride,available))
        val imageSamples=NativeDngSamples.fromPlane(plane.buffer,image.width,image.height,plane.rowStride,plane.pixelStride)
        val size=RawSize(image.width,image.height)
        val target=MaxRawStaging(pending.files.dng,::syncMaximumRawDirectory,pending.files.nativePublisher())
        val c=checkNotNull(characteristics)
        val pattern=checkNotNull(nativeBayerPattern(c.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)))
        target.begin()
        pending.stage="dng_creator"
        val digest=MessageDigest.getInstance("SHA-256")
        FileOutputStream(target.part).use{file->
            val bytes=DigestOutputStream(file,digest)
            com.argentroom.app.camera.calibratedDngCreator(c,result).use{writer->
                writer.setOrientation(pending.orientation)
                if(nativeDirectRaw16Supported(plane.buffer,image.width,image.height,plane.rowStride,plane.pixelStride)){
                    writer.writeImage(bytes,image)
                    log("trace=${pending.trace} dng-transport=direct")
                }else{
                    // Android's legal last-row extent or unusual pixel
                    // spacing may be refused by DngCreator's direct path.
                    NativeRaw16InputStream(plane.buffer,image.width,image.height,plane.rowStride,plane.pixelStride).use{
                        writer.writeInputStream(bytes,tuple.image,it,0)
                    }
                    log("trace=${pending.trace} dng-transport=packed-row-stream")
                }
            }
            bytes.flush();file.fd.sync()
        }
        // Independent actual DNG dimensions, CFA, payload extent. A wrong
        // calibration or corrupt layout cannot be sealed as a usable original.
        pending.stage="dng_structure"
        check(verifyMaximumBayerDng(target.part,size,pattern))
        pending.stage="dng_samples"
        check(NativeDngSamples.verify(target.part,size.width,size.height,imageSamples,expectedActiveArea)) { "DNG sample/active area mismatch" }
        log("trace=${pending.trace} raw-samples-matched=${imageSamples.size} activeAreaChecked=${expectedActiveArea!=null}")
        pending.stage="raw_seal"
        target.sealVerified(size,digest.digest().rawDigestHex())
        pending.stage="raw_publish"
        target.publish()
    }
    private fun writeJpeg(pending:Flight,image:Image):Pair<CaptureExtent,Int>{
        pending.stage="jpeg_layout"
        check(image.format==ImageFormat.JPEG&&image.planes.size==1)
        val buffer=image.planes.single().buffer.duplicate()
        check(buffer.remaining()>=4)
        val index=buffer.position()
        check((buffer.get(index).toInt() and 255)==255 && (buffer.get(index+1).toInt() and 255)==216)
        // Reuse the already-reviewed durable single-file writer. The new
        // explicit native JPEG plan grants only JPEG recovery, never a RAW
        // pair or an automatic print after a crash.
        val stage=FreshPairStage(pending.files.jpeg.canonicalFile,FreshPairStage.Kind.JPEG,::syncMaximumRawDirectory,pending.files.nativePublisher())
        val part=stage.begin()
        pending.stage="jpeg_writer"
        val digest=MessageDigest.getInstance("SHA-256")
        FileOutputStream(part).use{file->
            val hashing=DigestOutputStream(file,digest)
            val bytes=ByteArray(32768)
            while(buffer.hasRemaining()){val n=minOf(bytes.size,buffer.remaining());buffer.get(bytes,0,n);hashing.write(bytes,0,n)}
            hashing.flush();file.fd.sync()
        }
        pending.stage="jpeg_bounds_decode"
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(part.absolutePath,bounds)
        check((bounds.outWidth==image.width&&bounds.outHeight==image.height)||
                (bounds.outWidth==image.height&&bounds.outHeight==image.width))
        val small=BitmapFactory.decodeFile(part.absolutePath,BitmapFactory.Options().apply{inSampleSize=8})
        check(small!=null);small.recycle()
        // Preserve the camera's encoded original and genuine EXIF (the HAL
        // may rotate samples instead of using EXIF). Never re-encode JPEG.
        val exif=ExifInterface(part)
        val actualOrientation=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
        check(actualOrientation in setOf(0,1,3,6,8))
        val proof=FreshPairStage.Proof(image.timestamp,bounds.outWidth,bounds.outHeight,
            if(actualOrientation==0)1 else actualOrientation,part.length(),digest.digest().rawDigestHex())
        pending.stage="jpeg_seal"
        stage.sealFromWriter(part,proof)
        pending.stage="jpeg_publish"
        stage.publishWriter()
        return CaptureExtent(bounds.outWidth,bounds.outHeight) to actualOrientation
    }

    private fun abortFlight(pending:Flight,failure:NativeOpticFailure){
        if(flight!==pending)return
        flight=null;pending.image?.close();pending.image=null
        val raw=tuple.format==NativeOpticFormat.RAW
        val file=if(raw)pending.files.dng else pending.files.jpeg
        if(pending.completedFile&&file.isFile&&file.length()>0)runCatching{
            SpCameraDevelop.retainLateOriginal(app,pending.files,pending.recipe,raw)
        }else pending.files.discardUncapturedShutter()
        log("trace=${pending.trace} stopped failure=$failure")
    }

    private fun fail(reason:NativeOpticFailure,retryTuple:Boolean){
        if(delivered)return
        flight?.let{abortFlight(it,reason)}
        mutable.update{it.copy(phase=NativeOpticPhase.FAILED,failure=reason,retryTuple=retryTuple,started=false)}
        stop()
    }
    @MainThread fun close(){
        if(!closeRequested.compareAndSet(false,true))return
        handler.post{
            // A still already issued can finish without this UI. Bounded by
            // the same real-callback deadline, never issue a new exposure.
            if(flight?.submitted!=true)stop()
        }
    }
    private fun stop(){
        if(delivered)return
        stopping=true
        if(mutable.value.phase!=NativeOpticPhase.FAILED)mutable.update{it.copy(phase=NativeOpticPhase.CLOSING)}
        session?.let{active->
            // Camera2 must stop producing preview buffers before its surface
            // leaves composition. No additional still is ever submitted.
            runCatching{active.stopRepeating()};runCatching{active.close()}
        };session=null
        device?.let{runCatching{it.close()}}
        finishReleased()
    }
    private fun finishReleased(){
        if(delivered||opening||device!=null||flight!=null)return
        delivered=true
        try{reader?.close()}finally{
            reader=null;characteristics=null;parentCharacteristics=null
            log("device-and-writer-released")
            mutable.update{it.copy(released=true)}
            main.post{NativeOpticOwnership.released(this)}
            thread.quitSafely()
        }
    }
}
