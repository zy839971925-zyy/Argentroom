// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

/** Only speculative full-size work; never consulted by an explicit export. */
enum class ExportPreparationMode {
    ON_EXPORT, WHILE_CHARGING, WHEN_IDLE;

    fun maySpeculate(charging: Boolean) = this == WHEN_IDLE || (this == WHILE_CHARGING && charging)
    companion object {
        fun fromPersisted(value: String?) = entries.firstOrNull { it.name == value } ?: WHILE_CHARGING
    }
}
