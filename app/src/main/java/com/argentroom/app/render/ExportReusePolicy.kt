/* Argentroom for Android — foreground vs speculative payload reuse. GPLv3. */
package com.argentroom.app.render

/**
 * A fresh Fast render at 8 MP already means 96 MB of optional, ungraded RGB-float
 * writes. Do not delay a user-requested export for that copy. The in-place grade
 * must remain the only owner of these bytes; no async read races or second buffer.
 * Existing payloads, finished files, small renders and Exact keep their old paths.
 */
internal class ExportReusePolicy {
    private var lastSkippedKey: String? = null

    fun skipFreshStore(fastRender: Boolean, width: Int, height: Int): Boolean =
        fastRender && width.toLong() * height >= 8_000_000L

    /** Only remember an actually published image. A failure remains eligible to pre-render. */
    @Synchronized
    fun publishedWithoutStore(key: String) {
        lastSkippedKey = key
    }

    /**
     * Otherwise lifting the editor's busy flag immediately queues the entire render again.
     * Hold only the latest identity, not the pixels. A new input or engine edit re-arms it.
     */
    @Synchronized
    fun suppressIdle(key: String): Boolean {
        if (lastSkippedKey == key) return true
        lastSkippedKey = null
        return false
    }
}
