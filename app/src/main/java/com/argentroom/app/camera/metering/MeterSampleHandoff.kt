// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/** A bounded bridge from a single camera binding's analyzer to its UI owner.
 *
 * Only the most recent immutable sample can be queued. A visibility transition
 * revokes even a sample already being read on the analyzer; closing the binding
 * revokes queued work too. No CameraX image/plane escapes the analyzer. The
 * callback executes on the scheduler's UI thread, not the camera worker.
 */
internal class MeterSampleHandoff<T : Any>(
    private val schedule: (() -> Unit) -> Boolean,
    private val publish: (T) -> Unit,
) : AutoCloseable {
    private var visible = false
    private var closed = false
    private var epoch = 0L
    private var queued = false
    private var latest: T? = null

    @Synchronized
    fun setVisible(value: Boolean) {
        if (closed || visible == value) return
        visible = value
        epoch++
        latest = null
    }

    @Synchronized
    fun beginSample(): Long? = epoch.takeIf { visible && !closed }

    /** A non-null ticket must have been obtained before reading the image. */
    fun offer(ticket: Long, sample: T): Boolean {
        val post = synchronized(this) {
            if (closed || !visible || ticket != epoch) return false
            latest = sample
            if (queued) false else { queued = true; true }
        }
        if (post && !schedule(::deliver)) {
            synchronized(this) { queued = false; latest = null }
            return false
        }
        return true
    }

    @Synchronized
    private fun deliver() {
        queued = false
        val value = latest
        latest = null
        // The small UI assignment is serialized with close and visibility;
        // once either returns, no superseded value can be published later.
        if (visible && !closed && value != null) publish(value)
    }

    @Synchronized
    override fun close() {
        closed = true
        visible = false
        epoch++
        latest = null
    }
}
