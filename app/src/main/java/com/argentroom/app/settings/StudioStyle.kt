/* Argentroom — UI state only. Never included in film recipes or render cache keys. GPLv3. */
package com.argentroom.app.settings

/** Keeps both interface styles selectable while preserving legacy serialized names. */
enum class StudioStyle(val key: String) {
    GLASS("glass"),
    MATERIAL("material");

    companion object {
        fun fromKey(key: String?): StudioStyle = when (key) {
            MATERIAL.key -> MATERIAL
            GLASS.key -> GLASS
            else -> GLASS
        }
    }
}
