// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.argentroom.app.look.ParamsState
import com.argentroom.app.silverphase.SpEditorHost
import com.argentroom.app.silverphase.SpMaterialOpener
import com.argentroom.app.silverphase.SpStock
import com.argentroom.engine.ANTIHALATION_MODES

/** Session-owned recipe edits. A changing preview must not replace the instrument panel. */
internal abstract class EditorStageHost(
    final override val state: ParamsState,
    private val availablePapers: () -> List<String>,
    private val isPositive: (String) -> Boolean,
) : SpEditorHost, SpMaterialOpener {
    override val filmId: String get() = state.filmProfile
    override val printId: String get() = state.printProfile
    override val scanFilm: Boolean get() = state.scanFilm

    // Scan wins in the rendering contract. A positive has no negative to reverse.
    override val digitalIntermediate: Boolean
        get() = state.digitalIntermediate && !state.scanFilm && digitalIntermediateAvailable
    override val digitalIntermediateAvailable: Boolean get() = !isPositive(filmId)
    override fun setDigitalIntermediate() {
        if (!digitalIntermediateAvailable) return
        state.scanFilm = false
        state.digitalIntermediate = true
    }
    override fun clearDigitalIntermediate() { state.digitalIntermediate = false }
    override fun setDigitalIntermediateBlueCompensation(on: Boolean) { state.digitalIntermediateBlueCompensation = on }
    override fun setAntihalationMode(mode: String) { state.antihalationMode = if (mode in ANTIHALATION_MODES) mode else "profile" }
    override fun setExtendedDynamicRange(on: Boolean) { state.extendedDynamicRange = on }
    override fun setFilm(stock: SpStock) = selectEditorFilm(state, stock, availablePapers(), isPositive)
    override fun setPaper(stock: SpStock?) = selectEditorPaper(state, stock)
}

/**
 * The workbench can keep this callback for a whole editing session, but each tap needs the
 * exact revision the user is looking at now (not the first preview's revision).
 */
@Composable
internal fun rememberEditorMeterDispatch(onChoose: (String?) -> Unit): (String?) -> Unit {
    val current = rememberUpdatedState(onChoose)
    return remember { { method -> current.value(method) } }
}
