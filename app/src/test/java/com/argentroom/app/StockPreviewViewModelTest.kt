package com.argentroom.app

import com.argentroom.app.look.*
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [StockPreviewViewModel] (#280) around its pure [StockPreviewQueue]: what the tiles show
 * while rendering, which stock renders first, when the photo copy is made, reused and closed,
 * and that a failure leaves a tile that can be asked for again. The renderer is a fake that
 * logs which stock it rendered; the background lane runs inline on the calling thread.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class StockPreviewViewModelTest {
    private val inline = Executor { it.run() }.asCoroutineDispatcher()

    private class FakeRenderer : StockPreviewRenderer {
        val rendered = mutableListOf<String>()
        val failOnce = mutableSetOf<String>()
        override suspend fun render(
            image: LinearImage,
            params: SpektraParams,
            toBitmap: (com.argentroom.engine.SimResult) -> android.graphics.Bitmap,
        ): ImageBitmap {
            val id = params.filmProfile
            if (failOnce.remove(id)) error("render of $id failed")
            // Build the tile before logging it, so a tile that could not be made never
            // looks like a successful render.
            val tile = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
                .asImageBitmap()
            rendered += id
            return tile
        }
    }

    /** Counts the photo copies a session makes, and keeps them to check they were closed. */
    private class Sources(val returnsNull: Boolean = false) {
        val made = mutableListOf<LinearImage>()
        suspend fun make(): LinearImage? {
            if (returnsNull) return null
            val b = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder())
            return LinearImage(b, 1, 1).also { made += it }
        }
    }

    private fun session(key: Any, sources: Sources, sourceUri: String? = null) = StockPreviewSession(
        key = key,
        sourceUri = sourceUri,
        source = { sources.make() },
        paramsFor = { SpektraParams(filmProfile = it, printProfile = "paper") },
        toBitmap = { error("the fake renderer never calls toBitmap") },
    )

    private fun isClosed(image: LinearImage) = runCatching { image.acquireDataLease().close() }.isFailure

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun contactWindowSettlesBeforeWorkAndNeverRequeuesAnInvisibleSheet() = runTest {
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        val sources = Sources()
        val input = MutableStateFlow(emptyList<String>())
        val updates = mutableListOf<ContactFrames>()
        val photo = LiveContact("photo", Any(), Mutex(), { true },
            { session("look", sources, "photo") }, model::renderTile)
        val job = launch { photo.watch(input) { updates += it } }
        runCurrent()
        input.value = listOf("passed-by")
        advanceTimeBy(CONTACT_SETTLE_MS - 1)
        input.value = emptyList()
        advanceUntilIdle()
        assertTrue(renderer.rendered.isEmpty())
        assertTrue(sources.made.isEmpty())
        input.value = List(CONTACT_FRAME_LIMIT + 2) { "s$it" }
        advanceUntilIdle()
        assertEquals(List(CONTACT_FRAME_LIMIT) { "s$it" }, renderer.rendered)
        input.value = listOf("s2", "s2", "s3", "next")
        advanceUntilIdle()
        assertEquals(CONTACT_FRAME_LIMIT + 1, renderer.rendered.size)
        assertEquals("next", renderer.rendered.last())
        assertTrue(updates.all { it.images.size <= CONTACT_FRAME_LIMIT })
        assertTrue(updates.last().images.keys.containsAll(input.value))
        assertEquals(1, sources.made.size)
        assertTrue(model.previews.value.images.isEmpty()) // not retained by the main queue
        job.cancelAndJoin()
        assertTrue(isClosed(sources.made.single()))
    }

    @Test fun unavailableOrFailedProofLeavesTheOtherCardsUsable() = runTest {
        val renderer = FakeRenderer().apply { failOnce += "bad" }
        val model = StockPreviewViewModel(renderer, inline)
        val calls = mutableListOf<ContactFrames>()
        val frames = flowOf(listOf("bad", "good"))
        val sources = Sources()
        fun make(epoch: Any?, inputs: Sources) = LiveContact("photo", epoch, Mutex(), { true },
            { session("look", inputs, "photo") }, model::renderTile)
        make(null, sources).watch(frames) { calls += it }
        assertTrue(sources.made.isEmpty())
        assertTrue(calls.isEmpty())
        make(Any(), Sources(returnsNull = true)).watch(frames) { calls += it }
        assertTrue(calls.single().unavailable)
        assertTrue(renderer.rendered.isEmpty())
        make(Any(), sources).watch(frames) { calls += it }
        assertEquals(setOf("good"), calls.last().images.keys)
        assertFalse(calls.last().unavailable)
        assertTrue(isClosed(sources.made.single()))
    }

    @Test fun aFrameRetiredBetweenRenderAndPublicationCannotShowAFinishedTile() = runTest {
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        var live = true
        val sources = Sources()
        val calls = mutableListOf<ContactFrames>()
        val contact = LiveContact("same", Any(), Mutex(), { live }, { session("look", sources, "same") }) { s, img, id ->
            model.renderTile(s, img, id).also { live = false }
        }
        contact.watch(flowOf(listOf("first", "stale"))) { calls += it }
        assertEquals(listOf("first"), renderer.rendered)
        assertTrue(calls.single().unavailable)
        assertTrue(calls.single().images.isEmpty())
        assertTrue(isClosed(sources.made.single()))
    }

    @Test fun closeWaitsForTheLastReadAndTheNextSheetDoesNotRaceIt() = runTest {
        val model = StockPreviewViewModel(FakeRenderer(), inline)
        val lane = Mutex()
        val first = Sources()
        val second = Sources()
        val release = CompletableDeferred<Unit>()
        val calls = mutableListOf<ContactFrames>()
        val a = LiveContact("photo", Any(), lane, { true }, { session("a", first, "photo") }) { s, image, id ->
            withContext(NonCancellable) {
                release.await()
                assertFalse(isClosed(image))
                model.renderTile(s, image, id)
            }
        }
        val b = LiveContact("photo", Any(), lane, { true }, { session("b", second, "photo") }, model::renderTile)
        val old = launch { a.watch(flowOf(listOf("film"))) { calls += it } }
        advanceUntilIdle()
        old.cancel()
        val next = launch { b.watch(flowOf(listOf("paper"))) { calls += it } }
        advanceUntilIdle()
        assertFalse(isClosed(first.made.single()))
        assertTrue(second.made.isEmpty())
        release.complete(Unit)
        advanceUntilIdle()
        old.join()
        next.join()
        assertTrue(isClosed(first.made.single()))
        assertTrue(isClosed(second.made.single()))
        assertEquals(setOf("paper"), calls.single().images.keys)
    }


    @Test fun lookupOfAColdStockProfileDoesNotRunOnTheUiThread() = runTest {
        val ui = Thread.currentThread()
        val input = checkNotNull(Sources().make())
        val job = StockPreviewSession(
            key = "snapshot",
            source = { input },
            paramsFor = { id ->
                assertTrue(ui === Thread.currentThread())
                SpektraParams(filmProfile = id, printProfile = "paper")
            },
            retarget = {
                assertTrue(ui === Thread.currentThread())
                ProofBalance {
                    assertTrue(ui !== Thread.currentThread())
                    floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                }
            },
            toBitmap = { error("fake") },
        )
        val renderer = FakeRenderer()
        input.use {
            java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
                StockPreviewViewModel(renderer, worker).renderTile(job, it, "cold")
            }
        }
        assertEquals(listOf("cold"), renderer.rendered)
        assertTrue(isClosed(input))
    }

    @Test fun requestsBeforeTheSheetOpensShowPlaceholdersAndRenderNothing() {
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        model.request("a"); model.request("b"); idle()
        assertEquals(mapOf("b" to null, "a" to null), model.previews.value.images)
        assertTrue(renderer.rendered.isEmpty())
    }

    @Test fun openingRendersTheNewestRequestFirstFromOneCopyOfThePhoto() {
        val renderer = FakeRenderer()
        val sources = Sources()
        val model = StockPreviewViewModel(renderer, inline)
        model.request("a"); model.request("b"); model.request("c")
        model.open(session("look1", sources)); idle()
        assertEquals(listOf("c", "b", "a"), renderer.rendered)
        assertEquals(1, sources.made.size)
        val previews = model.previews.value.images
        assertEquals(setOf("a", "b", "c"), previews.keys)
        assertTrue(previews.values.all { it != null })
    }

    @Test fun aRenderedTileIsNotRenderedAgainWhenAskedTwice() {
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        model.open(session("look1", Sources()))
        model.request("a"); idle()
        model.request("a"); idle()
        assertEquals(listOf("a"), renderer.rendered)
    }

    @Test fun reopeningWithTheSameLookKeepsTilesAndThePhotoCopy() {
        val renderer = FakeRenderer()
        val sources = Sources()
        val model = StockPreviewViewModel(renderer, inline)
        model.open(session("look1", sources))
        model.request("a"); idle()
        model.close()
        model.open(session("look1", sources)); idle()
        assertEquals(listOf("a"), renderer.rendered)
        assertEquals(1, sources.made.size)
        assertFalse(isClosed(sources.made[0]))
        assertNotNull(model.previews.value.images["a"])
    }

    @Test fun aNewLookRerendersFinishedTilesFromANewCopyAndClosesTheOldOne() {
        val renderer = FakeRenderer()
        val sources = Sources()
        val model = StockPreviewViewModel(renderer, inline)
        model.open(session("look1", sources))
        model.request("a"); idle()
        model.open(session("look2", sources)); idle()
        assertEquals(listOf("a", "a"), renderer.rendered)
        assertEquals(2, sources.made.size)
        assertTrue(isClosed(sources.made[0]))
        assertFalse(isClosed(sources.made[1]))
        assertNotNull(model.previews.value.images["a"])
    }

    @Test fun changingPhotoNeverPublishesTheFirstPhotosPreviewForTheSecond() {
        val renderer = FakeRenderer()
        val sources = Sources()
        val model = StockPreviewViewModel(renderer, inline)
        val first = "content://photos/first"
        val second = "content://photos/second"
        model.open(session("unchanged-look", sources, first))
        model.request("a"); idle()
        val firstFrames = model.previews.value
        assertNotNull(firstFrames.forSource(first)["a"])
        assertTrue(firstFrames.forSource(second).isEmpty())
        assertTrue(firstFrames.forSource(null).isEmpty())

        model.open(session("unchanged-look", sources, second)); idle()
        val secondFrames = model.previews.value
        assertTrue(secondFrames.forSource(first).isEmpty())
        assertNotNull(secondFrames.forSource(second)["a"])
        assertEquals(listOf("a", "a"), renderer.rendered)
    }

    @Test fun nothingRendersWhileTheSheetIsClosed() {
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        model.open(session("look1", Sources()))
        model.close()
        model.request("a"); idle()
        assertTrue(renderer.rendered.isEmpty())
        assertTrue("a" in model.previews.value.images)
        assertNull(model.previews.value.images["a"])
        model.open(session("look1", Sources())); idle()
        assertEquals(listOf("a"), renderer.rendered)
    }

    @Test fun oneOwnerClosingDoesNotStopAnotherOwnersTiles() {
        // The Film & look strip and the browser sheet share the model: dismissing the sheet
        // must leave the strip rendering.
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        val strip = Any()
        val sheet = Any()
        model.open(session("look1", Sources()), strip)
        model.open(session("look1", Sources()), sheet)
        model.close(sheet)
        model.request("a"); idle()
        assertEquals(listOf("a"), renderer.rendered)
        model.close(strip)
        model.request("b"); idle()
        assertEquals(listOf("a"), renderer.rendered)
    }

    @Test fun aFailedTileDropsItsPlaceholderAndCanBeAskedForAgain() {
        val renderer = FakeRenderer().apply { failOnce += "a" }
        val model = StockPreviewViewModel(renderer, inline)
        model.open(session("look1", Sources()))
        model.request("a"); idle()
        assertFalse("a" in model.previews.value.images)
        model.request("a"); idle()
        assertEquals(listOf("a"), renderer.rendered)
        assertNotNull(model.previews.value.images["a"])
    }

    @Test fun noPhotoCopyMeansNoRenderAndNoStuckPlaceholder() {
        val renderer = FakeRenderer()
        val model = StockPreviewViewModel(renderer, inline)
        model.open(session("look1", Sources(returnsNull = true)))
        model.request("a"); idle()
        assertTrue(renderer.rendered.isEmpty())
        assertFalse("a" in model.previews.value.images)
    }

    @Test fun clearingTheViewModelClosesThePhotoCopy() {
        val sources = Sources()
        val model = StockPreviewViewModel(FakeRenderer(), inline)
        val store = ViewModelStore()
        val provider = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = model as T
        })
        assertTrue(provider[StockPreviewViewModel::class.java] === model)
        model.open(session("look1", sources))
        model.request("a"); idle()
        store.clear()
        assertTrue(isClosed(sources.made.single()))
    }
}
