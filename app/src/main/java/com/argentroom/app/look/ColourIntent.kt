/* Argentroom · paired scanner settings. GPLv3. */
package com.argentroom.app.look

import androidx.annotation.StringRes
import com.argentroom.app.R
import com.argentroom.engine.InputGamutCompress as Input
import com.argentroom.engine.OutputGamutCompress as Output

/** Derived from two existing recipe fields, not persisted as another "source of truth".
 * A manually selected pair stays custom, even across a mode switch or stock change. */
enum class ColourIntent(
    @StringRes val title: Int,
    val input: Input,
    val output: Output,
) {
    CLASSIC(R.string.lab_classic, Input.OFF, Output.LEGACY_CLIP),
    BALANCED(R.string.lab_balanced, Input.CAT16_XY, Output.OKLCH),
    STUDIO(R.string.lab_studio, Input.CAT16_XY, Output.CAM16UCS),
    EXPERIMENT(R.string.lab_observer, Input.STOCK_OBSERVER, Output.OKLCH);

    fun applyTo(state: ParamsState) = state.setColourPair(input, output)

    companion object {
        // A global default must work on every stock. The fitted observer
        // has per-film and per-aperture prerequisites and is deliberately
        // an explicit per-edit choice, never a silent switch on import.
        val defaults = listOf(CLASSIC, BALANCED, STUDIO)

        fun forNewEdit(saved: String?) = defaults.firstOrNull { it.name == saved } ?: CLASSIC

        fun read(state: ParamsState) = entries.find {
            state.inputGamutCompress == it.input && state.outputGamutCompress == it.output
        }
    }
}
