// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Owns an explicit request to inspect one captured negative. Waiting for development
 * must leave the shutter usable; checking a file's identity is a separate, short phase.
 * A pause revokes the request even if a provider only returns after the finder resumes.
 * Access this owner on the finder/UI thread; [readable] performs its own background I/O.
 */
internal class FinderOriginalNavigation(
    private val scope: CoroutineScope,
    private val readable: suspend (Uri) -> Boolean,
) {
    private var owner: Any? = null
    private var job: Job? = null
    var latest by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set
    var verifying by mutableStateOf(false)
        private set

    fun cancelLatest() { if (latest) cancel() }

    fun cancel() {
        val departing = job
        clear()
        departing?.cancel()
    }

    private fun clear() {
        owner = null
        job = null
        latest = false
        waiting = false
        verifying = false
    }

    private fun launch(isLatest: Boolean, work: suspend (Any) -> Unit) {
        if (owner != null) return
        val token = Any()
        owner = token
        latest = isLatest
        verifying = !isLatest
        // Install ownership before even a synchronous completion or reentrant navigation.
        val pending = scope.launch(start = CoroutineStart.LAZY) {
            try { work(token) } finally { if (owner === token) clear() }
        }
        job = pending
        if (!pending.start() && owner === token) clear()
    }

    /** Archive edit and long-press comparison have the same single-owner read contract. */
    fun check(source: Uri, stillCurrent: () -> Boolean, show: (Boolean) -> Unit) {
        launch(false) { request ->
            val available = readable(source)
            if (owner === request && stillCurrent()) show(available)
        }
    }

    fun openLatest(
        target: CameraEditorTarget, captureToken: Long?, previous: Uri?,
        attempts: StateFlow<CameraReviewAttempt?>, shots: StateFlow<List<SpCameraShot>>,
        allowed: () -> Boolean, onOpen: (Uri) -> Unit, unavailable: () -> Unit,
    ) {
        fun current(): CameraEditorTarget? {
            val attempt = attempts.value
            return if (attempt?.token == captureToken) resolveCameraEditorTarget(attempt, shots.value, previous) else null
        }
        launch(true) { request ->
            val initial = current()
            if (!target.sameShot(initial)) return@launch
            waiting = initial?.waitingForEditor() == true
            val ready = awaitCameraEditorTarget(target, captureToken, attempts, shots, previous)
            if (owner !== request) return@launch
            waiting = false
            if (ready == null) {
                // Another capture superseding this one is deliberate, not a missing negative.
                if (target.sameShot(current()) && allowed()) unavailable()
                return@launch
            }
            if (!allowed()) return@launch
            verifying = true
            val source = ready.original
            val available = readable(source)
            val actual = current()
            if (owner !== request || !allowed() || !target.sameShot(actual) ||
                actual?.original != source || !actual.readyForEditor()) return@launch
            if (available) onOpen(source) else unavailable()
        }
    }
}
