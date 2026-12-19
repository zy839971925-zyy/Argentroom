/* Argentroom — UI state only. Never included in film recipes or render cache keys. GPLv3. */
package com.argentroom.app.settings

/** Keeps legacy serialized names while defaulting the shipped UI to Material Design. */
enum class StudioStyle(val key: String) {
    GLASS("glass"),
    MATERIAL("material");

    companion object {
        fun fromKey(key: String?): StudioStyle = MATERIAL
    }
}
