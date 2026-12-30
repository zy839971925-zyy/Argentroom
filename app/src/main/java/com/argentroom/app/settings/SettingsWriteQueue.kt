// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One serialized writer, woken by an edit or explicit flush. Replacing a complete immutable
 * snapshot is idempotent even if a disk write landed before its acknowledgement failed. */
internal class SettingsWriteQueue<T>(
    private val loadLatest: suspend () -> Pair<Long, T>?,
    private val commit: suspend (T) -> Unit,
    private val onFailure: (Exception) -> Unit,
    private val backoffMs: List<Long> = listOf(100, 350),
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val acknowledged = MutableStateFlow(0L)
    private val failed = MutableStateFlow(false)
    val writeFailed = failed.asStateFlow()

    fun start(scope: CoroutineScope) = scope.launch {
        for (signal in wake) {
            for (attempt in 0..backoffMs.size) {
                try {
                    val (sequence, immutable) = loadLatest() ?: throw IOException("settings not loaded")
                    if (sequence > acknowledged.value) {
                        commit(immutable)
                        acknowledged.value = sequence
                    }
                    failed.value = false
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // Retry I/O failures only, never spin. A new edit/explicit retry can rearm.
                    if (error is IOException && attempt < backoffMs.size) {
                        delay(backoffMs[attempt])
                    } else {
                        failed.value = true
                        onFailure(error)
                        break
                    }
                }
            }
        }
    }

    fun isDurable(target: Long): Boolean = acknowledged.value >= target

    fun changed() { wake.trySend(Unit) }

    suspend fun flush(target: Long, timeoutMs: Long): Boolean {
        if (isDurable(target)) return true
        changed()
        return withTimeoutOrNull(timeoutMs) { acknowledged.first { it >= target } } != null
    }
}
