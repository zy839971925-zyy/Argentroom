// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import android.os.Build
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageCapture
import com.argentroom.app.camera.SpCameraCaptureResult
import com.argentroom.app.camera.SpCameraCaptureResult.Input
import com.argentroom.app.camera.SpCameraCaptureResult.SavedImage
import java.io.File
import java.util.concurrent.Executor

/** Private same-shutter transaction adapter used by SpCameraIntake.
 * The one public CameraX callback invocation identifies both formats.
 * Their raw sensor timestamps may differ on approximate-sync physical
 * devices; never associate two separate shutter invocations by proximity.
 * An existing private shutter recipe must be durably admitted first.
 * This adapter produces only private staged inputs and the original product
 * pair policy, never a MediaStore publication or a second hidden shutter. */
internal class FreshPairIntake(private val jpeg:FreshPairStage,private val raw:FreshPairStage,
    private val directory:File) {
    private val policy=SpCameraCaptureResult(expectsDng=true,useDng=true,requireRaw=true)
    private val committed=linkedMapOf<SavedImage,File>()
    private var bound=false
    private var rawFacts:FreshCameraXRawProof.Receipt?=null
    init{
        require(jpeg.kind==FreshPairStage.Kind.JPEG&&raw.kind==FreshPairStage.Kind.RAW&&
            jpeg.destination.parentFile==directory&&raw.destination.parentFile==directory&&
            jpeg.destination.nameWithoutExtension==raw.destination.nameWithoutExtension)
    }
    sealed interface Event{
        data class Terminal(val input:Input,val sources:Map<SavedImage,File>,val rawFacts:FreshCameraXRawProof.Receipt?=null):Event
        data class LateOriginal(val kind:SavedImage,val source:File):Event
    }
    /** One instance per callback; a duplicate or another session cannot use
     * the same adapter. API 24–25 stays on the existing camera route. */
    @ExperimentalGetImage
    fun start(proof:FreshCameraXRawProof,capture:ImageCapture,shutter:FreshCameraXRawProof.Shutter,
        executor:Executor,cancelled:()->Boolean,event:(Event)->Unit,
        started:(()->Unit)?=null,progress:((Int)->Unit)?=null,
        observe:((String)->Unit)?=null):Boolean {
        synchronized(this){
            if(bound||Build.VERSION.SDK_INT<26||capture.outputFormat!=ImageCapture.OUTPUT_FORMAT_RAW_JPEG||
                jpeg.occupied()||raw.occupied())return false
            bound=true
        }
        proof.start(capture,shutter,executor,directory,cancelled,
            companion={image->when(val outcome=FreshCompanionJpeg.write(image,jpeg,cancelled)){
                is FreshCompanionJpeg.Outcome.Complete->{
                    observe?.invoke("companion width="+outcome.proof.width+" height="+outcome.proof.height)
                    accept(SavedImage.JPEG,outcome.file,outcome.proof)?.let(event)
                }
                is FreshCompanionJpeg.Outcome.Refused->{
                    observe?.invoke("companion-refused reason="+outcome.reason)
                    fail()?.let(event)
                }
            }},done={outcome->when(outcome){
                is FreshCameraXRawProof.Outcome.Written->{
                    val r=outcome.receipt;val s=outcome.stage
                    val p=FreshPairStage.Proof(r.sensorTimestamp,r.width,r.height,r.exifOrientation,s.bytes,s.sha256)
                    observe?.invoke("raw-frame frame="+r.frame+" exposureNs="+r.exposureTimeNs+
                        " iso="+r.sensitivityIso+" aeIndex="+r.aeIndex+" pixelMode="+r.pixelMode+
                        " width="+r.width+" height="+r.height+" samples="+r.matchedRawSamples)
                    accept(SavedImage.DNG,s.file,p,r)?.let(event)
                }
                is FreshCameraXRawProof.Outcome.Refused->{
                    observe?.invoke("raw-refused reason="+outcome.reason)
                    fail()?.let(event)
                }
            }}, rawStage=raw,pairError={observe?.invoke("pair-error");fail()?.let(event)},started=started,progress=progress)
        return true
    }
    /** The writer closed and synced a completed reserved private file.
     * Only then commit the receipt and no-replace target link. Incomplete or
     * conflicting files remain private, never count as a successful callback. */
    @Synchronized
    internal fun accept(kind:SavedImage,file:File,receipt:FreshPairStage.Proof,metadata:FreshCameraXRawProof.Receipt?=null):Event? {
        if(committed.containsKey(kind))return null
        val stage=if(kind==SavedImage.DNG)raw else jpeg
        val target=try{stage.sealFromWriter(file,receipt);stage.publishWriter()}
        catch(_:Exception){return fail()}
        committed[kind]=target
        if(kind==SavedImage.DNG)rawFacts=metadata
        if(policy.input!=null)return Event.LateOriginal(kind,target)
        return policy.saved(kind)?.let{Event.Terminal(it,committed.toMap(),rawFacts)}
    }
    @Synchronized internal fun fail():Event?=policy.error()?.let{Event.Terminal(it,committed.toMap(),rawFacts)}
    /** Timeout settles one develop/retention decision. A late successful
     * writer can still produce a private original, never a second print. */
    @Synchronized fun timeout():Event?=policy.timeout()?.let{Event.Terminal(it,committed.toMap(),rawFacts)}
}
