package com.argentroom.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameLook
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import org.junit.Test
import java.nio.file.Files

class SpCameraCaptureFilesTest {
    @Test
    fun rawMeterOptInSurvivesQueueAndDoesNotApplyToOlderRequests() = withCapture { capture ->
        capture.enqueue(request)
        assertEquals(false, capture.readQueued()?.checkRawMeter)
        capture.discard()
        capture.prepare()
        val guarded = request.copy(metering = "CENTER_WEIGHTED", exposureEv = 0f, checkRawMeter = true)
        capture.enqueue(guarded)
        assertEquals(guarded, capture.readQueued())
        capture.start()
        assertEquals(guarded, capture.readInterrupted())
    }

    @Test fun privateShutterBeforeAnyCallbackNeverAuthorizesPublicationAndSurvivesRetention() = withCapture { capture ->
        val frozen = request.copy(shotSettings = CameraShotSettings(
            "fujifilm_velvia_100", "kodak_2383", ColourIntent.CLASSIC, ColorSpace.SRGB, 97,
            FrameSpec(FilmBorder.STRIP_135), false, true, false,
        ))
        capture.recordShutter(frozen)
        assertEquals(frozen, capture.readShutter())
        assertNull(capture.readQueued())
        assertNull(capture.readInterrupted())
        capture.dng.writeBytes(byteArrayOf(8,9,10))
        val original = capture.retainAvailablePrivate(preferRaw = true)
        assertEquals(capture.original(true), original)
        assertEquals(frozen, capture.readShutter())
        assertNull(capture.readQueued())
        assertNull(capture.readInterrupted())
    }

    @Test
    fun retainedRollSurvivesRestartAndDoesNotExposeStagingOrUnrelatedFiles() = withCapture { capture ->
        val dir = capture.original(false).parentFile!!
        capture.jpeg.writeBytes(byteArrayOf(12))
        capture.enqueue(request.copy(useDng = false, appOnly = true))
        assertEquals(emptyList<java.io.File>(), SpCameraCaptureFiles.retainedOriginals(dir, "Argentroom"))
        val old = capture.keepOriginal(false)
        val new = dir.resolve("Argentroom_20261214_152731_612.dng").apply { writeBytes(byteArrayOf(16)) }
        dir.resolve("Argentroom_20261214_152731_613.jpg").createNewFile()
        dir.resolve("other.jpg").writeBytes(byteArrayOf(42))
        dir.resolve("Argentroom_20261214_152731_615.jpg").mkdir()
        assertEquals(listOf(new, old), SpCameraCaptureFiles.retainedOriginals(dir, "Argentroom"))
    }

    @Test
    fun oldDevicesCanChoosePrivateCaptureAndLaterResumeDirectPublishing() {
        for (api in 24..28) {
            assertEquals(CameraSaveChoice.REVIEW, cameraSaveChoice(api, false, false))
            assertEquals(CameraSaveChoice.APP_ONLY, cameraSaveChoice(api, false, true))
            // After a grant in Settings, only NEW captures may go to the gallery.
            assertEquals(CameraSaveChoice.ALBUM, cameraSaveChoice(api, true, true))
            assertEquals(true, keepShotPrivate(api, true, true))
            assertEquals(false, keepShotPrivate(api, true, false))
            // Permission was revoked between pressing the shutter and running the queue.
            assertEquals(true, keepShotPrivate(api, false, false))
        }
        for (api in 29..37) {
            assertEquals(CameraSaveChoice.ALBUM, cameraSaveChoice(api, false, false))
            assertEquals(false, keepShotPrivate(api, false, false))
        }
    }

    @Test
    fun aPrivateShotCannotBecomeAPublicPrintOnQueueRecovery() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(17))
        val privateShot = request.copy(useDng = false, appOnly = true)
        capture.enqueue(privateShot)
        val restored = checkNotNull(capture.readQueued())
        assertEquals(privateShot, restored)
        assertEquals(true, keepShotPrivate(28, true, restored.appOnly))
        val retained = capture.keepOriginal(restored.useDng)
        assertEquals(17.toByte(), retained.readBytes().single())
        assertNull(capture.readQueued())
        assertNull(capture.readInterrupted())
    }

    @Test
    fun pendingRequestIsReadableAfterReopeningTheDirectory() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(1))
        capture.dng.writeBytes(byteArrayOf(2))
        capture.enqueue(request)
        val queued = capture.readQueued()
        assertEquals(request, queued)
        assertNull(capture.readInterrupted())
    }

    @Test
    fun startedRequestIsInterruptedRatherThanQueuedForAnotherPublish() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(1))
        capture.enqueue(request.copy(useDng = false))
        capture.start()
        assertNull(capture.readQueued())
        assertEquals(request.copy(useDng = false), capture.readInterrupted())
    }

    @Test
    fun finishedRawKeepsOnlyTheDngOriginal() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(1))
        capture.dng.writeBytes(byteArrayOf(2))
        capture.enqueue(request)
        capture.start()
        val original = capture.keepOriginal(useDng = true)
        assertEquals("dng", original.extension)
        assertEquals(2.toByte(), original.readBytes().single())
        assertEquals(false, capture.jpeg.exists())
        assertEquals(false, capture.dng.exists())
        assertNull(capture.readInterrupted())
    }

    @Test
    fun missingDngKeepsTheJpegEvenForAnInterruptedRawRequest() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(1))
        capture.enqueue(request)
        capture.start()
        val original = capture.keepOriginal(useDng = true)
        assertEquals("jpg", original.extension)
        assertEquals(1.toByte(), original.readBytes().single())
        assertEquals(original, capture.keepOriginal(useDng = true))
    }

    private fun withCapture(block: (SpCameraCaptureFiles) -> Unit) {
        val dir = Files.createTempDirectory("argentroom-camera-test").toFile()
        try {
            block(SpCameraCaptureFiles(dir, "Argentroom_20261115_214243_000").apply { prepare() })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun explicitMaskSurvivesBothQueueCheckpointsAndOldJobsStayWhole() = withCapture { capture ->
        capture.enqueue(request)
        assertEquals(false, capture.readQueued()?.square)
        assertEquals(false, capture.readQueued()?.filmicLc)
        capture.discard()
        capture.prepare()
        val masked = request.copy(square = true, appOnly = true, filmicLc = true)
        capture.enqueue(masked)
        assertEquals(masked, capture.readQueued())
        capture.start()
        assertEquals(masked, capture.readInterrupted())
    }

    @Test
    fun jpegFallbackCanPreserveBackupDngWithoutRebindingPrimaryOriginal() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(11))
        capture.dng.writeBytes(byteArrayOf(22))
        capture.enqueue(request)
        capture.start()
        val primary = capture.keepOriginal(useDng = false, retainBackupDng = true)
        assertEquals("jpg", primary.extension)
        assertEquals(11.toByte(), primary.readBytes().single())
        val backupDng = capture.original(true)
        assertEquals(true, backupDng.isFile)
        assertEquals(22.toByte(), backupDng.readBytes().single())
        assertEquals(false, capture.jpeg.exists())
        assertEquals(false, capture.dng.exists())
        assertNull(capture.readInterrupted())
    }

    @Test
    fun retainDngOnlyAndOrphanSalvageKeepValidDngWithoutJpeg() = withCapture { capture ->
        capture.dng.writeBytes(byteArrayOf(33))
        val retained = capture.retainDngOnly()
        assertEquals("dng", retained.extension)
        assertEquals(33.toByte(), retained.readBytes().single())
        assertEquals(false, capture.dng.exists())
        // Idempotent if called again after restart.
        assertEquals(retained, capture.retainDngOnly())

        val dir = retained.parentFile!!
        val orphan = SpCameraCaptureFiles(dir, "Argentroom_20261115_214244_001").apply { prepare() }
        orphan.dng.writeBytes(byteArrayOf(44))
        val salvaged = checkNotNull(orphan.retainAvailablePrivate())
        assertEquals("dng", salvaged.extension)
        assertEquals(44.toByte(), salvaged.readBytes().single())
    }

    @Test fun orphanKeepsBothAndMalformedJournalCannotPublish() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(11, 12))
        capture.dng.writeBytes(byteArrayOf(13))
        capture.jpeg.resolveSibling(capture.jpeg.nameWithoutExtension + ".pending").writeText("version=3")
        assertNull(capture.readQueued())
        assertEquals(capture.original(false), capture.retainAvailablePrivate())
        assertEquals(2L, capture.original(false).length())
        assertEquals(1L, capture.original(true).length())
    }

    @Test fun lateCallbacksOnlyMoveTheCompletedMember() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(11))
        capture.dng.writeBytes(byteArrayOf(12))
        assertEquals(capture.original(true), capture.retainDngOnly())
        assertEquals(1L, capture.jpeg.length())
        assertEquals(capture.original(false), capture.retainCompleted(false))
        assertEquals(1L, capture.original(true).length())
    }

    @Test fun backupFailurePreservesStagingAndInterruptedMarker() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(1))
        capture.dng.writeBytes(byteArrayOf(2))
        capture.enqueue(request)
        capture.start()
        check(capture.original(true).mkdir())
        val attempt = runCatching { capture.keepOriginal(false, retainBackupDng = true) }
        assertEquals(true, attempt.isFailure)
        assertEquals(1L, capture.dng.length())
        assertEquals(1L, capture.original(false).length())
        assertEquals(request, capture.readInterrupted())
        check(capture.original(true).delete())
        capture.retainAvailablePrivate()
        assertEquals(1L, capture.original(true).length())
        assertNull(capture.readInterrupted())
    }

    @Test fun interruptedMarkerPreventsReplayingEvenAWellFormedQueue() = withCapture { capture ->
        capture.enqueue(request)
        capture.start()
        capture.enqueue(request)
        assertNull(capture.readQueued())
        assertEquals(request, capture.readInterrupted())
    }

    @Test fun earlyJpegDoesNotMoveOrRemoveRawBeingWritten() = withCapture { capture ->
        capture.jpeg.writeBytes(byteArrayOf(1))
        capture.dng.writeBytes(byteArrayOf(2))
        capture.deferDng()
        capture.enqueue(request.copy(useDng = false))
        capture.start()
        assertEquals(capture.original(false), capture.keepOriginal(false, retainBackupDng = true))
        assertEquals(1L, capture.dng.length())
        assertNull(capture.readInterrupted())
        capture.dng.appendBytes(byteArrayOf(3))
        assertEquals(2L, capture.retainCompleted(true)?.length())
    }

    @Test fun shutterSnapshotSurvivesQueueAndCorruptionNeverGrantsPublication() = withCapture { capture ->
        val snapshot = CameraShotSettings(
            "kodak_portra_400", "kodak_2383", ColourIntent.BALANCED, ColorSpace.SRGB, 91,
            FrameSpec(FilmBorder.PRINT_WHITE, FrameLook(width = .05f)),
            keepGps = false, fastRender = false, fastNoise = false,
        )
        val frozen = request.copy(shotSettings = snapshot)
        capture.jpeg.writeBytes(byteArrayOf(15))
        capture.dng.writeBytes(byteArrayOf(25))
        capture.enqueue(frozen)
        assertEquals(frozen, capture.readQueued())
        capture.start()
        assertEquals(frozen, capture.readInterrupted())
        // A malformed v4 settings marker must never fall back to current public settings.
        val journal = capture.jpeg.resolveSibling(capture.jpeg.nameWithoutExtension + ".running")
        val props = java.util.Properties().apply { journal.inputStream().use { load(it) } }
        props.setProperty("shotSettings", "{}")
        journal.outputStream().use { props.store(it, null) }
        assertNull(capture.readInterrupted())
        assertNull(capture.readQueued())
        assertEquals(capture.original(false), capture.retainAvailablePrivate())
        assertEquals(15.toByte(), capture.original(false).readBytes().single())
        assertEquals(25.toByte(), capture.original(true).readBytes().single())
    }

    @Test fun dedicatedRawOnlyRequiresFrozenJournalAndPreservesTrueNegative() = withCapture { capture ->
        val snapshot = CameraShotSettings(
            "kodak_portra_400", "kodak_2383", ColourIntent.BALANCED, ColorSpace.SRGB, 91,
            FrameSpec.NONE, keepGps = false, fastRender = true, fastNoise = true,
            rawFraming = CameraRawFraming(3.4f,listOf(8192 to 6144),6.4f,true),
        )
        val frozen = request.copy(shotSettings = snapshot, dedicatedRawOnly = true)
        val bytes = byteArrayOf(5,19,42)
        capture.dng.writeBytes(bytes)
        capture.enqueue(frozen)
        assertEquals(frozen,capture.readQueued())
        assertEquals(false,capture.jpeg.exists())
        capture.start()
        assertEquals(frozen,capture.readInterrupted())
        val original = capture.keepOriginal(useDng = true)
        org.junit.Assert.assertArrayEquals(bytes,original.readBytes())
        assertNull(capture.readInterrupted())
    }
    private val request = SpCameraCaptureFiles.Request("kodak_portra_400", "MATRIX", -0.5f, true)
}
