// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

import android.annotation.TargetApi
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraMetadata as M
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.os.Build

/** Experimental. Query away from main. An empty/incomplete physical map is
 * inconclusive for CameraX and never a reason to silently select JPEG. */
@TargetApi(28)
internal object NormalRawCamera {
    fun probe(manager: CameraManager, id: String, physicalId: String?): List<NormalRawLens> {
        if (Build.VERSION.SDK_INT < 28) return emptyList()
        return runCatching {
            if (id !in manager.cameraIdList) return emptyList()
            val logical = manager.getCameraCharacteristics(id)
            val source = source(manager, logical, physicalId) ?: return emptyList()
            inspect(id, physicalId, logical, source)
        }.getOrDefault(emptyList())
    }

    fun source(manager: CameraManager, logical: C, physicalId: String?): C? {
        if (logical.get(C.LENS_FACING) != M.LENS_FACING_BACK) return null
        if (logical.physicalCameraIds.isEmpty()) return logical.takeIf {
            physicalId == null && M.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA !in
                (logical.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
        }
        if (physicalId == null || physicalId !in logical.physicalCameraIds) return null
        return manager.getCameraCharacteristics(physicalId)
    }

    fun inspect(id: String, physicalId: String?, logical: C, c: C): List<NormalRawLens> {
        if (c.get(C.LENS_FACING) != M.LENS_FACING_BACK ||
            c.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) !in setOf(
                M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB, M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
                M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG, M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
            )) return emptyList()
        val caps = c.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        // Hidden physical metadata can omit the public RAW capability. Require
        // an actual physical map and calibration and prove delivery separately.
        if (physicalId == null && M.REQUEST_AVAILABLE_CAPABILITIES_RAW !in caps) return emptyList()
        if (M.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME in caps ||
            c.get(C.SENSOR_COLOR_TRANSFORM1) == null || c.get(C.SENSOR_INFO_WHITE_LEVEL) == null ||
            c.get(C.SENSOR_BLACK_LEVEL_PATTERN) == null) return emptyList()
        val map = c.get(C.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        if (MaxRawCapture.meterSize(map) == null) return emptyList()
        val pre = c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)?.size() ?: return emptyList()
        val pixel = c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { RawSize(it.width,it.height) } ?: return emptyList()
        // AOSP DngCreator classifies UHR mode by array dimensions. A shared
        // extent would be ambiguous even if the capture result says DEFAULT.
        val ambiguous = if (Build.VERSION.SDK_INT >= 31 && M.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in caps)
            listOfNotNull(c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.size(),
                c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let { RawSize(it.width,it.height) })
        else emptyList()
        val size = ordinaryRawSize(MaxRawCapture.sizes(map) - ambiguous.toSet(), pre, pixel) ?: return emptyList()
        val orientation = c.get(C.SENSOR_ORIENTATION) ?: return emptyList()
        val mm = c.get(C.SENSOR_INFO_PHYSICAL_SIZE) ?: return emptyList()
        val focals = c.get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.distinct() ?: return emptyList()
        if (focals.size > 1 && Q.LENS_FOCAL_LENGTH !in
            (if (physicalId == null) logical.availableCaptureRequestKeys
             else logical.availablePhysicalCameraRequestKeys.orEmpty())) return emptyList()
        return focals.filter { it.isFinite() && it > 0 }.map {
            NormalRawLens(id, physicalId, it, size, pre, orientation, mm.width, mm.height)
        }.filter { it.field.valid }
    }

    private fun Rect.size() = RawSize(width(),height())
    private fun Rect.window() = RawWindow(left,top,width(),height())

    @Suppress("DEPRECATION")
    fun result(r: TotalCaptureResult, physicalId: String?): R? = when {
        physicalId == null -> r
        Build.VERSION.SDK_INT >= 31 -> r.physicalCameraTotalResults[physicalId]
            ?.takeIf{it.cameraId==physicalId&&it.frameNumber==r.frameNumber}
        else -> r.physicalCameraResults[physicalId]?.takeIf{it.frameNumber==r.frameNumber}
    }

    private fun basis(c: C, r: R): Rect? {
        val distortion = r.get(R.DISTORTION_CORRECTION_MODE)
        if (distortion == null && R.DISTORTION_CORRECTION_MODE in c.availableCaptureResultKeys) return null
        return c.get(if (distortion == M.DISTORTION_CORRECTION_MODE_OFF)
            C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE else C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    }

    private fun defaultMode(c: C, r: R): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val mode = r.get(R.SENSOR_PIXEL_MODE)
        return if (mode != null) mode == M.SENSOR_PIXEL_MODE_DEFAULT
            else R.SENSOR_PIXEL_MODE !in c.availableCaptureResultKeys &&
                Q.SENSOR_PIXEL_MODE !in c.availableCaptureRequestKeys &&
                M.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR !in
                    (c.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
    }

    /** Caller supplies the latest preview result from this binding, after zoom
     * settles, before unbinding. Only a centered, undistorted, unstabilized
     * native-aspect viewport is representable by the existing linear crop. */
    fun freeze(
        lens: NormalRawLens, source: C, session: CameraCaptureSession, preview: TotalCaptureResult,
        previewReceivedElapsedNs: Long,
        displayDegrees: Int, requested: Float, confirmed: Float, requirePinnedResult:Boolean=false,
    ): NativeRawMode.Normal? {
        if (Build.VERSION.SDK_INT < 28 || session.device.id != lens.cameraId ||
            android.os.SystemClock.elapsedRealtimeNanos() - previewReceivedElapsedNs !in 0L..500_000_000L ||
            preview.request.get(Q.CONTROL_CAPTURE_INTENT) != M.CONTROL_CAPTURE_INTENT_PREVIEW) return null
        val id = lens.physicalId
        val direct = result(preview,id)
        if(requirePinnedResult&&id!=null&&direct==null)return null
        val r = direct ?: preview
        val active = if (Build.VERSION.SDK_INT >= 29) preview.get(R.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null
        if (id != null && direct == null && active != id) return null
        // Reject contradictory preview geometry and moving optics. A camera
        // with a calibrated ISP warp needs a separately measured transform.
        if (r.get(R.LENS_STATE) == M.LENS_STATE_MOVING ||
            source.get(C.SENSOR_ORIENTATION) != lens.orientation ||
            source.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)?.size() != lens.pre ||
            (r.get(R.DISTORTION_CORRECTION_MODE) ?: 0) != M.DISTORTION_CORRECTION_MODE_OFF)
            return null
        if (!defaultMode(source,r) ||
            (r.get(R.CONTROL_VIDEO_STABILIZATION_MODE) ?: 0) != M.CONTROL_VIDEO_STABILIZATION_MODE_OFF ||
            (Build.VERSION.SDK_INT >= 31 && (r.get(R.SCALER_ROTATE_AND_CROP) ?: 0) != M.SCALER_ROTATE_AND_CROP_NONE))
            return null
        val full = basis(source,r) ?: return null
        val region = when {
            direct != null -> direct.get(R.SCALER_CROP_REGION)
            Build.VERSION.SDK_INT >= 35 -> preview.get(R.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_SENSOR_CROP_REGION)
            else -> null
        } ?: return null
        // Both Camera2 crop keys use (0,0) at the active array's top left.
        // The pixel-array offset still belongs to DNG ActiveArea.
        val factor = region.window().centeredFactor(full.size()) ?: return null
        val control = if (Build.VERSION.SDK_INT >= 30) preview.get(R.CONTROL_ZOOM_RATIO) else null
        // Physical result crop already includes zoom. Never multiply it by the logical ratio.
        val crop = if (id != null || control == null || control == 1f) factor else {
            if (factor != 1f) return null
            control
        }
        val observed = when {
            id != null -> control ?: return null
            control != null && control != 1f -> control
            confirmed >= 1f && kotlin.math.abs(full.width() / confirmed - region.width()) <= 2 &&
                kotlin.math.abs(full.height() / confirmed - region.height()) <= 2 -> confirmed
            else -> return null
        }
        return freezeNormal(lens, displayDegrees, requested, confirmed, observed, crop,
            r.get(R.LENS_FOCAL_LENGTH) ?: return null, r.get(R.SENSOR_TIMESTAMP) ?: return null)
    }

    fun checkStill(mode: NativeRawMode.Normal, c: C, total: TotalCaptureResult, i: Image): R {
        val id = mode.lens.physicalId
        val r = result(total,id) ?: throw NormalRawRejected("physical_result")
        val full = basis(c,r) ?: throw NormalRawRejected("raw_basis")
        val zoom = if (Build.VERSION.SDK_INT >= 30) r.get(R.CONTROL_ZOOM_RATIO) else null
        if (Build.VERSION.SDK_INT >= 30 && zoom == null && R.CONTROL_ZOOM_RATIO in c.availableCaptureResultKeys)
            throw NormalRawRejected("raw_zoom_missing")
        if (i.format != ImageFormat.RAW_SENSOR || i.cropRect != Rect(0,0,i.width,i.height))
            throw NormalRawRejected("raw_buffer")
        if ((r.get(R.SENSOR_EXPOSURE_TIME) ?: 0L) <= 0 || (r.get(R.SENSOR_SENSITIVITY) ?: 0) <= 0 ||
            r.get(R.SENSOR_NEUTRAL_COLOR_POINT)?.let { point ->
                point.size == 3 && point.all { it.toFloat().isFinite() && it.toFloat() > 0f }
            } != true || r.get(R.LENS_STATE) == M.LENS_STATE_MOVING ||
            r.get(R.CONTROL_AF_STATE) == M.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ||
            r.get(R.CONTROL_AE_STATE) == M.CONTROL_AE_STATE_SEARCHING ||
            r.get(R.CONTROL_AWB_STATE) == M.CONTROL_AWB_STATE_SEARCHING ||
            (Build.VERSION.SDK_INT >= 31 && (r.get(R.SCALER_ROTATE_AND_CROP) ?: 0) != M.SCALER_ROTATE_AND_CROP_NONE))
            throw NormalRawRejected("raw_3a")
        val rawRegion=if(Build.VERSION.SDK_INT>=34)r.get(R.SCALER_RAW_CROP_REGION)else null
        val geometry=com.argentroom.app.camera.ordinaryGeometryIssue(
            if(Build.VERSION.SDK_INT>=31)r.get(R.SENSOR_PIXEL_MODE)else null,
            if(Build.VERSION.SDK_INT>=31)r.get(R.SENSOR_RAW_BINNING_FACTOR_USED)else null,
            rawRegion,i.cropRect,Rect(0,0,i.width,i.height),
            c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE),c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE))
        if(geometry!=null){
            com.argentroom.app.diagnostics.Diag.w("ordinary still geometry=$geometry rawCrop=$rawRegion buffer=${i.width}x${i.height}")
            throw NormalRawRejected(geometry)
        }
        normalFrameFailure(mode, id, r.get(R.LENS_FOCAL_LENGTH), r.get(R.SENSOR_TIMESTAMP),
            i.timestamp, RawSize(i.width,i.height), r.get(R.SCALER_CROP_REGION) == Rect(0,0,full.width(),full.height()),
            zoom, defaultMode(c,r), Build.VERSION.SDK_INT >= 31 && r.get(R.SENSOR_RAW_BINNING_FACTOR_USED) == true,
            false /* already checked in sensor coordinates */)?.let { throw NormalRawRejected(it) }
        return r
    }
}
