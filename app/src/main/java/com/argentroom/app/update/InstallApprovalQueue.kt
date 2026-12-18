/* Argentroom — one live OS confirmation per user-initiated session. GPL-3.0-only. */
package com.argentroom.app.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class InstallApproval<T>(val session: Int, val payload: T)

internal class InstallApprovalQueue<T> {
    private var current = -1
    private var presented = false
    private val data = MutableStateFlow<InstallApproval<T>?>(null)
    val pending = data.asStateFlow()

    @Synchronized fun begin(session: Int) { require(session >= 0); current = session; presented = false; data.value = null }
    @Synchronized fun isCurrent(session: Int) = current >= 0 && session == current
    @Synchronized fun offer(session: Int, payload: T) {
        if (isCurrent(session) && !presented && data.value == null) data.value = InstallApproval(session, payload)
    }
    @Synchronized fun take(approval: InstallApproval<T>): T? {
        if (approval !== data.value || !isCurrent(approval.session) || presented) return null
        presented = true
        data.value = null
        return approval.payload
    }
    @Synchronized fun end(session: Int) {
        if (isCurrent(session)) { current = -1; presented = false; data.value = null }
    }
}
