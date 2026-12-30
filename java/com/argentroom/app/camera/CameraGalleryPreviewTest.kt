// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Intent
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraGalleryPreviewTest {
    @Test fun viewOnlySharesThePublicDevelopedUri() {
        val uri = Uri.parse("content://media/external/images/media/123")
        val intent = cameraGalleryViewIntent(uri)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertEquals("image/jpeg", intent.type)
        assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    @Test fun privateRawAndFileUrisCannotBecomeExternalGalleryRequests() {
        for (uri in listOf(Uri.parse("content://com.argentroom.app.camera/captures/shot.dng"),
            Uri.parse("file:///data/local/shot.jpg"))) {
            assertThrows(IllegalArgumentException::class.java) { cameraGalleryViewIntent(uri) }
        }
    }
}
