// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import com.argentroom.app.camera.SpCameraCaptureFiles
import com.argentroom.app.camera.CapturePlanRoute
import java.io.File

/** Future app integration must use the existing durable shutter admission,
 * not simply the existence of a completed-looking DNG or JPEG. This source
 * is independent research; no startup/production camera caller uses it. */
internal object FreshPairRecovery {
    private fun admitted(files:SpCameraCaptureFiles):Boolean{
        val request=files.readShutter()?:return false
        val shot=request.shotSettings?.shutterEvidence?:return false
        return request.useDng&&!request.dedicatedRawOnly&&shot.requestedRaw&&!shot.quickJpeg&&shot.plan==CapturePlanRoute.FRESH_CAMERA_X
    }
    private fun nativeJpegAdmitted(files:SpCameraCaptureFiles):Boolean{
        val request=files.readShutter()?:return false
        val shot=request.shotSettings?.shutterEvidence?:return false
        return !request.useDng&&!request.dedicatedRawOnly&&!shot.requestedRaw&&!shot.strictRaw&&
            shot.plan==CapturePlanRoute.NATIVE_JPEG
    }
    fun forAdmittedCapture(files:SpCameraCaptureFiles):FreshPairIntake?{
        if(!admitted(files))return null
        val dir=checkNotNull(files.dng.parentFile).canonicalFile
        val owned=files.claimedWriter()
        return FreshPairIntake(FreshPairStage(File(dir,files.jpeg.name),FreshPairStage.Kind.JPEG,publishOwned=owned),
            FreshPairStage(File(dir,files.dng.name),FreshPairStage.Kind.RAW,publishOwned=owned),dir)
    }
    /** A valid seal's bytes are re-read under the caller's recovered, no-live-
     * writer state. We do not enqueue or publish a print; the existing archive
     * owns that decision and already preserves the original shutter recipe. */
    fun hasStage(files:SpCameraCaptureFiles):Boolean =
        FreshPairStage(files.jpeg,FreshPairStage.Kind.JPEG).hasMarkers()||
            FreshPairStage(files.dng,FreshPairStage.Kind.RAW).hasMarkers()
    fun recoverAdmitted(files:SpCameraCaptureFiles):Map<FreshPairStage.Kind,FreshPairStage.Proof>{
        if(!admitted(files))return emptyMap()
        return buildMap{
            for(kind in FreshPairStage.Kind.entries){
                val raw=kind==FreshPairStage.Kind.RAW
                val stage=FreshPairStage((if(raw)files.dng else files.jpeg).canonicalFile,kind,publishOwned=files.claimedWriter())
                if(stage.seal.isFile)stage.recover(files.original(raw).canonicalFile)?.let{put(kind,it)}
            }
        }
    }
    /** Startup gate before legacy retention/publication recovery. Completed
     * looking target with unresolved fresh markers is never trusted. A lone
     * unsealed part is kept private; it cannot block another proven sibling. */
    fun recoverSafe(files:SpCameraCaptureFiles):Boolean{
        if(!hasStage(files))return true
        if(nativeJpegAdmitted(files)){
            val raw=FreshPairStage(files.dng,FreshPairStage.Kind.RAW)
            val jpg=FreshPairStage(files.jpeg.canonicalFile,FreshPairStage.Kind.JPEG,publishOwned=files.claimedWriter())
            if(raw.hasMarkers()||raw.destination.exists()||files.original(true).exists())return false
            // Never let an unsealed native photo silently disappear or
            // become the original. The existing rescue catalog exposes it.
            return if(jpg.seal.exists())jpg.recover(files.original(false).canonicalFile)!=null else !jpg.hasMarkers()
        }
        if(!admitted(files))return false
        for(kind in FreshPairStage.Kind.entries){
            val raw=kind==FreshPairStage.Kind.RAW
            val stage=FreshPairStage((if(raw)files.dng else files.jpeg).canonicalFile,kind,publishOwned=files.claimedWriter())
            if(stage.seal.exists()){
                if(stage.recover(files.original(raw).canonicalFile)==null)return false
            }else if(stage.hasMarkers()&&(stage.destination.exists()||files.original(raw).exists()))return false
        }
        return true
    }

    /** Only recognizable own completion markers are enumerated. A partial
     * with no receipt is NOT claimed or deleted. Every candidate still needs
     * the existing exact shutter admission. */
    fun discover(cameraDirectory:File,beforeMillis:Long=Long.MAX_VALUE):List<SpCameraCaptureFiles>{
        val dir=File(cameraDirectory,"staging")
        val entries=dir.listFiles()?:return emptyList()
        require(entries.size<=32768){"too many camera stage entries"}
        val pattern=Regex("(Argentroom_\\d{8}_\\d{6}_\\d{3}(?:_\\d+)?)\\.(?:dng|jpg)\\.fresh-(?:seal|part|seal-tmp)")
        return entries.asSequence().filter{it.isFile&&it.lastModified()<beforeMillis}.mapNotNull{pattern.matchEntire(it.name)?.groupValues?.get(1)}
            .distinct().map{SpCameraCaptureFiles(cameraDirectory,it)}.filter{admitted(it)||nativeJpegAdmitted(it)}.toList()
    }
}
