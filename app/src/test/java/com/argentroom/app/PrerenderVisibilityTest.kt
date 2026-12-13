/* Argentroom · stopped editors cannot spend a full-size render. GPLv3. */
package com.argentroom.app

import android.os.Looper
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.argentroom.app.editor.runVisiblePrerender
import com.argentroom.app.render.PrerenderFlight
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Real Lifecycle, Compose effect and flight. A pair of gates stands in for the delayed
 * admission checks and the native call. No wall-clock sleeps or renderer timing assumptions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrerenderVisibilityTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private var owner by mutableStateOf(Owner())
    private var edit by mutableStateOf("a")
    private val admission = CompletableDeferred<Unit>()
    private val finish = CompletableDeferred<Unit>()
    private val attempts = mutableListOf<String>()
    private val started = mutableListOf<String>()
    private val stored = mutableListOf<String>()
    private val released = mutableListOf<String>()
    private val process = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager = PrerenderFlight(scope = process)
    private var explicit = false

    private fun mount(initial: Lifecycle.State = Lifecycle.State.RESUMED) {
        owner.lifecycle.currentState = initial
        compose.setContent {
            val lifecycle = owner.lifecycle
            val key = edit
            LaunchedEffect(lifecycle, key) {
                lifecycle.runVisiblePrerender {
                    if (explicit) return@runVisiblePrerender
                    attempts += key
                    admission.await()
                    val flight = manager.launch(key) {
                        started += key
                        try {
                            finish.await()
                            stored += key
                            true
                        } finally {
                            released += key
                        }
                    }
                    // The existing editor handoff: speculation is owned by the waiting
                    // effect until an export takes responsibility for settling the flight.
                    try {
                        flight.await()
                    } catch (cancelled: CancellationException) {
                        if (!explicit) flight.cancel()
                        throw cancelled
                    }
                }
            }
        }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun move(to: Lifecycle.State) {
        compose.runOnIdle { owner.lifecycle.currentState = to }
        settle()
    }

    @After fun dispose() {
        val registry = owner.lifecycle
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            move(Lifecycle.State.DESTROYED)
        }
        process.cancel()
        settle()
        assertEquals(started, released)
    }

    @Test fun editingWhileHiddenOnlyRunsTheNewestKeyAndDoesNotRepeatACompletedPass() {
        mount(Lifecycle.State.CREATED)
        admission.complete(Unit)
        compose.runOnIdle { edit = "b" }
        settle()
        assertTrue(attempts.isEmpty())
        assertTrue(started.isEmpty())
        move(Lifecycle.State.RESUMED)
        finish.complete(Unit)
        settle()
        assertEquals(listOf("b"), stored)
        move(Lifecycle.State.CREATED)
        move(Lifecycle.State.RESUMED)
        assertEquals(listOf("b"), attempts)
        assertEquals(listOf("b"), started)
    }

    @Test fun stoppingInterruptsTheDebounceAndUnclaimedWorkButSplitScreenDoesNot() {
        mount()
        move(Lifecycle.State.CREATED)
        admission.complete(Unit)
        settle()
        assertTrue(started.isEmpty())
        move(Lifecycle.State.RESUMED)
        assertEquals(listOf("a", "a"), attempts)
        assertEquals(listOf("a"), started)
        move(Lifecycle.State.STARTED)
        assertEquals("a", manager.inFlightKey())
        move(Lifecycle.State.CREATED)
        assertNull(manager.inFlightKey())
        assertEquals(started, released)
        finish.complete(Unit)
        settle()
        assertTrue(stored.isEmpty())
        move(Lifecycle.State.STARTED)
        assertEquals(listOf("a"), stored)
    }

    @Test fun newOwnerDoesNotKeepThePreviousEditorsWaitingJob() {
        mount()
        admission.complete(Unit)
        settle()
        assertEquals("a", manager.inFlightKey())
        val old = owner
        compose.runOnIdle {
            owner = Owner().also { it.lifecycle.currentState = Lifecycle.State.CREATED }
        }
        settle()
        assertNull(manager.inFlightKey())
        assertEquals(listOf("a"), released)
        compose.runOnIdle { old.lifecycle.currentState = Lifecycle.State.DESTROYED }
        move(Lifecycle.State.RESUMED)
        finish.complete(Unit)
        settle()
        assertEquals(listOf("a"), stored)
        assertEquals(listOf("a", "a"), started)
    }

    @Test fun explicitlyJoinedExportFinishesEvenIfTheEditorIsDestroyed() {
        mount()
        admission.complete(Unit)
        settle()
        val joined = compose.runOnIdle {
            explicit = true
            process.async(start = CoroutineStart.UNDISPATCHED) { manager.settle("a") }
        }
        assertFalse(joined.isCompleted)
        move(Lifecycle.State.CREATED)
        move(Lifecycle.State.DESTROYED)
        assertEquals("a", manager.inFlightKey())
        assertTrue(released.isEmpty())
        finish.complete(Unit)
        settle()
        assertTrue(joined.isCompleted)
        assertTrue(runBlocking { joined.await() })
        assertEquals(listOf("a"), stored)
        assertEquals(started, released)
    }
}
