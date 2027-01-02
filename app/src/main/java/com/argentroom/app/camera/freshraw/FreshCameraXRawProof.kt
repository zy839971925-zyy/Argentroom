// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import android.graphics.ImageFormat
import android.graphics.Rect
import android.util.Size
import com.argentroom.app.camera.NativeDngSamples
import com.argentroom.app.camera.NativeRaw16InputStream
import com.argentroom.app.camera.nativeRaw16Extent
import com.argentroom.app.camera.nativeDirectRaw16Supported
import com.argentroom.app.camera.nativeBayerPattern
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.os.SystemClock
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.camera.maxraw.NativeExposureIntent
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

/**
 * Auto CameraX in-memory RAW callback avoids CameraX's cached disk DngCreator
 * (observed in 1.6.2 and 1.7.0). The default shutter and the dedicated
 * physical Camera2 routes are unchanged.
 *
 * The actual 1.7.0 public still callback is installed on ImageCapture.
 * [arm] precedes a single
 * capture. No reflection, restricted CameraX implementation APIs or latest
 * preview metadata. Device support for delivering the exact still result
 * through Camera2Interop must be verified before product enablement.
 */
internal class FreshCameraXRawProof(private val getCharacteristics: (String) -> C?) {
    private val frames = RawCaptureRendezvous<CameraCaptureSession, TotalCaptureResult>(
        clock = SystemClock::elapsedRealtimeNanos,
    )

    internal data class Shutter(
        val ticket: RawCaptureRendezvous.Ticket<CameraCaptureSession>,
        val logicalCameraId: String,
        // This is the *actual* configured RAW output binding, not the
        // picker intent or the physical lens currently used by preview.
        val boundPhysicalId: String?,
        val callbacks: FreshCaptureCallbackGate = FreshCaptureCallbackGate(),
    )

    private val activeShutter=AtomicReference<Shutter?>()

    internal data class Receipt(
        val logicalCameraId: String,
        val calibrationPhysicalId: String?,
        val observedActivePhysicalId: String?,
        val frame: Long,
        val sensorTimestamp: Long,
        val width: Int,
        val height: Int,
        val exposureTimeNs: Long,
        val sensitivityIso: Int,
        val focalMm: Float?,
        val cropRegion: Rect?,
        val exifOrientation: Int,
        val aeIndex: Int? = null,
        val pixelMode: Int? = null,
        val matchedRawSamples: Int = 0,
        val actualSensorExposure: NativeExposureIntent? = null,
    )

    internal sealed interface Outcome {
        data class Written(val stage: FreshDngStage.Complete, val receipt: Receipt) : Outcome
        data class Refused(val reason: String, val incomplete: FreshDngStage.Incomplete? = null) : Outcome
    }

    /** Rear-facing proof only. No claim of front-facing mirror metadata support. */
    fun arm(
        session: CameraCaptureSession,
        boundPhysicalId: String? = null,
        afterFrame: Long? = null,
        front: Boolean = false,
    ): Shutter? {
        if (front || (boundPhysicalId!=null && Build.VERSION.SDK_INT<28) || activeShutter.get()!=null)return null
        val id=runCatching{session.device.id}.getOrNull() ?: return null
        val ticket=frames.arm(session,afterFrame) ?: return null
        val shutter=Shutter(ticket,id,boundPhysicalId)
        if(!activeShutter.compareAndSet(null,shutter)){
            frames.close(ticket)
            return null
        }
        return shutter
    }

    @Suppress("DEPRECATION")
    private fun physicalResult(result:TotalCaptureResult,id:String):R? = when {
        Build.VERSION.SDK_INT >= 31 -> result.physicalCameraTotalResults[id]
        Build.VERSION.SDK_INT >= 28 -> result.physicalCameraResults[id]
        else -> null
    }

    /** CameraX 1.7.0's actual CaptureConfigAdapter registers this callback
     * specifically for the still request. Preview's legacy session callback
     * did NOT deliver the actual still result on the API35 AVD. Never feed
     * preview-as-still metadata and never submit Camera2 requests from it. */
    @androidx.annotation.OptIn(markerClass=[ExperimentalCamera2Interop::class])
    fun installStillObserver(builder:ImageCapture.Builder){
        builder.setInterop(Camera2Interop.forImageCapture { interop ->
            interop.setStillCaptureCallback(Executor { task -> task.run() },
                object:CameraCaptureSession.CaptureCallback(){
                    override fun onCaptureCompleted(session:CameraCaptureSession,request:Q,
                        result:TotalCaptureResult){
                        runCatching{observe(session,request,result)}.onFailure{
                            Diag.w("fresh still metadata callback unavailable: "+it.javaClass.simpleName)
                        }
                    }
                })
        })
    }

    private fun observe(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
        val shutter=activeShutter.get() ?: return
        val same=shutter.ticket.session === session
        Diag.i("fresh dedicated still callback frame="+result.frameNumber+" sameSession="+same)
        if (!same)return
        // The physical sensor's timestamp is authoritative for a physically
        // bound stream. Approximate-sync devices need not use the logical
        // sensor's timestamp for every underlying physical result.
        val frame=if(shutter.boundPhysicalId!=null)
            physicalResult(result,shutter.boundPhysicalId) ?: return else result
        val timestamp = frame.get(R.SENSOR_TIMESTAMP) ?: return
        // Prioritize actual still requests against many intervening preview
        // results. Exact timestamp and session, not this intent, decides.
        val intent = request.get(Q.CONTROL_CAPTURE_INTENT)
        val still = intent == Q.CONTROL_CAPTURE_INTENT_STILL_CAPTURE ||
            intent == Q.CONTROL_CAPTURE_INTENT_ZERO_SHUTTER_LAG
        frames.offer(session,timestamp,result.frameNumber,SystemClock.elapsedRealtimeNanos(),
            still,result,expectedTicket=shutter.ticket)
    }

    // The caller owns its explicit deadline/cancel UI. Close only this
    // ticket; a later result cannot use another shutter's metadata.
    fun cancel(shutter: Shutter) {
        val beforeRaw=shutter.callbacks.failBeforeRaw()
        frames.close(shutter.ticket)
        // If a writer already owns an ImageProxy, retain the single-flight
        // gate until that writer has safely closed it. The complete private
        // stage (if produced) can still be archived, never auto-published.
        if(beforeRaw) activeShutter.compareAndSet(shutter,null)
    }
    private fun closeTicket(shutter:Shutter){
        activeShutter.compareAndSet(shutter,null)
        frames.close(shutter.ticket)
    }
    fun sessionClosed(session: CameraCaptureSession) {
        activeShutter.get()?.takeIf{it.ticket.session===session}?.let{cancel(it)}
        frames.closeSession(session)
    }

    private data class Calibration(val characteristics: C,val result: R,
        val physical: String?,val observedActivePhysical: String?)

    private fun sameFrameCalibration(shutter: Shutter, result: TotalCaptureResult, ts: Long): Calibration? {
        val logical = getCharacteristics(shutter.logicalCameraId) ?: return null
        val active = if(Build.VERSION.SDK_INT>=29)
            result.get(R.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null
        val id=shutter.boundPhysicalId
        if(id==null){
            if(Build.VERSION.SDK_INT>=31&&result.cameraId!=shutter.logicalCameraId)return null
            // Logical RAW output uses the logical camera's documented
            // same-frame characteristics/metadata. An observed active
            // physical ID is NOT proof of the RAW sensor used by this stream.
            if(result.get(R.SENSOR_TIMESTAMP)!=ts)return null
            return Calibration(logical,result,null,active)
        }
        if(Build.VERSION.SDK_INT<28 || id !in logical.physicalCameraIds)return null
        val physical=physicalResult(result,id) ?: return null
        if(physical.get(R.SENSOR_TIMESTAMP)!=ts || physical.frameNumber!=result.frameNumber)return null
        if(Build.VERSION.SDK_INT>=31 && physical.cameraId!=id)return null
        val c=getCharacteristics(id) ?: return null
        return Calibration(c,physical,id,active)
    }

    /** Logical stream-map sizes are budgeting facts, not proof of one
     * physical lens/field. Multi-camera Auto deliberately remains eligible. */
    fun ordinaryBudgetSizes(logicalId:String):List<Pair<Int,Int>> = runCatching{
        val map=getCharacteristics(logicalId)?.get(C.SCALER_STREAM_CONFIGURATION_MAP)?:return@runCatching emptyList()
        (map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()+
            runCatching{map.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()}.getOrDefault(emptyList()))
            .map{it.width to it.height}.distinct()
    }.getOrDefault(emptyList())

    private fun supportedNormalRaw(c: C, r: R, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0 || w > 32768 || h > 32768 || w.toLong()*h>FRESH_AUTO_MAX_PIXELS) return false
        if (Build.VERSION.SDK_INT >= 31 &&
            r.get(R.SENSOR_PIXEL_MODE) == Q.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION) return false
        // Stream map + actual delivered image, not merely a boolean advertised
        // RAW capability. This proof is separate from the maximum mode session.
        val map=c.get(C.SCALER_STREAM_CONFIGURATION_MAP)?:return false
        return (map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()+
            runCatching{map.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()}.getOrDefault(emptyList()))
            .any{it.width==w&&it.height==h}
    }

    @ExperimentalGetImage
    private fun serialize(
        shutter: Shutter,
        imageProxy: ImageProxy,
        privateDirectory: File,
        cancelled: () -> Boolean = { false },
        rawStage:FreshPairStage?=null,
    ): Outcome {
        return try {
            if (cancelled()) return Outcome.Refused("cancelled-before-match")
            if (imageProxy.format != ImageFormat.RAW_SENSOR) return Outcome.Refused("not-sensor-raw")
            val image = imageProxy.image ?: return Outcome.Refused("no-native-image")
            val timestamp = imageProxy.imageInfo.timestamp
            if (timestamp <= 0 || image.timestamp != timestamp ||
                image.format != ImageFormat.RAW_SENSOR ||
                image.width != imageProxy.width || image.height != imageProxy.height
            ) return Outcome.Refused("image-identity")
            val orientation = when (imageProxy.imageInfo.rotationDegrees) {
                0 -> 1
                90 -> 6
                180 -> 3
                270 -> 8
                else -> return Outcome.Refused("orientation")
            }
            val match = frames.await(shutter.ticket, timestamp)
            if (match !is RawCaptureRendezvous.Match.Exact) {
                return Outcome.Refused((match as RawCaptureRendezvous.Match.Unavailable).reason.name)
            }
            val calibration = sameFrameCalibration(shutter, match.result, timestamp)
                ?: return Outcome.Refused("physical-calibration-unconfirmed")
            val c = calibration.characteristics
            val r = calibration.result
            if (!supportedNormalRaw(c, r, image.width, image.height)) return Outcome.Refused("stream-geometry")
            // Validate the contradictory OEM flag on this *same-frame* source,
            // not the currently active preview lens. Absent a true flag the
            // legacy Fresh path is unchanged, including its permissive shutter.
            val expectedActive=if(Build.VERSION.SDK_INT>=31 && r.get(R.SENSOR_RAW_BINNING_FACTOR_USED)==true){
                val mode=r.get(R.SENSOR_PIXEL_MODE)
                if(!com.argentroom.app.camera.ignoreSpuriousOrdinaryBinning(c,mode,true))
                    return Outcome.Refused("raw-binning")
                val full=Rect(0,0,image.width,image.height)
                val pre=c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)
                val crop=if(Build.VERSION.SDK_INT>=34)r.get(R.SCALER_RAW_CROP_REGION)else null
                val issue=com.argentroom.app.camera.ordinaryGeometryIssue(mode,false,crop,image.cropRect,full,pre,
                    c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE),allowActiveAreaCrop=true)
                if(issue!=null)return Outcome.Refused(issue)
                pre?.let{if(it.width()==image.width && it.height()==image.height)full else it}
                    ?.let{listOf(it.top,it.left,it.bottom,it.right)}
            }else null
            val exposure = r.get(R.SENSOR_EXPOSURE_TIME)?.takeIf { it > 0 } ?: return Outcome.Refused("exposure-missing")
            val iso = r.get(R.SENSOR_SENSITIVITY)?.takeIf { it > 0 } ?: return Outcome.Refused("iso-missing")
            // Use the exact backing RAW_SENSOR plane, including the
            // legal last-row layout that DngCreator.writeImage may reject.
            // Do not pass packed RAW10/12 or CameraX's cropped JPEG buffer.
            if(image.planes.size!=1)return Outcome.Refused("raw-plane-count")
            val plane=image.planes.single()
            if(!nativeRaw16Extent(image.width,image.height,plane.rowStride,
                    plane.pixelStride,plane.buffer.remaining().toLong()))
                return Outcome.Refused("raw-plane-layout")
            val cfa=nativeBayerPattern(c.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
                ?:return Outcome.Refused("unsupported-cfa")
            val samples=NativeDngSamples.fromPlane(plane.buffer,image.width,image.height,
                plane.rowStride,plane.pixelStride)
            val aeIndex=r.get(R.CONTROL_AE_EXPOSURE_COMPENSATION)
            val aeStep=c.get(C.CONTROL_AE_COMPENSATION_STEP)
            val actualCompensation=if(aeIndex!=null&&aeStep!=null)
                NativeExposureIntent.from(aeIndex,aeStep.numerator,aeStep.denominator)else null
            val receipt = Receipt(shutter.logicalCameraId, calibration.physical,
                calibration.observedActivePhysical, match.frame, timestamp,
                image.width, image.height, exposure, iso,
                r.get(R.LENS_FOCAL_LENGTH)?.takeIf { it.isFinite() && it > 0f },
                r.get(R.SCALER_CROP_REGION)?.let(::Rect), orientation,
                aeIndex,if(Build.VERSION.SDK_INT>=31)r.get(R.SENSOR_PIXEL_MODE)else null,
                samples.size,actualCompensation)
            val stage = FreshDngStageWriter.write(privateDirectory, cancelled = cancelled,
                reserve=rawStage?.let{stage->{stage.begin()}}) { out ->
                // One writer for one actual sensor result, never previous
                // shot metadata. Standard Android's direct/stream API only.
                com.argentroom.app.camera.calibratedDngCreator(c, r).use { creator ->
                    creator.setOrientation(orientation)
                    if(nativeDirectRaw16Supported(plane.buffer,image.width,image.height,
                            plane.rowStride,plane.pixelStride)){
                        creator.writeImage(out,image)
                    }else{
                        NativeRaw16InputStream(plane.buffer,image.width,image.height,
                            plane.rowStride,plane.pixelStride).use{
                            creator.writeInputStream(out,Size(image.width,image.height),it,0)
                        }
                    }
                }
            }
            when (stage) {
                is FreshDngStage.Complete -> {
                    if(!com.argentroom.app.camera.maxraw.verifyMaximumBayerDng(stage.file,
                        com.argentroom.app.camera.maxraw.RawSize(image.width,image.height),cfa))
                        Outcome.Refused("dng-geometry")
                    else if(!NativeDngSamples.verify(stage.file,image.width,image.height,samples,expectedActive))
                        Outcome.Refused("dng-samples")
                    else Outcome.Written(stage, receipt)
                }
                is FreshDngStage.Incomplete -> Outcome.Refused("stage-incomplete", stage)
            }
        } catch (_: OutOfMemoryError) {
            Outcome.Refused("memory")
        } catch (failure: Exception) {
            Outcome.Refused("native-capture-"+failure.javaClass.simpleName)
        } finally {
            closeTicket(shutter)
            // ImageProxy is the sole owner; never close the underlying Image
            // separately or hold it past the matched, synchronous write.
            runCatching { imageProxy.close() }
        }
    }

    /**
     * Call from the existing camera main-thread admission only. The executor
     * must be a background worker distinct from the session observer. The
     * companion callback is synchronous and gets real JPEG bytes only; no
     * file/JPEG publication, orientation rewrite or fallback is implied.
     * The caller must cancel an armed shutter at its existing deadline.
     */
    @ExperimentalGetImage
    fun start(
        capture: ImageCapture,
        shutter: Shutter,
        executor: Executor,
        privateDirectory: File,
        cancelled: () -> Boolean,
        companion: (ImageProxy) -> Unit,
        done: (Outcome) -> Unit,
        rawStage:FreshPairStage?=null,
        pairError:(()->Unit)?=null,
        started:(()->Unit)?=null,
        progress:((Int)->Unit)?=null,
    ) {
        if (capture.outputFormat != ImageCapture.OUTPUT_FORMAT_RAW_JPEG &&
            capture.outputFormat != ImageCapture.OUTPUT_FORMAT_RAW
        ) {
            if(shutter.callbacks.failBeforeRaw()){
                closeTicket(shutter)
                done(Outcome.Refused("not-raw-mode"))
            }
            return
        }
        try {
            capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureStarted(){started?.invoke()}
                override fun onCaptureProcessProgressed(progressValue:Int){progress?.invoke(progressValue)}
                override fun onCaptureSuccess(image: ImageProxy) {
                    if (image.format == ImageFormat.RAW_SENSOR) {
                        if(!shutter.callbacks.beginRaw()){
                            runCatching { image.close() }
                            return
                        }
                        val result=serialize(shutter, image, privateDirectory, cancelled, rawStage)
                        if(shutter.callbacks.completeRaw())done(result)
                    } else {
                        // Future product handoff must preserve original bytes,
                        // crop, mirror/EXIF, and the separate companion policy.
                        // Never pretend this JPEG is the requested RAW.
                        try {
                            if (!cancelled() && image.format == ImageFormat.JPEG &&
                                shutter.callbacks.beginCompanion())companion(image)
                        } finally { runCatching { image.close() } }
                    }
                }
                override fun onError(exception: ImageCaptureException) {
                    if(shutter.callbacks.failBeforeRaw()){
                        closeTicket(shutter)
                        done(Outcome.Refused("camerax-${exception.imageCaptureError}"))
                    }else pairError?.invoke()
                }
            })
        } catch (_: Exception) {
            if(shutter.callbacks.failBeforeRaw()){
                closeTicket(shutter)
                done(Outcome.Refused("camerax-start"))
            }
        }
    }
}
