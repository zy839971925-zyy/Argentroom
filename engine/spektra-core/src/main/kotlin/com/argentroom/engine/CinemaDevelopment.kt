// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.engine

/**
 * Select one of the actual sensitometric columns. The clock is not a gamma
 * control: the fitted layers, response, base and fog all change together.
 * Unknown times and legacy zero use the centre profile; never extrapolate.
 */
enum class CinemaDevelopment(
    val stock: String,
    val developer: String,
    val seconds: List<Int>,
) {
    FILM("lab_double_x", "D-96", listOf(240, 300, 390, 540, 720)),
    PRINT("lab_print_2302", "D-97", listOf(120, 210, 300, 420, 540));

    val standard: Int get() = seconds[seconds.size / 2]

    fun actual(time: Int): Int = if (time in seconds) time else standard

    /** Retain a single encoding for standard, including in undo snapshots. */
    fun stored(time: Int): Int = if (actual(time) == standard) 0 else time

    fun asset(stockId: String, time: Int): String {
        if (stockId != stock || stored(time) == 0) return stockId
        return "${stock}_${time}s"
    }

    fun label(time: Int): String = actual(time).let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }

    companion object {
        fun isProcess(id: String): Boolean =
            entries.any { family -> family.seconds.any { it != family.standard && family.asset(family.stock, it) == id } }
    }
}

/**
 * Resolve exactly once, after preview proof retargeting and before the JNI
 * boundary. No variant ids in recipes, caches of client documents or pickers.
 * The common path allocates nothing and native cache keys include both ids.
 */
internal fun SpektraParams.withDevelopmentAssets(): SpektraParams {
    if (filmDevelopmentSeconds == 0 && printDevelopmentSeconds == 0) return this
    val film = CinemaDevelopment.FILM.asset(filmProfile, filmDevelopmentSeconds)
    val paper = CinemaDevelopment.PRINT.asset(printProfile, printDevelopmentSeconds)
    if (film == filmProfile && paper == printProfile) return this
    return copy(filmProfile = film, printProfile = paper)
}
