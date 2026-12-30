// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class SpCameraDriveTest {
    @Test fun shutterRequiresFreshFramesForegroundAndSpace() {
        fun allow(
            stream: Boolean = true, resumed: Boolean = true, bound: Boolean = true,
            issue: Boolean = false, busy: Boolean = false, film: Boolean = true, pending: Int = 0,
        ) = cameraCanExpose(stream, resumed, bound, issue, busy, film, pending)
        assertTrue(allow())
        assertTrue(allow(pending = CAMERA_QUEUE_LIMIT - 1))
        assertFalse(allow(stream = false))
        assertFalse(allow(resumed = false))
        assertFalse(allow(bound = false))
        assertFalse(allow(issue = true))
        assertFalse(allow(busy = true))
        assertFalse(allow(film = false))
        assertFalse(allow(pending = CAMERA_QUEUE_LIMIT))
        assertFalse(allow(pending = -1))
        assertEquals(ShotDelay.NOW, ShotDelay.NOW.next().next().next())
    }

    @Test fun theProofCannotPrecedeAnAcceptedFileOrResumeAfterLeaving() {
        val initial = SpDriveState()
        val launch = checkNotNull(initial.issue())
        val exposed = launch.started(1L).processed(1L, 43)
        assertEquals(43, exposed.processed(1L, 18).processPercent)
        assertSame(exposed, exposed.processed(1L, 101))
        assertNull(exposed.issue()) // second physical button before callback
        assertFalse(spShowContact(exposed, 0, 71, true, false))
        assertEquals(SpDrivePhase.FAILED, exposed.finish(1, 71).phase) // no file handoff
        val filing = exposed.filing(1)
        assertTrue(filing.busy)
        assertSame(filing, filing.processed(1, 100))
        val retained = filing.retained(1)
        assertFalse(retained.busy)
        assertFalse(spShowContact(retained, 0, 71, true, false))
        assertSame(retained, retained.finish(1, null))
        assertSame(filing, filing.retained(0))
        val failed = filing.finish(1, null)
        assertFalse(failed.busy)
        assertFalse(spShowContact(failed, 0, 71, true, false))
        assertSame(failed, failed.finish(1, 71))
        val saved = filing.finish(1, 71)
        assertTrue(spShowContact(saved, 0, 71, true, false))
        assertFalse(spShowContact(saved, 1, 71, true, false))
        assertFalse(spShowContact(saved, 0, 72, true, false))
        assertFalse(spShowContact(saved, 0, 71, false, false))
        assertFalse(spShowContact(saved, 0, 71, true, true))
        val second = checkNotNull(saved.issue())
        assertFalse(second.started)
        assertNull(second.processPercent)
        assertSame(second, second.finish(1, null))
        assertSame(second, second.started(1))
        assertSame(second, second.processed(1, 90))
        assertSame(second, second.filing(1))
        // Some devices do not report exposure start or progress.
        val fallback = second.filing(2).finish(2, 72)
        assertTrue(spShowContact(fallback, 1, 72, true, false))
        assertFalse(fallback.started)
    }

    @Test fun tinyMovesRemainContinuousAndZoomIgnoresDelayedAcknowledgements() {
        val slow = FilmDrag()
        var current = 0f
        repeat(150) { current = slow.step(current, .002f) }
        assertEquals(.3f, current, 0f)
        repeat(150) { current = slow.step(current, -.002f) }
        assertEquals(0f, current, 0f)
        repeat(100) { current = slow.step(0f, .007f) }
        assertEquals(.7f, current, 0f) // no recomposition yet
        slow.release()
        assertEquals(1.1f, slow.step(1f, .1f), 0f)
        assertEquals(4f, slow.step(1.1f, 100f), 0f)
        assertEquals(3.9f, slow.step(4f, -.1f), 0f)
        assertEquals(-4f, slow.step(3.9f, -500f), 0f)
        assertEquals(-4f, slow.step(-4f, Float.NaN), 0f)
        val pinch = LensPinch()
        repeat(3) { pinch.step(1f, 1.25f, .6f, 5f) }
        assertEquals(2.44140625f, pinch.step(1f, 1.25f, .6f, 5f), 1e-5f)
        assertEquals(5f, pinch.step(1f, 3f, .6f, 5f), 0f)
        assertEquals(.6f, pinch.step(1f, .1f, .6f, 5f), 0f)
        pinch.release()
        assertEquals(1.5f, pinch.step(1.5f, 1f, .6f, 5f), 0f)
    }

    @Test fun slowMovementsTickOnlyOnceAcrossOneTenthBoundaries() {
        val drag = FilmDrag()
        val moves = List(200) { drag.notch(0f, .005f) }.filterNotNull()
        assertEquals((1..10).map { it / 10f }, moves)
        assertTrue(List(12) { drag.notch(0f, -.002f) }.all { it == null })
        drag.release()
        assertNull(drag.notch(-1f, .01f))
        assertEquals(-.9f, requireNotNull(drag.notch(-1f, .08f)), 0f)
    }

    @Test fun noHardwareReleaseWithoutAValidDownEvenAroundPermissionDialogs() {
        val l = CameraKeyLatch()
        fun key(code: Int, down: Boolean, repeat: Boolean = false, canceled: Boolean = false, ready: Boolean = true) =
            l.accept(code, down, repeat, canceled, ready)
        assertEquals(HardwareRelease.SYSTEM, key(24, false))
        assertEquals(HardwareRelease.HANDLED, key(24, true))
        assertEquals(HardwareRelease.HANDLED, key(24, true, repeat = true))
        assertEquals(HardwareRelease.SHOOT, key(24, false))
        assertEquals(HardwareRelease.SYSTEM, key(24, false))
        assertEquals(HardwareRelease.HANDLED, key(25, true))
        assertEquals(HardwareRelease.HANDLED, key(25, false, canceled = true))
        assertEquals(HardwareRelease.HANDLED, key(24, true))
        assertEquals(HardwareRelease.SYSTEM, key(25, true))
        assertEquals(HardwareRelease.SYSTEM, key(24, false))
        assertEquals(HardwareRelease.SYSTEM, key(25, false))
        assertEquals(HardwareRelease.HANDLED, key(27, true))
        assertEquals(HardwareRelease.SYSTEM, key(27, false, ready = false))
        assertEquals(HardwareRelease.SYSTEM, key(27, false))
        assertEquals(HardwareRelease.SYSTEM, key(25, true, ready = false))
    }

    @Test fun levelRequiresLeavingTheWiderBandBeforeBuzzingAgain() {
        assertTrue(levelAligned(false, -1f))
        assertTrue(levelAligned(true, 2f))
        assertFalse(levelAligned(false, 2f))
        assertFalse(levelAligned(true, -2.5f))
        assertFalse(levelAligned(true, Float.NaN))
    }

    @Test fun jpegFramingWinsWhileZoomStateIsMissingStaleOrNotUnity() {
        assertTrue(rawMatchesFraming(1f, true, false))
        for (unsupported in listOf(null, 2f, .99f, 1.01f, Float.NaN)) {
            assertFalse(rawMatchesFraming(unsupported, true, false))
        }
        assertFalse(rawMatchesFraming(1f, false, false))
        assertFalse(rawMatchesFraming(1f, true, true))
    }

    @Test fun failedAndStaleRequestsDoNotPaintAFalseLock() {
        val stale = LensToken()
        val first = stale.next()
        val second = stale.next()
        assertFalse(stale.accepts(first))
        assertTrue(stale.accepts(second))
        stale.close()
        assertFalse(stale.accepts(second))
        assertEquals(FocusReading.REJECTED, focusReading(true, false))
        assertEquals(FocusReading.REJECTED, focusReading(false, false))
        assertEquals(FocusReading.METERED, focusReading(false, true))
        assertEquals(FocusReading.HELD, focusReading(true, true))
        val e = checkNotNull(SensorExposure.read(-3, -6, 6, 1f / 3f))
        assertEquals(-1f, e.ev, .00001f)
        assertTrue(e.accepts(0))
        assertFalse(e.accepts(-3))
        assertFalse(e.accepts(-7))
        assertNull(SensorExposure.read(0, 0, 0, 1f))
        assertNull(SensorExposure.read(0, -1, 4, Float.NaN))
        assertNull(SensorExposure.read(0, -1, 4, 0f))
    }

    @Test fun aCornerToCornerTransferIsContinuousAndNeverBecomesAFullSurfaceReadback() {
        val cases = listOf(
            Rect(0f, 72f, 390f, 592f) to Rect(20f, 731f, 76f, 787f),
            Rect(88f, 31f, 541f, 341f) to Rect(602f, 7f, 658f, 63f),
            Rect(4f, 115f, 186f, 247f) to Rect(12f, 270f, 68f, 326f),
        )
        for ((from, to) in cases) {
            var previous = from
            for (i in 0..240) {
                val pose = checkNotNull(contactPose(from, to, i / 240f))
                assertTrue(pose.opacity in 0f..1f && pose.reveal in 0f..1f)
                assertTrue(abs(pose.degrees) < 4f)
                assertFalse(pose.bounds.isEmpty)
                assertTrue((pose.bounds.center - previous.center).getDistance() < 9f)
                previous = pose.bounds
            }
            assertEquals(to.center.x, previous.center.x, .001f)
            assertEquals(to.center.y, previous.center.y, .001f)
            assertEquals(to.width, previous.width, .001f)
            assertEquals(0f, checkNotNull(contactPose(from, to, 1f)).opacity, .000001f)
            assertNull(contactPose(Rect.Zero, to, .5f))
            assertNull(contactPose(from, to, Float.NaN))
        }
        assertNull(cameraThumbSample(0, 1, 384))
        assertNull(cameraThumbSample(140, 180, 0))
        for (edge in listOf(288, 384, 385, 767, 768, 1920, 4032, 8192, 16384, 32000, Int.MAX_VALUE)) {
            val sample = checkNotNull(cameraThumbSample(edge, 100, 384))
            assertTrue(sample > 0 && sample and (sample - 1) == 0)
            assertTrue(edge / sample < 768)
            assertTrue(edge < 384 || edge / sample >= 384)
        }
    }

    @Test fun actualFailureReasonIsTerminalAndNeverLeaksIntoASubsequentShutter(){
        val active=checkNotNull(SpDriveState().issue()).started(1)
        val failed=active.finish(1,null,CameraCaptureFailure.REJECTED)
        assertEquals(SpDrivePhase.FAILED,failed.phase)
        assertEquals(CameraCaptureFailure.REJECTED,failed.failure)
        assertTrue(failed.failure.canTryBasicConnection())
        assertSame(failed,failed.finish(1,1,CameraCaptureFailure.WRITE))
        val next=checkNotNull(failed.issue())
        assertNull(next.failure)
        assertSame(next,next.finish(1,null,CameraCaptureFailure.TIMEOUT))
        assertNull(next.filing(2).finish(2,5,CameraCaptureFailure.WRITE).failure)
        assertFalse(CameraCaptureFailure.PREPARE.canTryBasicConnection())
        assertFalse(CameraCaptureFailure.WRITE.canTryBasicConnection())
        assertFalse(CameraCaptureFailure.FILING.canTryBasicConnection())
        assertFalse((null as CameraCaptureFailure?).canTryBasicConnection())
    }


    @Test fun actualMissingRawPairCanQueueItsJpegWithoutHidingFailureOrTakingAnotherShot(){
        val state=checkNotNull(SpDriveState().issue()).started(1).filing(1)
        val actual=state.finish(1,27,CameraCaptureFailure.TIMEOUT,rawUnavailable=true)
        assertEquals(SpDrivePhase.QUEUED,actual.phase)
        assertTrue(actual.rawUnavailable)
        assertEquals(CameraCaptureFailure.TIMEOUT,actual.failure)
        assertFalse(actual.busy)
        assertEquals(27L,actual.shotId)
        val next=checkNotNull(actual.issue())
        assertFalse(next.rawUnavailable)
        assertNull(next.failure)
    }
}
