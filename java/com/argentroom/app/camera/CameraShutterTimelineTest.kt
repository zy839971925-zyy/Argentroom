// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraShutterTimelineTest {
    // Deliberately equal values with different identity: a replacement is a different session.
    private data class Lens(val route: String)

    @Test fun absoluteDeadlineSurvivesSlowFramesAndFiresExactlyOnce() {
        val timer = CameraShutterTimer<Lens>()
        val main = Lens("main")
        timer.arm(main, CameraSaveChoice.ALBUM, 3, 100L)
        val original = requireNotNull(timer.ticket)
        assertEquals(CameraShutterTimer.Tick.Wait(1000), timer.tick(original, main, true, 100L))
        assertEquals(CameraShutterTimer.Tick.Wait(990), timer.tick(original, main, true, 2110L))
        assertEquals(1, timer.remaining)
        assertEquals(CameraShutterTimer.Tick.Fire(CameraSaveChoice.ALBUM), timer.tick(original, main, true, 3280L))
        assertEquals(CameraShutterTimer.Tick.Done, timer.tick(original, main, true, 3281L))
        assertEquals(0, timer.remaining)
    }

    @Test fun newLensWithEvenAnIdenticalRouteCannotInheritAnArmedShutter() {
        val timer = CameraShutterTimer<Lens>()
        val first = Lens("tele")
        val second = Lens("tele")
        timer.arm(first, CameraSaveChoice.APP_ONLY, 3, 2000L)
        val ticket = requireNotNull(timer.ticket)
        assertEquals(CameraShutterTimer.Tick.Done, timer.tick(ticket, second, true, 4000L))
        assertNull(timer.ticket)
        assertEquals(CameraShutterTimer.Tick.Done, timer.tick(ticket, first, true, 8000L))
    }

    @Test fun cancelThenRearmAtSameDestinationDoesNotLetTheOldCallbackFire() {
        val timer = CameraShutterTimer<Lens>()
        val lens = Lens("wide")
        timer.arm(lens, CameraSaveChoice.ALBUM, 3, 0L)
        val prior = requireNotNull(timer.ticket)
        timer.cancel()
        timer.arm(lens, CameraSaveChoice.ALBUM, 10, 2500L)
        val next = requireNotNull(timer.ticket)
        assertEquals(CameraShutterTimer.Tick.Done, timer.tick(prior, lens, true, 3500L))
        assertSame(next, timer.ticket)
        assertEquals(CameraShutterTimer.Tick.Wait(1000), timer.tick(next, lens, true, 3500L))
        assertEquals(CameraShutterTimer.Tick.Fire(CameraSaveChoice.ALBUM), timer.tick(next, lens, true, 12500L))
    }

    @Test fun unavailableSessionAtTheDeadlineDoesNotFireOrRearm() {
        val timer = CameraShutterTimer<Lens>()
        val lens = Lens("main")
        timer.arm(lens, CameraSaveChoice.APP_ONLY, 3, 0L)
        val old = requireNotNull(timer.ticket)
        assertEquals(CameraShutterTimer.Tick.Done, timer.tick(old, lens, false, 3000L))
        assertEquals(CameraShutterTimer.Tick.Done, timer.tick(old, lens, true, 3001L))
        assertNull(timer.ticket)
    }
}
