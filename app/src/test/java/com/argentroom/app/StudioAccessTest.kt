/* Validate the launch and feature request sets without a device or a network. GPLv3. */
package com.argentroom.app

import android.Manifest.permission
import com.argentroom.app.settings.*
import org.junit.Assert.*
import org.junit.Test

class StudioAccessTest {
    @Test fun followsSdkAndCameraCapabilitiesExactly() {
        for (sdk in 24..37) for (camera in listOf(false, true)) {
            val expected = buildSet {
                if (sdk <= 32) add(permission.READ_EXTERNAL_STORAGE) else add(permission.READ_MEDIA_IMAGES)
                if (sdk >= 34) add(permission.READ_MEDIA_VISUAL_USER_SELECTED)
                if (sdk >= 33) add(permission.POST_NOTIFICATIONS)
                if (camera) add(permission.CAMERA)
                if (sdk <= 28) add(permission.WRITE_EXTERNAL_STORAGE) else add(permission.ACCESS_MEDIA_LOCATION)
            }
            val rows = studioAccessFor(sdk, camera)
            val batch = pendingStudioPermissions(rows, emptySet())
            assertEquals("API $sdk camera=$camera", expected, batch.toSet())
            assertEquals(expected.size, batch.size)
            assertTrue(pendingStudioPermissions(rows, expected).isEmpty())
            assertTrue(pendingStudioPermissions(rows, emptySet(), StudioCapability.entries.toSet()).isEmpty())
        }
    }

    @Test fun respectsPartialAccessAndExplicitOptOut() {
        val rows = studioAccessFor(34, true)
        val selected = setOf(permission.READ_MEDIA_VISUAL_USER_SELECTED, permission.CAMERA)
        val photos = rows.single { it.feature == StudioCapability.PHOTOS }
        assertEquals(AccessLevel.SELECTED, photos.level(selected))
        assertEquals(AccessLevel.ALLOWED, photos.level(setOf(permission.READ_MEDIA_IMAGES)))
        assertEquals(AccessLevel.OFF, photos.level(emptySet()))
        assertEquals(
            listOf(permission.POST_NOTIFICATIONS),
            pendingStudioPermissions(rows, selected, setOf(StudioCapability.PHOTO_LOCATION)),
        )
        assertFalse(pendingStudioPermissions(rows, selected).contains(permission.READ_MEDIA_IMAGES))
        assertEquals(
            listOf(permission.READ_MEDIA_IMAGES, permission.READ_MEDIA_VISUAL_USER_SELECTED),
            pendingStudioPermissions(rows, emptySet(), StudioCapability.entries.toSet() - StudioCapability.PHOTOS),
        )
    }

    @Test fun styleKeysDefaultAndMigrateToMaterial() {
        assertEquals(StudioStyle.MATERIAL, StudioStyle.fromKey(StudioStyle.GLASS.key))
        assertEquals(StudioStyle.MATERIAL, StudioStyle.fromKey(StudioStyle.MATERIAL.key))
        assertEquals(StudioStyle.MATERIAL, StudioStyle.fromKey(null))
        assertEquals(StudioStyle.MATERIAL, StudioStyle.fromKey("future-or-missing-style"))
    }
}
