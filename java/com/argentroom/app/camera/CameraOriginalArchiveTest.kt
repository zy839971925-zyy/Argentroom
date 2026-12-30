// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.core.content.FileProvider
import com.argentroom.app.look.Recipes
import com.argentroom.app.source.SharedSourceCopies
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraOriginalArchiveTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun providers() = bindCameraTestProviders(app)

    @Test fun listBothRealAlternativesAndCopyTheRawWithoutModifyingIt() {
        val capture = SpCameraStorage.newCapture(app, 1_720_000_000_000L)
        capture.dng.writeBytes(ByteArray(131072) { (it % 251).toByte() })
        capture.jpeg.writeBytes(byteArrayOf(91,82,73))
        val raw = checkNotNull(capture.retainCompleted(true))
        val jpeg = checkNotNull(capture.retainCompleted(false))
        val directory = SpCameraStorage.directory(app)
        File(directory, "NOT_A_CAPTURE.jpg").writeBytes(byteArrayOf(1))
        val other = SpCameraStorage.newCapture(app, 1_720_000_000_050L)
        other.jpeg.writeBytes(byteArrayOf(77)) // still staging, not archived
        val archived = CameraOriginalArchive.list(app)
        assertEquals(listOf(raw.name,jpeg.name), archived.originals.map { it.name })
        assertEquals(listOf(true,false), archived.originals.map { it.raw })
        assertEquals(raw.length()+jpeg.length(), archived.bytes)
        val bytes = raw.readBytes()
        val copy = File(app.filesDir, "shared-sources/copied.dng").apply { parentFile!!.mkdirs(); createNewFile() }
        val source = SpCameraStorage.uriFor(app,raw)
        val target = FileProvider.getUriForFile(app, SharedSourceCopies.authority(app),copy)
        CameraOriginalArchive.copyToNewDocument(app, source, target)
        assertArrayEquals(bytes,copy.readBytes())
        assertArrayEquals(bytes,raw.readBytes())
        assertTrue(runCatching { CameraOriginalArchive.copyToNewDocument(app, source, source) }.isFailure)
        assertArrayEquals(bytes,raw.readBytes())
        assertFalse(Recipes.exists(app, Recipes.keyFor(source)))
    }
}
