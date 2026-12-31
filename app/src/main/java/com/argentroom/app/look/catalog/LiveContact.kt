/* Argentroom for Android — opt-in proofs for the visible phone contact sheet. GPLv3. */
package com.argentroom.app.look

import androidx.compose.ui.graphics.ImageBitmap
import com.argentroom.engine.LinearImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** At most eight 240px frames (≤1.76 MiB ARGB) plus one 320px linear copy (≤1.18 MiB). */
internal const val CONTACT_FRAME_LIMIT = 8
internal const val CONTACT_SETTLE_MS = 160L

internal data class ContactFrames(
    val images: Map<String, ImageBitmap> = emptyMap(),
    val unavailable: Boolean = false,
)

/**
 * One display generation only. No file, ViewModel cache or gallery entry is created.
 * The phone asks for the current visible window instead of feeding the ordinary stock
 * queue: changing the film must never re-render every tile scrolled past on an old look.
 */
internal class LiveContact(
    val uri: String,
    /** A new identity for each settled edit. Null while decoding, exporting or changing views. */
    val revision: Any?,
    private val lane: Mutex,
    private val isCurrent: () -> Boolean,
    private val session: () -> StockPreviewSession,
    private val render: suspend (StockPreviewSession, LinearImage, String) -> ImageBitmap,
) {
    /** Repeat the same guard at a UI event, even before its next recomposition. */
    fun canUseNow(): Boolean = revision != null && isCurrent()

    /** Main-thread observer; the session and render callback own their dispatcher switches. */
    suspend fun watch(windows: Flow<List<String>>, publish: (ContactFrames) -> Unit) {
        if (!canUseNow()) return
        // Film and paper may overlap briefly during a sheet transition. Do not let an old,
        // non-interruptible engine call compete with the first request on the new sheet.
        lane.withLock {
            var bound: StockPreviewSession? = null
            var source: LinearImage? = null
            val ready = linkedMapOf<String, ImageBitmap>()
            try {
                windows.distinctUntilChanged().collectLatest { window ->
                    check(isCurrent())
                    if (window.isEmpty()) return@collectLatest
                    val visible = window.distinct().take(CONTACT_FRAME_LIMIT)
                    if (visible.all { it in ready }) {
                        publish(ContactFrames(ready.toMap()))
                        return@collectLatest
                    }
                    delay(CONTACT_SETTLE_MS)
                    check(isCurrent())
                    val active = bound ?: session().also { bound = it }
                    val image = source ?: active.source()?.also { source = it }
                    checkNotNull(image)
                    for (id in visible) {
                        currentCoroutineContext().ensureActive()
                        check(isCurrent())
                        if (id in ready) continue
                        val tile = try {
                            render(active, image, id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // One failed stock keeps its box cover; the rest can still develop.
                            continue
                        }
                        currentCoroutineContext().ensureActive()
                        check(isCurrent())
                        if (ready.size == CONTACT_FRAME_LIMIT) {
                            ready.remove(ready.keys.first { it !in visible })
                        }
                        ready[id] = tile
                        publish(ContactFrames(ready.toMap()))
                    }
                    check(isCurrent())
                    if (visible.none { it in ready }) publish(ContactFrames(ready.toMap(), unavailable = true))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publish(ContactFrames(unavailable = true))
            } catch (_: OutOfMemoryError) {
                // These optional proofs must not make a full-resolution edit fail.
                ready.clear()
                publish(ContactFrames(unavailable = true))
            } finally {
                source?.close()
            }
        }
    }
}
