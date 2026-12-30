// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as M
import android.hardware.camera2.CaptureRequest as Q
import android.os.Build
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import kotlin.math.abs
import kotlin.math.ln

/** Opt-in only: request the representable raw preview geometry where the
 * public camera reports those controls. Admission still checks actual HAL
 * results, so unsupported or overridden controls do not grant permission. */
@androidx.annotation.OptIn(markerClass=[ExperimentalCamera2Interop::class])
internal fun prepareNativeRawPreview(context:Context,provider:ProcessCameraProvider,selector:CameraSelector,
                                     builder:Preview.Builder){
    val manager=context.getSystemService(CameraManager::class.java)?:return
    val c=manager.getCameraCharacteristics(Camera2CameraInfo.from(provider.getCameraInfo(selector)).cameraId)
    val keys=c.availableCaptureRequestKeys
    val e=Camera2Interop.Extender(builder)
    if(Q.DISTORTION_CORRECTION_MODE in keys && M.DISTORTION_CORRECTION_MODE_OFF in
        (c.get(C.DISTORTION_CORRECTION_AVAILABLE_MODES)?:intArrayOf()))
        e.setCaptureRequestOption(Q.DISTORTION_CORRECTION_MODE,M.DISTORTION_CORRECTION_MODE_OFF)
    if(Q.CONTROL_VIDEO_STABILIZATION_MODE in keys && M.CONTROL_VIDEO_STABILIZATION_MODE_OFF in
        (c.get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?:intArrayOf()))
        e.setCaptureRequestOption(Q.CONTROL_VIDEO_STABILIZATION_MODE,M.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
    if(Build.VERSION.SDK_INT>=31&&Q.SCALER_ROTATE_AND_CROP in keys && M.SCALER_ROTATE_AND_CROP_NONE in
        (c.get(C.SCALER_AVAILABLE_ROTATE_AND_CROP_MODES)?:intArrayOf()))
        e.setCaptureRequestOption(Q.SCALER_ROTATE_AND_CROP,M.SCALER_ROTATE_AND_CROP_NONE)
}

/** Only an unshifted native-aspect preview and our intentional square crop.
 * PreviewView FILL_CENTER and the finder gate have no user pan. A mismatched
 * surface aspect is not an invitation to guess an optical field. */
internal fun nativePreviewViewport(pw:Int,ph:Int,x:Int,y:Int,cw:Int,ch:Int,
                                   vw:Int,vh:Int,sw:Int,sh:Int,square:Boolean):Boolean{
    if(listOf(pw,ph,cw,ch,vw,vh,sw,sh).any{it<=0}||x!=0||y!=0||cw!=pw||ch!=ph)return false
    fun ratio(w:Int,h:Int)=maxOf(w,h).toDouble()/minOf(w,h)
    val native=ratio(sw,sh)
    if(abs(ln(ratio(pw,ph)/native))>.025)return false
    val target=if(square)1.0 else native
    return abs(ln(ratio(vw,vh)/target))<=.025
}
