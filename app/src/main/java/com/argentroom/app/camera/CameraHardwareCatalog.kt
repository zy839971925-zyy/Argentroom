// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import kotlin.math.hypot
import kotlin.math.roundToInt

/** An opt-in physical/standalone lens exposed by Android, not a guessed telephoto.
 * A logical camera remains available for devices that reject individual outputs. */
internal data class CameraHardwareLens(
    val id: String,
    val logicalId: String,
    val physicalId: String?,
    val front: Boolean,
    val equivalentMm: Int?,
    val actualFocalMm: Float?,
    val rawSizes: List<Size>,
    val jpegSizes: List<Size>,
    /** Camera2 maximum-mode streams are separate from the normal CameraX session. */
    val maximumModeRaw: Size?,
    /** Exact match to the default logical camera optics, not a focal-length guess. */
    val mainMatch: Boolean = false,
) {
    val largestRaw: Long get() = rawSizes.maxOfOrNull { it.width.toLong() * it.height } ?: 0
    val largestJpeg: Long get() = jpegSizes.maxOfOrNull { it.width.toLong() * it.height } ?: 0

    @androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
    fun selector(): CameraSelector = CameraSelector.Builder()
        .requireLensFacing(if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
        .addCameraFilter { cameras -> cameras.filter {
            runCatching { Camera2CameraInfo.from(it).cameraId == logicalId }.getOrDefault(false)
        } }
        .apply { physicalId?.let { setPhysicalCameraId(it) } }
        .build()
}

@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun cameraHardwareCatalog(context: Context, provider: ProcessCameraProvider): List<CameraHardwareLens> {
    val manager = context.getSystemService(CameraManager::class.java) ?: return emptyList()
    fun characteristics(id: String): CameraCharacteristics? =
        runCatching { manager.getCameraCharacteristics(id) }.getOrNull()

    fun make(logicalId: String, physicalId: String?, c: CameraCharacteristics, front: Boolean): CameraHardwareLens {
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun ordinary(format: Int): List<Size> = buildList {
            addAll(runCatching { map?.getOutputSizes(format)?.toList().orEmpty() }.getOrDefault(emptyList()))
            addAll(runCatching { map?.getHighResolutionOutputSizes(format)?.toList().orEmpty() }.getOrDefault(emptyList()))
        }.filter { it.width > 0 && it.height > 0 }.distinct()
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val mm = if (focal != null && sensor != null && focal > 0f && sensor.width > 0f && sensor.height > 0f)
            (focal * hypot(36.0, 24.0) / hypot(sensor.width.toDouble(), sensor.height.toDouble()))
                .takeIf { it.isFinite() && it in 1.0..1200.0 }?.roundToInt() else null
        val maxRaw = if (Build.VERSION.SDK_INT >= 31 &&
            c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR) == true
        ) runCatching {
            c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                ?.getOutputSizes(ImageFormat.RAW_SENSOR)
                ?.maxByOrNull { it.width.toLong() * it.height }
        }.getOrNull() else null
        return CameraHardwareLens(
            id = if (physicalId == null) "camera:$logicalId" else "camera:$logicalId/physical:$physicalId",
            logicalId = logicalId, physicalId = physicalId, front = front, equivalentMm = mm,
            actualFocalMm = focal?.takeIf { it.isFinite() && it > 0f },
            rawSizes = ordinary(ImageFormat.RAW_SENSOR), jpegSizes = ordinary(ImageFormat.JPEG),
            maximumModeRaw = maxRaw,
        )
    }

    return buildList {
        val defaultBackId = runCatching {
            Camera2CameraInfo.from(provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA)).cameraId
        }.getOrNull()
        for (info in provider.availableCameraInfos) {
            val id = runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull() ?: continue
            val c = characteristics(id) ?: continue
            val facing = c.get(CameraCharacteristics.LENS_FACING)
            if (facing !in setOf(CameraCharacteristics.LENS_FACING_FRONT, CameraCharacteristics.LENS_FACING_BACK)) continue
            val front = facing == CameraCharacteristics.LENS_FACING_FRONT
            val children = if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds else emptySet()
            if (children.isEmpty()) add(make(id, null, c, front))
            else {
                val logicalFocal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val logicalSize = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val entries = children.sorted().mapNotNull { physical ->
                    // Some physical metadata is deliberately inaccessible. Don't invent entries.
                    val child = characteristics(physical) ?: return@mapNotNull null
                    val lens = make(id, physical, child, front)
                    val childSize = child.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    val main = id == defaultBackId && !front && logicalFocal != null &&
                        lens.actualFocalMm != null && kotlin.math.abs(logicalFocal - lens.actualFocalMm) < .05f &&
                        logicalSize != null && childSize != null &&
                        kotlin.math.abs(logicalSize.width - childSize.width) < .05f &&
                        kotlin.math.abs(logicalSize.height - childSize.height) < .05f && lens.rawSizes.isNotEmpty()
                    lens.copy(mainMatch = main)
                }
                // Never auto-pin when the metadata cannot uniquely identify the native optics.
                val matches = entries.count { it.mainMatch }
                addAll(if (matches == 1) entries else entries.map { it.copy(mainMatch = false) })
            }
        }
    }.distinctBy { it.id }.sortedWith(compareBy({ it.front }, { it.equivalentMm ?: Int.MAX_VALUE }, { it.id }))
}

/** A normal RAW_SENSOR stream has full field of view unless a different RAW use case
 * is explicitly requested (we don't request CROPPED_RAW). A logical multi-camera at
 * non-unity may change lens, so it must not use this assumption. */
@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun cameraFixedRawGeometry(context: Context, provider: ProcessCameraProvider, selector: CameraSelector,
    explicit: CameraHardwareLens?): Pair<List<Pair<Int, Int>>, Float?>? = runCatching {
    fun sizes(ordinary: List<Size>): List<Pair<Int, Int>> =
        ordinary.filter { it.width in 1..32768 && it.height in 1..32768 }
            .map { it.width to it.height }.distinct().take(64)
    if (explicit != null) return@runCatching sizes(explicit.rawSizes).takeIf { it.isNotEmpty() }
        ?.let { it to explicit.actualFocalMm }
    val id = Camera2CameraInfo.from(provider.getCameraInfo(selector)).cameraId
    val c = context.getSystemService(CameraManager::class.java)?.getCameraCharacteristics(id)
        ?: return@runCatching null
    if (Build.VERSION.SDK_INT >= 28 && c.physicalCameraIds.isNotEmpty()) return@runCatching null
    val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return@runCatching null
    val ordinary = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() +
        runCatching { map.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() }
            .getOrDefault(emptyList())
    sizes(ordinary).takeIf { it.isNotEmpty() }?.let {
        it to c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.singleOrNull()
            ?.takeIf { it.isFinite() && it > 0f }
    }
}.getOrNull()
