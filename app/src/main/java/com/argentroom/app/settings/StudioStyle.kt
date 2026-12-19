/* Argentroom — UI state only. Never included in film recipes or render cache keys. GPLv3. */
package com.argentroom.app.settings

/** Keep the old serialized name readable for upgrades and restored settings. */
enum class StudioStyle(val key: String) {
    GLASS("glass"),
    MATERIAL("material");

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun fromKey(key: String?): StudioStyle = MATERIAL
    }
}
