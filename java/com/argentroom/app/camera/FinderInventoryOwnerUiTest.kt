// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ComposeHostActivityRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Controlled metadata reads, not a claim about telephoto support on an OEM phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FinderInventoryOwnerUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun providerReplacementCannotPublishOldSensorEvenForOneFrameOrFinishItLate() {
        val generation = mutableIntStateOf(0)
        val gate = (0..2).map { CompletableDeferred<Unit>() }
        val seen = java.util.concurrent.CopyOnWriteArrayList<Pair<Int, String>>()
        val calls = java.util.concurrent.CopyOnWriteArrayList<Int>()
        compose.setContent {
            val owner = generation.intValue
            val catalog = rememberFinderInventory(owner, "rear", true, "-") {
                calls += owner
                // HAL metadata calls can return late even after cancellation.
                withContext(NonCancellable) { gate[owner].await() }
                "sensor-$owner"
            }
            Text("$owner / $catalog")
            SideEffect { seen += owner to catalog }
        }
        compose.runOnIdle { gate[0].complete(Unit) }
        compose.waitUntil(5_000) { seen.lastOrNull() == (0 to "sensor-0") }
        compose.runOnIdle { Snapshot.withMutableSnapshot { generation.intValue = 1 } }; compose.waitForIdle()
        compose.waitUntil(5_000) { 1 in calls }
        assertFalse(seen.any { (owner, value) -> owner == 1 && value == "sensor-0" })
        compose.runOnIdle { Snapshot.withMutableSnapshot { generation.intValue = 2 } }; compose.waitForIdle()
        compose.waitUntil(5_000) { 2 in calls }
        compose.runOnIdle { gate[2].complete(Unit) }
        compose.waitUntil(5_000) { seen.lastOrNull() == (2 to "sensor-2") }
        compose.runOnIdle { gate[1].complete(Unit) }
        compose.waitForIdle()
        assertEquals(2 to "sensor-2", seen.last())
        assertFalse(seen.any { (owner, value) -> owner == 2 && value == "sensor-1" })
    }

    @Test fun sameDemandFromOutputSheetDoesNotScanThePublicCatalogAgain() {
        val selectingOutput = mutableStateOf(false)
        val raw = mutableStateOf(true)
        var calls = 0
        var current = ""
        compose.setContent {
            // Both UI inputs must be read so output-sheet changes genuinely recompose.
            val sheet = selectingOutput.value
            val demand = raw.value || sheet
            val catalog = rememberFinderInventory("provider", listOf("wide", "tele"), demand, "-") {
                calls++
                "public-metadata"
            }
            Text("Selected: $catalog")
            SideEffect { current = catalog }
        }
        compose.waitUntil(5_000) { current == "public-metadata" }
        repeat(3) {
            compose.runOnIdle { Snapshot.withMutableSnapshot { selectingOutput.value = !selectingOutput.value } }
            compose.waitForIdle()
        }
        assertEquals(1, calls)
        compose.runOnIdle { Snapshot.withMutableSnapshot { raw.value = false; selectingOutput.value = false } }; compose.waitForIdle()
        compose.waitUntil(5_000) { current == "-" }
        compose.runOnIdle { Snapshot.withMutableSnapshot { selectingOutput.value = true } }; compose.waitForIdle()
        compose.waitUntil(5_000) { current == "public-metadata" }
        assertEquals(2, calls)
    }
}
