// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.hardware.camera2.CaptureResult

internal enum class FinderOpticProof { IDLE, UNKNOWN, CONFIRMED, LOGICAL_ACTIVE, NOT_CONFIRMED }
internal data class FinderOpticLabel(val proof:FinderOpticProof,val id:String?=null,val equivalent:Int?=null,val focal:Float?=null)
private val routeIdCharacters=Regex("[A-Za-z0-9_.:-]{1,64}")
internal fun diagnosticOpticId(value:String?)=value?.takeIf(routeIdCharacters::matches)

/** A selector/focal match alone never proves a particular sensor delivered a preview. For
 * a pinned output, an active-logical ID alone is explicitly not that evidence. */
internal fun finderOpticLabel(streaming:Boolean,requested:CameraHardwareLens?,seen:CameraOpticsObservation?,
    catalog:List<CameraHardwareLens>):FinderOpticLabel {
    if(!streaming)return FinderOpticLabel(FinderOpticProof.IDLE)
    if(seen==null)return FinderOpticLabel(FinderOpticProof.UNKNOWN)
    val parent=diagnosticOpticId(seen.logicalCameraId)?:return FinderOpticLabel(FinderOpticProof.UNKNOWN)
    val child=diagnosticOpticId(seen.physicalId)
    val route=resolveActiveCameraOptics(catalog,seen)
    val seenF=seen.focalMm?.takeIf{it.isFinite()&&it>0f}
    if(requested?.physicalId!=null){
        if(physicalLensProof(requested,seen)!=PhysicalLensProof.CONFIRMED)return FinderOpticLabel(FinderOpticProof.NOT_CONFIRMED)
        return FinderOpticLabel(FinderOpticProof.CONFIRMED,child,route?.equivalentMm,seenF)
    }
    if(requested!=null && requested.logicalId!=parent)return FinderOpticLabel(FinderOpticProof.NOT_CONFIRMED)
    if(child!=null){
        return FinderOpticLabel(if(seen.physicalOutputResultId==child)FinderOpticProof.CONFIRMED else FinderOpticProof.LOGICAL_ACTIVE,
            child,route?.equivalentMm,seenF)
    }
    val single=catalog.singleOrNull{it.logicalId==parent && it.physicalId==null && it.reportedLogicalMulti==false}
    if(single!=null)return FinderOpticLabel(FinderOpticProof.CONFIRMED,parent,route?.equivalentMm,seenF)
    return FinderOpticLabel(FinderOpticProof.UNKNOWN)
}

/** One fixed-size slot per binding; never keeps an image, surface, session, or HAL result.
 * Capture-thread writes are not Compose state and do not trigger logging, allocation or redraw.
 * Only the requested shutter materializes a diagnostic; a new bind owns a new generation. */
internal class FinderFrameFacts {
    private var owner=-1L;private var frame=-1L;private var capturedNs=0L
    private var iso:Int?=null; private var exposureNs:Long?=null
    private var af:Int?=null;private var ae:Int?=null;private var awb:Int?=null
    @Synchronized fun reset(epoch:Long){owner=epoch;frame=-1;capturedNs=0;af=null;ae=null;awb=null;iso=null;exposureNs=null}
    @Synchronized fun record(epoch:Long,n:Long,nowNs:Long,f:Int?,e:Int?,w:Int?,sensitivity:Int?=null,duration:Long?=null){
        if(epoch!=owner||n<frame)return
        frame=n;capturedNs=nowNs;af=f;ae=e;awb=w;iso=sensitivity;exposureNs=duration
    }
    fun record(epoch:Long,r:CaptureResult){
        record(epoch,r.frameNumber,android.os.SystemClock.elapsedRealtimeNanos(),r.get(CaptureResult.CONTROL_AF_STATE),
            r.get(CaptureResult.CONTROL_AE_STATE),r.get(CaptureResult.CONTROL_AWB_STATE),
            r.get(CaptureResult.SENSOR_SENSITIVITY),r.get(CaptureResult.SENSOR_EXPOSURE_TIME))
    }
    // Read once when opening the output sheet. Never enable a burst or
    // change the capture recipe based on an approximate preview exposure.
    @Synchronized fun suggestNight(epoch:Long,nowNs:Long):Boolean {
        if(owner!=epoch || frame<0 || nowNs-capturedNs !in 0L..500_000_000L)return false
        return (iso?:0)>=800 || ((iso?:0)>=400 && (exposureNs?:0L)>=30_000_000L)
    }
    @Synchronized fun summary(epoch:Long,nowNs:Long):String {
        if(owner!=epoch||frame<0||capturedNs>nowNs)return "preview3A=unknown"
        return "previewFrame=$frame previewAgeMs=${(nowNs-capturedNs)/1_000_000L} af=$af ae=$ae awb=$awb" +
            if(iso!=null||exposureNs!=null)" previewIso=$iso previewExposureNs=$exposureNs" else ""
    }
}
