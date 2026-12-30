/* Argentroom for Android — legacy stock carousel and modal lifecycle. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.argentroom.app.look.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.*
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi")
/** Real ViewModel, carousel and modal. The renderer pauses before publishing its first tile. */
class StockPreviewLifetimeTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
    private val store = ViewModelStore()
    private val gate = CompletableDeferred<Unit>()
    private val events = mutableListOf<String>()
    private val inputs = mutableListOf<LinearImage>()
    private val visible = mutableStateOf(true)
    private val suspended = mutableStateOf(false)
    private val source = mutableStateOf("photo-A")
    private val groups = listOf(DropdownGroup(
        "Stocks", List(8) { DropdownOption("s" + it, "Film " + it) },
    ))
    private val lane = Executor { it.run() }.asCoroutineDispatcher()
    private val model = StockPreviewViewModel(
        StockPreviewRenderer { _, params, _ ->
            val name = params.filmProfile
            events += "begin:" + name
            try {
                gate.await()
                events += "finish:" + name
                Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImageBitmap()
            } finally {
                events += "finally:" + name
            }
        },
        lane,
    )
    private val opens = mutableSetOf<Any>()
    private fun host(id: String) = StockPreviewHost(
        sourceUri = id, previews = model.previews, request = model::request,
        open = { token ->
            check(opens.add(token)); events += "open:" + id
            model.open(StockPreviewSession(
                key = "look", sourceUri = id,
                source = {
                    LinearImage(ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()), 1, 1)
                        .also { inputs += it }
                },
                paramsFor = { SpektraParams(filmProfile = it, printProfile = "paper") },
                toBitmap = { error("no JNI") },
            ), token)
        },
        close = { token ->
            check(opens.remove(token)); events += "close"
            model.close(token)
        },
    )

    private fun retainModel() {
        val provider = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>) = model as T
        })
        assertSame(model, provider[StockPreviewViewModel::class.java])
    }

    private fun mount(sheet: Boolean) {
        retainModel()
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSpReduceMotion provides true) {
                SpektraTheme(dark = true, dynamicColor = false) {
                    if (visible.value) {
                        val host = host(source.value)
                        if (sheet) StockPickerField(
                            label = "Film", selectedId = "s0", groups = groups, onSelect = {},
                            modifier = Modifier.testTag("open"), previewHost = host,
                        ) else FilmStockStrip(
                            selectedId = "s0", groups = groups, previewHost = host,
                            sourceKey = source.value, paused = suspended.value, onSelect = {},
                        )
                    }
                }
            }
        }
        if (sheet) compose.onNodeWithTag("open").performClick()
        settle()
        assertEquals(1, opens.size)
        assertEquals(1, inputs.size)
        assertEquals(1, events.count { it.startsWith("begin:") })
    }

    private fun settle() {
        compose.waitForIdle()
        compose.runOnUiThread { shadowOf(Looper.getMainLooper()).idle() }
        compose.waitForIdle()
    }

    private val begun get() = events.count { it.startsWith("begin:") }
    private val finished get() = events.count { it.startsWith("finish:") }

    private fun checkLifecycle(sheet: Boolean, rebind: Boolean = false) {
        mount(sheet)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
            compose.mainClock.advanceTimeBy(1, ignoreFrameDuration = true)
            compose.runOnUiThread { assertTrue(opens.isEmpty()) }
        } finally { compose.mainClock.autoAdvance = true }
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        if (rebind) compose.runOnIdle { source.value = "photo-B" }
        settle()
        compose.runOnIdle { gate.complete(Unit) }
        settle()
        assertEquals(1, begun)
        assertEquals(0, finished)
        assertEquals(1, inputs.size)
        assertTrue(model.previews.value.images.values.none { it != null })
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        settle()
        assertEquals(1, opens.size)
        assertEquals(if (rebind) 2 else 1, inputs.size)
        assertEquals(source.value, model.previews.value.sourceUri)
        assertTrue(finished > 0)
        assertEquals(finished, model.previews.value.images.values.count { it != null })
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
        settle()
        assertTrue(opens.isEmpty())
        compose.runOnIdle { visible.value = false }
        settle()
        assertTrue(opens.isEmpty())
        compose.runOnIdle { store.clear() }
        assertTrue(inputs.all { runCatching { it.acquireDataLease().close() }.isFailure })
    }

    @Test fun carouselStopsAtPause() = checkLifecycle(false)
    @Test fun browserStopsAtPause() = checkLifecycle(true)
    @Test fun carouselOnlyResumesWithCurrentPhoto() = checkLifecycle(false, true)
    @Test fun browserOnlyResumesWithCurrentPhoto() = checkLifecycle(true, true)
    @Test fun previewDragPauseStillWorks() {
        mount(false)
        compose.runOnIdle { suspended.value = true }
        settle()
        compose.runOnIdle { gate.complete(Unit) }
        settle()
        assertTrue(opens.isEmpty())
        assertTrue(events.none { it.startsWith("finish:") })
        compose.runOnIdle { suspended.value = false }
        settle()
        assertTrue(finished > 0)
        compose.runOnIdle { visible.value = false }
        settle()
        compose.runOnIdle { store.clear() }
    }

    @Test fun cancelledProducerReturningAfterAReopenCannotTouchTheNewRequest() {
        val oldPending = CompletableDeferred<Unit>()
        val stale = Any()
        val next = Any()
        val otherHost = host("photo-A")
        retainModel()
        fun frame() = LinearImage(ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()), 1, 1)
        compose.runOnUiThread {
            model.open(StockPreviewSession(
                key = "look", sourceUri = "photo-A",
                source = {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        events += "start-source"
                        oldPending.await()
                        frame().also { inputs += it }
                    }
                },
                paramsFor = { SpektraParams(filmProfile = it, printProfile = "paper") },
                toBitmap = { error("no JNI") },
            ), stale)
            model.request("s1")
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("start-source" in events)
            model.close(stale)
            kotlinx.coroutines.runBlocking { otherHost.open(next) }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, events.count { it.startsWith("begin:") })
            oldPending.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(model.previews.value.images.containsKey("s1"))
            otherHost.request("s1")
            gate.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, begun)
            assertEquals(1, finished)
            otherHost.close(next)
            store.clear()
            assertTrue(inputs.all { runCatching { it.acquireDataLease().close() }.isFailure })
        }
    }

    private fun overlap(newSource: String) {
        val oldPending = CompletableDeferred<Unit>()
        val first = Any()
        val second = Any()
        val active = host(newSource)
        retainModel()
        compose.runOnUiThread {
            model.open(StockPreviewSession(
                key = "look", sourceUri = "photo-A",
                source = {
                    events += "start-source"
                    oldPending.await()
                    LinearImage(ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()), 1, 1)
                        .also { inputs += it }
                },
                paramsFor = { SpektraParams(filmProfile = it, printProfile = "paper") },
                toBitmap = { error("no JNI") },
            ), first)
            model.request("s1")
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("start-source" in events)
            kotlinx.coroutines.runBlocking { active.open(second) }
            model.close(first)
            active.request("s1")
            shadowOf(Looper.getMainLooper()).idle()
            oldPending.complete(Unit)
            gate.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, finished)
            assertEquals(newSource, model.previews.value.sourceUri)
            assertNotNull(model.previews.value.images["s1"])
            active.close(second)
            store.clear()
            assertTrue(inputs.all { runCatching { it.acquireDataLease().close() }.isFailure })
        }
    }

    @Test fun bindingANewLookDuringAcquisition() = overlap("photo-B")
    @Test fun secondOwnerDuringAcquisition() = overlap("photo-A")
}
