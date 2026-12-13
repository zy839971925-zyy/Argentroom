/* Argentroom — the manifest's runtime surface, grouped by what the user wants to do. GPLv3. */
package com.argentroom.app.settings

import android.Manifest.permission

internal enum class StudioCapability { PHOTOS, CAMERA, WRITE_PICTURES, PHOTO_LOCATION, NOTIFICATIONS }
internal enum class AccessLevel { OFF, SELECTED, ALLOWED }

internal fun galleryPermissionsFor(api: Int): List<String> = when {
    api >= 34 -> listOf(permission.READ_MEDIA_IMAGES, permission.READ_MEDIA_VISUAL_USER_SELECTED)
    api >= 33 -> listOf(permission.READ_MEDIA_IMAGES)
    else -> listOf(permission.READ_EXTERNAL_STORAGE)
}

internal data class StudioAccess(val feature: StudioCapability, val permissions: List<String>) {
    fun level(granted: Set<String>): AccessLevel = when {
        permissions.first() in granted -> AccessLevel.ALLOWED
        feature == StudioCapability.PHOTOS && permissions.drop(1).any { it in granted } -> AccessLevel.SELECTED
        else -> AccessLevel.OFF
    }
}

/** No device location, video, microphone, file-manager permission or normal/foreground-service grants. */
internal fun studioAccessFor(api: Int, hasCamera: Boolean): List<StudioAccess> = buildList {
    add(StudioAccess(StudioCapability.PHOTOS, galleryPermissionsFor(api)))
    if (hasCamera) add(StudioAccess(StudioCapability.CAMERA, listOf(permission.CAMERA)))
    if (api <= 28) add(StudioAccess(StudioCapability.WRITE_PICTURES, listOf(permission.WRITE_EXTERNAL_STORAGE)))
    if (api >= 33) add(StudioAccess(StudioCapability.NOTIFICATIONS, listOf(permission.POST_NOTIFICATIONS)))
    if (api >= 29) add(StudioAccess(StudioCapability.PHOTO_LOCATION, listOf(permission.ACCESS_MEDIA_LOCATION)))
}

/** Partial access is a valid decision, not an invitation to ask for all photos again. */
internal fun pendingStudioPermissions(
    access: List<StudioAccess>,
    granted: Set<String>,
    skipped: Set<StudioCapability> = emptySet(),
): List<String> = access.filter { it.feature !in skipped && it.level(granted) == AccessLevel.OFF }
    .flatMap { it.permissions }.distinct()
