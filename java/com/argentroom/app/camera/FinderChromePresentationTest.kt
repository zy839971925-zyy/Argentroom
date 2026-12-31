// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.view.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ComposeHostActivityRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FinderChromePresentationTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun aBackgroundHintCannotExpireUnseenAndOpeningReviewRetiresIt() {
        val resumed = mutableStateOf(false)
        val reviewing = mutableStateOf(false)
        val proof = mutableStateOf(SpShotPhase.DEVELOPING)
        val shown = java.util.concurrent.atomic.AtomicReference(FinderTeaching(false, false))
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                val hints = rememberFinderTeaching(1L, proof.value, reviewing.value, resumed.value, true)
                SideEffect { shown.set(hints) }
            }
            fun frame(ms: Long = 64) {
                compose.mainClock.advanceTimeBy(ms)
                compose.waitForIdle()
            }
            frame()
            compose.runOnIdle { proof.value = SpShotPhase.DONE; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
            frame(5_000)
            assertEquals(FinderTeaching(false, false), shown.get())
            compose.runOnIdle { resumed.value = true; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
            frame()
            assertEquals(FinderTeaching(true, false), shown.get())
            frame(1_000)
            assertEquals(FinderTeaching(true, true), shown.get())
            compose.runOnIdle { reviewing.value = true; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
            frame()
            assertEquals(FinderTeaching(false, false), shown.get())
            compose.runOnIdle { reviewing.value = false; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
            frame(2_000)
            assertEquals(FinderTeaching(true, false), shown.get())
            frame(4_500)
            assertEquals(FinderTeaching(false, false), shown.get())
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun typeAndPositionArePresentationOnlyAndCountRetainsLastAcceptedFile() {
        val phase = mutableStateOf(SpDrivePhase.IDLE)
        val id = mutableStateOf<Long?>(null)
        val device = mutableIntStateOf(Surface.ROTATION_270)
        var rotation = 0f
        var number = 0L
        compose.setContent {
            val r = rememberFinderControlRotation(device.intValue, Surface.ROTATION_0, true)
            val n = rememberAcceptedFrameNumber(8L, phase.value, id.value)
            SideEffect { rotation = r; number = n }
        }
        compose.waitForIdle()
        assertEquals(-90f, rotation, .01f); assertEquals(8L, number)
        for (pending in listOf(SpDrivePhase.ARMING, SpDrivePhase.EXPOSING, SpDrivePhase.FILING, SpDrivePhase.FAILED)) {
            compose.runOnIdle { phase.value = pending; id.value = 9L }
            compose.waitForIdle()
            assertEquals(8L, number)
        }
        compose.runOnIdle { phase.value = SpDrivePhase.QUEUED; id.value = 9L; device.intValue = Surface.ROTATION_0 }
        compose.waitForIdle()
        assertEquals(0f, rotation, .01f); assertEquals(9L, number)
    }
}
