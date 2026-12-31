// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.CameraInfo

/** A provider positively identifying children is useful when CameraManager loses its
 * metadata. A missing answer is NOT a declaration that a logical parent is one sensor. */
internal enum class PhysicalGroupSource { CAMERA2, CAMERAX_SELECTORS, UNKNOWN }
internal data class PhysicalGroup(val ids: Set<String>, val source: PhysicalGroupSource)

internal fun discoverPhysicalGroup(
    platformIds: () -> Set<String>?,
    providerIds: () -> Set<String>,
): PhysicalGroup {
    val platform = try { platformIds() } catch (_: RuntimeException) { null }
    if (platform != null) return PhysicalGroup(platform, PhysicalGroupSource.CAMERA2)
    val exact = try { providerIds() } catch (_: RuntimeException) { emptySet() }
    return if (exact.isEmpty()) PhysicalGroup(emptySet(), PhysicalGroupSource.UNKNOWN)
           else PhysicalGroup(exact, PhysicalGroupSource.CAMERAX_SELECTORS)
}

/** No device-name table, category guess or hidden identifier. AndroidX sets the actual
 * child ID on each physical CameraInfo's public selector. One malformed sibling must
 * not remove another positive answer. Call only if the primary HAL read is unavailable. */
internal fun publicSelectorChildren(parent: CameraInfo): Set<String> = buildSet {
    val members = try { parent.physicalCameraInfos } catch (_: RuntimeException) { return@buildSet }
    for (member in members) {
        val id = try { member.cameraSelector.physicalCameraId } catch (_: RuntimeException) { null }
        if (!id.isNullOrBlank()) add(id)
    }
}

/** These identifiers can request a real route, but say nothing about focal length, RAW
 * support, or a successful exposure. Keep default Auto distinct from the manual lens. */
internal fun uncharacterizedLens(parent: String, child: String?, front: Boolean) = CameraHardwareLens(
    id = if (child == null) "camera:$parent" else "camera:$parent/physical:$child",
    logicalId = parent, physicalId = child, front = front, equivalentMm = null, actualFocalMm = null,
    rawSizes = emptyList(), jpegSizes = emptyList(), maximumModeRaw = null,
)
internal fun uncharacterizedRoutes(parent: String, front: Boolean, ids: Set<String>): List<CameraHardwareLens> =
    if (ids.isEmpty()) listOf(uncharacterizedLens(parent,null,front))
    else ids.sorted().map { uncharacterizedLens(parent,it,front) }
