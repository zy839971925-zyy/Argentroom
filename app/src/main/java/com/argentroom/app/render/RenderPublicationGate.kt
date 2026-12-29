/*
 * Argentroom for Android — monotonic render publication gate. GPLv3.
 */
package com.argentroom.app.render

internal enum class RenderPublicationPriority(internal val rank: Int) {
    DRAFT(1),
    SETTLE(2),
    EXPORT(3),
}

internal class RenderPublicationTicket internal constructor(
    internal val revision: Long,
    internal val priority: RenderPublicationPriority,
    internal val serial: Long,
)

/** Allows exactly one publication from the newest, highest-quality live request. */
internal class RenderPublicationGate {
    private var revisions = 0L
    private var serial = 0L
    private var current: RenderPublicationTicket? = null
    private var claimed = false

    // Minting a revision, not just beginning its (possibly debounced)
    // render, withdraws every older publication permission.
    @Synchronized
    fun nextRevision(): Long = ++revisions

    /** Reject every outstanding ticket before an unrelated source generation is installed. */
    @Synchronized
    fun invalidate() {
        revisions++
        current = null
        claimed = false
    }

    @Synchronized
    fun begin(
        revision: Long,
        priority: RenderPublicationPriority,
    ): RenderPublicationTicket {
        require(revision > 0L) { "render publication revision must be positive" }
        val ticket = RenderPublicationTicket(revision, priority, ++serial)
        // nextRevision() is the authority source and invalidate() advances the same floor. A
        // delayed coroutine may call begin only after invalidation; returning an inert ticket keeps
        // its normal cleanup path intact without ever re-authorising stale pixels.
        if (revision < revisions) return ticket
        val active = current
        if (
            active == null ||
            revision > active.revision ||
            (revision == active.revision && priority.rank >= active.priority.rank)
        ) {
            current = ticket
            claimed = false
        }
        return ticket
    }

    @Synchronized
    fun tryClaim(ticket: RenderPublicationTicket): Boolean {
        if (ticket.revision < revisions || claimed || current != ticket) return false
        claimed = true
        return true
    }
}
