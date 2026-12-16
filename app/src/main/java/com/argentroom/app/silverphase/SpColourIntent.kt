/* Argentroom · paired scanner controls. No additional grading or mode state. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.argentroom.app.R
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.LiveContact
import com.argentroom.app.look.StockCatalog
import com.argentroom.engine.InputGamutCompress as Input
import com.argentroom.engine.OutputGamutCompress as Output

@Composable
internal fun SpColourIntent(
    host: SpEditorHost,
    pro: Boolean = false,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)? = null,
) {
    val s = host.state
    val view = LocalView.current
    val mono = SpCatalog.stock(LocalContext.current, host.filmId)?.isMonochrome == true
    val fitReady = !mono && s.adaptationWindow && !s.adaptationSurface && s.spectralGaussianBlur <= 0f
    val intent = ColourIntent.read(s)
    val choices = ColourIntent.entries.filter {
        it != ColourIntent.EXPERIMENT || fitReady || it == intent
    }
    SpChoice(
        spS(R.string.lab_intent), intent?.name ?: spS(R.string.sp_custom),
        choices.map { it.name to spS(it.title) }, enabled = host.enabled && !host.digitalIntermediate,
        help = R.string.lab_intent_help,
    ) { choice ->
        ColourIntent.valueOf(choice).applyTo(s)
        SpHaptics.select(view)
    }
    if (!host.digitalIntermediate && !mono) {
        proof?.invoke(SpPhotoProof.INTENT)?.let { contact ->
            SpIntentPhoto(host, contact, intent, choices.filterNot { it == intent })
        }
    }
    SpLabDisplay(
        selected = s.filmicLc,
        enabled = host.enabled,
        supported = com.argentroom.app.look.FilmicLcStandard.supports(s.outputColorSpace, s.savingCctfEncoding),
    ) { s.filmicLc = it }
    if (pro) {
        val inputs = Input.entries.filter {
            it != Input.STOCK_OBSERVER || fitReady || it == s.inputGamutCompress
        }
        SpChoice(spS(R.string.editor_sim_input_gamut), s.inputGamutCompress.name,
            inputs.map { it.name to spS(when (it) {
                Input.OFF -> R.string.editor_gamut_off
                Input.XY -> R.string.editor_gamut_spectral_locus
                Input.STOCK_OBSERVER -> R.string.lab_observer
                Input.CAT16_XY -> R.string.lab_cat16
            }) }, enabled = host.enabled,
        ) { s.inputGamutCompress = Input.valueOf(it); SpHaptics.select(view) }
        SpChoice(spS(R.string.editor_sim_output_gamut), s.outputGamutCompress.name,
            Output.entries.map { it.name to spS(when (it) {
                Output.LEGACY_CLIP -> R.string.editor_gamut_off
                Output.OFF -> R.string.editor_gamut_off_no_clip
                Output.ACES_RGC -> R.string.editor_gamut_aces
                Output.OKLCH -> R.string.editor_gamut_oklch
                Output.OKLRAB -> R.string.editor_gamut_oklrab
                Output.JZAZBZ -> R.string.editor_gamut_jzazbz
                Output.CAM16UCS -> R.string.editor_gamut_cam16ucs
            }) }, enabled = host.enabled && !host.digitalIntermediate,
        ) { s.outputGamutCompress = Output.valueOf(it); SpHaptics.select(view) }
    }
    if (s.inputGamutCompress == Input.STOCK_OBSERVER && !fitReady) SpHelp(spS(R.string.lab_fit_idle))
}

/** Surface a saved, additional amber transform on the film itself. Changing stock
 * never discards this preference; the user can explicitly clear it with one tap. */
@Composable
internal fun SpAmberNotice(host: SpEditorHost) {
    if (!host.state.balanceToFilmStock) return
    if (StockCatalog.entry(LocalContext.current, host.filmId)?.balance != "tungsten") return
    val view = LocalView.current
    SpTextAction(spS(R.string.lab_disable_amber), host.enabled, SpStyle.accent) {
        host.state.balanceToFilmStock = false
        SpHaptics.select(view)
    }
}

/** Independent of the spectral colour path. Never impersonate a film stock. */
@Composable
internal fun SpLabDisplay(selected: Boolean, enabled: Boolean, supported: Boolean, change: (Boolean) -> Unit) {
    val view = LocalView.current
    // Always allow turning an inherited option OFF, including in a wide-gamut edit.
    SpFlag(
        spS(R.string.lab_filmic), selected, enabled && (supported || selected),
        help = R.string.lab_filmic_info,
    ) {
        change(it)
        SpHaptics.select(view)
    }
    if (!supported) SpHelp(spS(R.string.lab_filmic_inactive))
    else if (selected) SpHelp(spS(R.string.lab_filmic_active))
}
