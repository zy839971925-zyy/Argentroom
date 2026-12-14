/* Argentroom — UI state only. Never included in film recipes or render cache keys. GPLv3. */
package com.argentroom.app.settings

/** Stable storage IDs, not translated labels or enum ordinals. Explicit choices survive changes to the default. */
enum class StudioStyle(val key: String) {
    GLASS("glass"),
    MATERIAL("material");

    companion object {
        fun fromKey(key: String?): StudioStyle = entries.firstOrNull { it.key == key } ?: MATERIAL
    }
}
