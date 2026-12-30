// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.diagnostics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.os.SystemClock
import android.util.Size
import com.argentroom.app.camera.maxraw.MaxRawCapture
import com.argentroom.app.diagnostics.CameraCapabilityFormat.Dimensions
import com.argentroom.app.diagnostics.CameraCapabilityFormat.Row
import com.argentroom.app.diagnostics.CameraCapabilityFormat.Choice

/** A user-initiated, local support snapshot. Never starts the camera or asks
 * for a permission solely for diagnostics. Keep missing vendor keys unknown. */
internal object CameraCapabilitySnapshot {
    fun text(context: Context): String {
        val permission = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val manager = context.getSystemService(CameraManager::class.java)
        val ids = runCatching { manager?.cameraIdList?.toList().orEmpty().sorted() }.getOrDefault(emptyList())
        val rows = ArrayList<Row>()
        val provider=cameraXProviderInventory.latest()
        var truncated = false
        for ((index, id) in ids.withIndex()) {
            if (rows.size >= CameraCapabilityFormat.MAX_ROWS) { truncated = true; break }
            val c = runCatching { manager?.getCameraCharacteristics(id) }.getOrNull()
            val logicalAvailable=provider?.offered(id)
            if (c == null || manager == null) {
                rows += Row(index, readable = false,lastCameraXLogicalRouteOffered=logicalAvailable)
                continue
            }
            val children = if (Build.VERSION.SDK_INT >= 28) runCatching { c.physicalCameraIds.toList().sorted() }.getOrNull() else null
            rows += read(c, manager, id, index, null, children?.size,logicalAvailable)
            for ((childIndex, child) in children.orEmpty().withIndex()) {
                if (rows.size >= CameraCapabilityFormat.MAX_ROWS) { truncated = true; break }
                val childCharacteristics = runCatching { manager.getCameraCharacteristics(child) }.getOrNull()
                rows += if (childCharacteristics == null) Row(index, childIndex, readable = false,lastCameraXLogicalRouteOffered=logicalAvailable)
                    else read(childCharacteristics, manager, child, index, childIndex, null,logicalAvailable)
            }
        }
        return CameraCapabilityFormat.format(Build.VERSION.SDK_INT,permission,rows,truncated,
            provider?.ageSeconds(SystemClock.elapsedRealtime()),provider?.complete)
    }

    private fun Size?.dimensions(): Dimensions? = this?.let { Dimensions(it.width,it.height) }
    private fun Rect?.dimensions(): Dimensions? = this?.let { Dimensions(it.width(),it.height()) }

    private fun dimensions(map: StreamConfigurationMap?, format: Int): List<Dimensions>? {
        if (map == null) return null
        return runCatching {
            buildList {
                addAll(map.getOutputSizes(format)?.toList().orEmpty())
                addAll(runCatching { map.getHighResolutionOutputSizes(format)?.toList().orEmpty() }.getOrDefault(emptyList()))
            }.map { Dimensions(it.width,it.height) }.filter { it.valid }.distinct()
        }.getOrNull()
    }

    private fun read(c:C,manager:CameraManager,id:String,index:Int,child:Int?,children:Int?,logicalAvailable:Boolean?):Row {
        fun <T> get(key: C.Key<T>): T? = runCatching { c.get(key) }.getOrNull()
        val caps = get(C.REQUEST_AVAILABLE_CAPABILITIES)
        val normal = get(C.SCALER_STREAM_CONFIGURATION_MAP)
        val maximum = if (Build.VERSION.SDK_INT >= 31) get(C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION) else null
        val sensor = get(C.SENSOR_INFO_PHYSICAL_SIZE)
        val probe = if (Build.VERSION.SDK_INT >= 31 && child == null) runCatching { MaxRawCapture.probe(manager,id) }.getOrNull() else null
        return Row(
            publicIndex = index, physicalIndex = child, facing = get(C.LENS_FACING),
            lastCameraXLogicalRouteOffered=logicalAvailable,
            hardwareLevel = get(C.INFO_SUPPORTED_HARDWARE_LEVEL), children = children,
            raw = caps?.contains(C.REQUEST_AVAILABLE_CAPABILITIES_RAW),
            croppedRawAdvertised = if (Build.VERSION.SDK_INT >= 34)
                get(C.SCALER_AVAILABLE_STREAM_USE_CASES)?.contains(C.SCALER_AVAILABLE_STREAM_USE_CASES_CROPPED_RAW.toLong())
            else null,
            ultraHighResolution = if (Build.VERSION.SDK_INT >= 31) caps?.contains(C.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR) else null,
            remosaic = if (Build.VERSION.SDK_INT >= 31) caps?.contains(C.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING) else null,
            focalLengths = get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList(),
            sensorWidthMm = sensor?.width, sensorHeightMm = sensor?.height,
            cfa = get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT),
            normalPreCorrection = get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE).dimensions(),
            maximumPreCorrection = if (Build.VERSION.SDK_INT >= 31) get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION).dimensions() else null,
            normalArray = get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE).dimensions(),
            normalActive = get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE).dimensions(),
            maximumArray = if (Build.VERSION.SDK_INT >= 31) get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION).dimensions() else null,
            maximumActive = if (Build.VERSION.SDK_INT >= 31) get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION).dimensions() else null,
            binning = if (Build.VERSION.SDK_INT >= 31) get(C.SENSOR_INFO_BINNING_FACTOR).dimensions() else null,
            normalRaw = dimensions(normal, ImageFormat.RAW_SENSOR), normalJpeg = dimensions(normal, ImageFormat.JPEG),
            maximumRaw = dimensions(maximum,ImageFormat.RAW_SENSOR), maximumJpeg = dimensions(maximum,ImageFormat.JPEG),
            policyChoices = probe?.choices?.map {
                val aux = probe.mixed[it]
                Choice(Dimensions(it.width,it.height), aux?.size?.let { z -> Dimensions(z.width,z.height) }, aux?.format)
            },
            policyReason = probe?.reason ?: if (Build.VERSION.SDK_INT < 31 && child == null) "api" else null,
        )
    }
}
