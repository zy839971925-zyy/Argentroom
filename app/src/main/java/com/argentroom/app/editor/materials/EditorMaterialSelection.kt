// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import com.argentroom.app.look.FilmRoute
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.SilverPrint
import com.argentroom.app.silverphase.SpStock

/** Updates the editable recipe only; the editor owns rendering and navigation. */
internal fun selectEditorFilm(s: ParamsState, stock: SpStock, available: List<String>, wasPositive: (String) -> Boolean) {
    // Including a tap on the plain stock underneath a community preset.
    s.filmicLc = false
    val oldFilm = s.filmProfile
    if (stock.id == oldFilm) return
    val oldPositive = wasPositive(oldFilm)
    s.filmProfile = stock.id
    val oldPrint = s.printProfile
    val newPrint = SilverPrint.printAfterFilmChange(
        oldFilm = oldFilm, newFilm = stock.id, print = oldPrint,
        lastColourPrint = s.lastColourPrint, available = available,
        targetPrint = stock.targetPrint,
    )
    s.lastColourPrint = SilverPrint.colourPrintToRemember(
        newFilm = stock.id, oldPrint = oldPrint, newPrint = newPrint, remembered = s.lastColourPrint,
    )
    if (newPrint != oldPrint) s.printProfile = newPrint
    val route = FilmRoute(s.scanFilm, s.digitalIntermediate).changeFilm(oldPositive, stock.isPositive)
    s.scanFilm = route.scanFilm
    s.digitalIntermediate = route.digitalIntermediate
}

internal fun selectEditorPaper(s: ParamsState, stock: SpStock?) {
    if (stock != null && !SilverPrint.canPair(s.filmProfile, stock.id)) return
    // Choosing a paper (or none) leaves the Digital Intermediate, which replaces the paper.
    s.digitalIntermediate = false
    if (stock == null) { s.scanFilm = true; return }
    s.scanFilm = false
    if (stock.id != s.printProfile) { s.printProfile = stock.id; s.lastColourPrint = null }
}
