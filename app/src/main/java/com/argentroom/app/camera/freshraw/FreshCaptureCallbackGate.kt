// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Exactly one RAW completion or pre-RAW failure, independently one JPEG companion. */
internal class FreshCaptureCallbackGate {
    private enum class State { OPEN, WRITING, TERMINAL }
    private val state = AtomicReference(State.OPEN)
    private val companion = AtomicBoolean(false)

    fun beginRaw(): Boolean = state.compareAndSet(State.OPEN, State.WRITING)
    fun completeRaw(): Boolean = state.compareAndSet(State.WRITING, State.TERMINAL)
    // An error after a RAW writer has acquired its ImageProxy must not discard
    // that already-owned original. Let the exact match/write conclude.
    fun failBeforeRaw(): Boolean = state.compareAndSet(State.OPEN, State.TERMINAL)
    fun beginCompanion(): Boolean = companion.compareAndSet(false, true)
}
