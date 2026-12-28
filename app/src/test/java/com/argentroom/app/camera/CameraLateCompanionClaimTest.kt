// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CameraLateCompanionClaimTest {
    // Actual local file operations with the two optional primitives unavailable.
    private val io = object : CameraOriginalIo by JvmCameraOriginalIo {
        override fun linkNoReplace(source: File, target: File): Unit = throw IOException("no link")
        override fun syncDirectory(path: File): Unit = throw IOException("no directory sync")
    }

    private fun earlyJpeg(block: (SpCameraCaptureFiles, File) -> Unit) {
        val dir = Files.createTempDirectory("camera-claim").toFile()
        try {
            val stem = "Argentroom_20261228_221945_123"
            val capture = SpCameraCaptureFiles(dir, stem, CameraOriginalPromotion(io))
            capture.prepare()
            assertTrue(capture.reserveStem())
            val settings = CameraShotSettings("kodak_portra_400", "kodak_2383", ColourIntent.BALANCED,
                ColorSpace.SRGB, 91, FrameSpec.NONE, false, true, true)
            val request = SpCameraCaptureFiles.Request("kodak_portra_400", "MATRIX", 0f, false, shotSettings = settings)
            capture.recordOrdinaryShutter(request)
            val pair = SpCameraCaptureResult(expectsDng = true, useDng = false)
            capture.jpeg.writeText("jpeg payload")
            assertEquals(SpCameraCaptureResult.Input.JPEG, pair.saved(SpCameraCaptureResult.SavedImage.JPEG))
            assertTrue(pair.awaitingDng)
            capture.deferDng()
            capture.enqueue(request)
            capture.start()
            block(capture, File(dir, "staging/$stem.claim"))
            assertNull(pair.saved(SpCameraCaptureResult.SavedImage.DNG))
            assertEquals("jpeg payload", capture.original(false).readText())
            assertNull(capture.readInterrupted())
            assertNull(capture.readQueued())
        } finally { dir.deleteRecursively() }
    }

    @Test fun jpegCleanupBeforeDngDoesNotReintroduceLinkRequirement() = earlyJpeg { capture, claim ->
        capture.dng.writeText("in progress")
        capture.keepOriginal(false)
        assertEquals("in progress", capture.dng.readText())
        capture.dng.appendText(" complete")
        assertEquals("in progress complete", capture.retainCompleted(true)?.readText())
        assertFalse(claim.exists())
    }

    @Test fun dngBeforeJpegCleanupDoesNotReleaseTheJpegClaim() = earlyJpeg { capture, claim ->
        capture.dng.writeText("complete")
        assertEquals("complete", capture.retainCompleted(true)?.readText())
        assertTrue(claim.isFile)
        capture.keepOriginal(false)
        assertFalse(claim.exists())
    }

    @Test fun lateConflictPreservesBothNamesAndDoesNotGrantRecipe() = earlyJpeg { capture, _ ->
        capture.keepOriginal(false)
        capture.dng.writeText("source")
        capture.original(true).writeText("occupied")
        assertThrows(IOException::class.java) { capture.retainCompleted(true) }
        assertEquals("source", capture.dng.readText())
        assertEquals("occupied", capture.original(true).readText())
        assertFalse(capture.canBindRetainedRecipe(true))
    }
}
