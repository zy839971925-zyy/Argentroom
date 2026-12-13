/* Argentroom · the editor owns speculative work, never the user's export. GPLv3. */
package com.argentroom.app.editor

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive

/**
 * One idle opportunity per edit. Stop speculative work when the editor is no longer
 * visible, not merely paused in split screen. Returning after an interruption starts
 * the normal debounce again; returning after a completed pass does not repeat it.
 *
 * Only the editor's waiting coroutine is a lifecycle child. The existing handoff in
 * [runSpeculativePrerender] decides whether the underlying flight can be cancelled
 * or is now owned by a real export. Never cancel that process-wide scope here.
 */
internal suspend fun Lifecycle.runVisiblePrerender(render: suspend CoroutineScope.() -> Unit) {
    var finished = false
    repeatOnLifecycle(Lifecycle.State.STARTED) {
        if (!finished) {
            render()
            ensureActive()
            finished = true
        }
    }
}
