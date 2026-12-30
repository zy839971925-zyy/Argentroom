/* Argentroom — the essentials are a view onto the same film engine. GPLv3. */
package com.argentroom.app.silverphase

import com.argentroom.engine.CinemaDevelopment
import com.argentroom.app.editor.DevelopmentClock

import kotlin.math.log2
import kotlin.math.pow
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.argentroom.app.R
import com.argentroom.app.editor.LocalEditorWorkspace
import com.argentroom.app.look.LiveContact
import com.argentroom.app.editor.PARAM_DEFAULTS
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.look.cineStillHalo
import com.argentroom.app.look.restoreCineStillHalo

/** No post-render "strength" blend. Each of these controls owns a real photographic quantity.
 * In particular, toggling a layer off never zeroes its remembered amount. */
@Composable
private fun SimpleDial(
    host: SpEditorHost,
    @StringRes title: Int, @StringRes help: Int, value: Float,
    lo: Double = -100.0, hi: Double = 100.0, reset: Double = 0.0,
    step: Double = 1.0, digits: Int = 0, dragStep: Double? = null, primaryReadout: Boolean = false,
    onValue: (Float) -> Unit,
) {
    SpRulerRow(
        spS(title), value.toDouble(), lo, hi, reset,
        onValue = { onValue(it.toFloat()) }, onReset = { onValue(reset.toFloat()) },
        onInteraction = host::interaction, fractionDigits = digits, step = step,
        enabled = host.enabled, help = help, dragStep = dragStep, primaryReadout = primaryReadout,
    )
}

@Composable
internal fun SpSimpleLight(
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)? = null,
) {
    val s = host.state
    val print = !host.scanFilm && !host.digitalIntermediate
    if (print) {
        // The linked print intentionally holds a neutral card near its old value.
        // For a visible brightness change, expose the real enlarger, not an RGB gain.
        val stops = -log2(s.printExposure.toDouble().coerceAtLeast(1e-6))
        SimpleDial(host, R.string.light_paper, R.string.sp_help_enlarger_exposure,
            stops.toFloat(), -3.0, 3.0, step = .1, digits = 2, primaryReadout = true) { s.printExposure = 2.0.pow(-it.toDouble()).toFloat() }
        if (s.printExposureCompensation) SpHelp(spS(R.string.light_linked))
    }
    SimpleDial(host, if (print) R.string.light_film else R.string.sp_exposure_compensation_ev,
        if (print && s.printExposureCompensation) R.string.light_linked else R.string.sp_help_exposure_comp,
        s.exposureCompensationEv, -4.0, 4.0, step = 1.0 / 3, digits = 2, primaryReadout = !print) { s.exposureCompensationEv = it }
    // Instrument first. Meter and a verified HDR choice stay directly operable; only
    // the explanatory paragraph for an already-rendered source needs disclosure.
    SpMeteringControls(host)
    SpJpegInputChoice(host, compactRenderedNote = true)
    SpBracketPhoto(host, proof)
    SimpleDial(host, R.string.sp_highlights, R.string.sp_help_camera_tone, s.cameraToneHighlights, dragStep = SpRulerScale.CAMERA_TONE_DRAG_STEP) {
        s.cameraToneHighlights = it
    }
    SimpleDial(host, R.string.sp_shadows, R.string.sp_help_camera_tone, s.cameraToneShadows, dragStep = SpRulerScale.CAMERA_TONE_DRAG_STEP) {
        s.cameraToneShadows = it
    }
    // The original Shadows response deliberately fades out towards the black endpoint.
    // Expose Blacks and the existing opt-in scene-linear latitude mapping without
    // redefining the tone of any old photo or stock.
    SimpleDial(host, R.string.sp_blacks, R.string.sp_help_camera_tone, s.cameraToneBlacks,
        dragStep = SpRulerScale.CAMERA_TONE_DRAG_STEP) { s.cameraToneBlacks = it }
    if (!s.sceneLatitudeActive && s.sceneLatitudeShadowRoom == 0f &&
        s.sceneLatitudeHighlightRoom == PARAM_DEFAULTS.sceneLatitudeHighlightRoom
    ) {
        SpTextAction(spS(R.string.deep_shadow_enable), host.enabled) {
            // An EXPLICIT shadow-only request must not activate the latent default
            // highlight compression. Existing/custom latitude configurations are untouched.
            s.sceneLatitudeHighlightRoom = 0f
            s.sceneLatitudeShadowRoom = 2f
            s.sceneLatitudeActive = true
        }
        SpHelp(spS(R.string.deep_shadow_enable_help))
    }
    if (s.sceneLatitudeActive) {
        SimpleDial(host, R.string.editor_sim_scene_latitude_shadow_room,
            R.string.deep_shadow_room_help, s.sceneLatitudeShadowRoom,
            0.0, 8.0, step = .25, digits = 2) { s.sceneLatitudeShadowRoom = it }
        if (s.sceneLatitudeShadowRoom > 0f) {
            SimpleDial(host, R.string.editor_sim_scene_latitude_max_lift,
                R.string.deep_shadow_room_help, s.sceneLatitudeMaxLift,
                .5, 8.0, reset = 4.0, step = .25, digits = 2) { s.sceneLatitudeMaxLift = it }
        }
    }
    SimpleDial(host, R.string.sp_grade_contrast, R.string.sp_help_grade_contrast, s.contrast) {
        s.contrast = it
        if (it != 0f && !s.toneCurveActive) s.toneCurveActive = true
    }
}

@Composable
internal fun SpSimpleColor(
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)? = null,
) {
    SpColourIntent(host, proof = proof)
    val s = host.state
    val ctx = LocalContext.current
    val stock = StockCatalog.entry(ctx, s.filmProfile)
    if (stock?.balance == "tungsten") {
        SpFlag(spS(R.string.sp_balance_to_film), s.balanceToFilmStock, host.enabled,
            help = R.string.sp_help_balance_to_film) { s.balanceToFilmStock = it }
    }
    SimpleDial(host, R.string.desk_simple_warmth, R.string.sp_help_creative_wb, s.creativeWbTemp) {
        s.creativeWbTemp = it
    }
    SimpleDial(host, R.string.sp_creative_tint, R.string.sp_help_creative_wb, s.creativeWbTint) {
        s.creativeWbTint = it
    }
    val mono = SpCatalog.stock(ctx, s.filmProfile)?.isMonochrome == true ||
        (!host.scanFilm && !host.digitalIntermediate && SpCatalog.stock(ctx, host.printId)?.isMonochrome == true)
    if (!mono) {
        SimpleDial(host, R.string.desk_simple_color, R.string.sp_help_grade_saturation, s.saturation) {
            s.saturation = it
        }
        SimpleDial(host, R.string.sp_grade_vibrance, R.string.sp_help_grade_vibrance, s.vibrance) {
            s.vibrance = it
        }
    } else SpHelp(spS(R.string.studio_balance_mono))
    SpProfileLink(host, paper = false)
    SpProfileLink(host, paper = true)
}

@Composable
internal fun SpProfileLink(host: SpEditorHost, paper: Boolean) {
    if (paper && (host.scanFilm || host.digitalIntermediate)) return
    val open = host.showProfile ?: return
    val studioTouch = rememberSpHaptics()
    val label = when {
        paper -> R.string.editor_sim_view_print_curves
        host.state.filmicLc -> R.string.curve_source_lc
        else -> R.string.editor_sim_view_film_curves
    }
    SpTextAction(spS(label), host.enabled, SpStyle.accent) {
        studioTouch.select()
        open(paper)
    }
}

@Composable
internal fun SpSimpleTexture(
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)? = null,
) {
    val s = host.state
    val en = host.enabled
    val halo = s.cineStillHalo()
    @Composable fun grain() {
        SpFlag(spS(R.string.desk_simple_grain), s.grainActive, en, help = R.string.sp_help_grain) {
            s.grainActive = it
        }
        if (s.grainActive) SimpleDial(host, R.string.sp_grain_strength, R.string.sp_help_grain,
            s.grainAmount, 0.0, 2.0, 1.0, .05, 2) { s.grainAmount = it }
    }
    // 800T: don't bury headroom behind a grain section. Preserve custom layers if the
    // photographer selected one in Pro; "restore" is an explicit, reversible action.
    if (halo == null) grain()
    SpFlag(spS(R.string.desk_simple_halo), s.halationActive, en, help = R.string.sp_help_halation) {
        s.halationActive = it
    }
    if (halo?.followsStock == true) SpHeadroomShortcuts(halo, en) { s.halationHeadroomEv = it }
    if (halo?.followsStock == true) {
        SpHeadroomRuler(halo, en, host::interaction) { s.halationHeadroomEv = it }
    }
    if (halo?.canAdjustHeadroom == true) {
        proof?.invoke(SpPhotoProof.HEADROOM)?.let { photo ->
            SpHeadroomPhoto(halo, photo, en) { s.halationHeadroomEv = it }
        }
    }
    if (s.halationActive) SimpleDial(host, R.string.sp_halation_strength, R.string.sp_help_halation_strength,
        s.halHalationAmount, 0.0, 4.0, 1.0, .1, 1) { s.halHalationAmount = it }
    if (halo != null) {
        SpHelp(spS(halo.guidance()))
        if (!halo.canAdjustHeadroom) SpTextAction(spS(R.string.sp_800t_restore), en) {
            s.restoreCineStillHalo(host::setAntihalationMode)
        }
        grain()
    }
}

@Composable
internal fun ColumnScope.SpSimpleControls(
    stage: SpStage,
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)? = null,
) {
    val desk = LocalEditorWorkspace.current
    val studioTouch = rememberSpHaptics()
    val ctx = LocalContext.current
    key(stage) {
        val opened = remember { android.os.SystemClock.uptimeMillis() }
        Column(Modifier.spListEntrance(0, opened, LocalSpReduceMotion.current)) {
            when (stage) {
                SpStage.CAMERA -> SpSimpleLight(host, proof)
                SpStage.OUTPUT -> SpSimpleColor(host, proof)
                SpStage.GEOMETRY -> with(host) { cropControls() }
                else -> {
                    SpPhoneMaterialModule(host, false, host.enabled, { host.materialOrigin(false, it) }) {
                        host.openMaterials(false)
                    }
                    DevelopmentClock(host.state, CinemaDevelopment.FILM, host.enabled, darkroom = true)
                    SpAmberNotice(host)
                    SpSiblingPhoto(host, proof)
                    if (SpCatalog.stock(ctx, host.filmId)?.isPositive == true) {
                        if (host.scanFilm) SpHelp(spS(R.string.sp_positive_direct_scan))
                        else {
                            SpHelp(spS(R.string.studio_inverted_slide))
                            SpTextAction(spS(R.string.studio_restore_slide), host.enabled) { host.setPaper(null) }
                        }
                    } else {
                        SpPhoneMaterialModule(host, true, host.enabled, { host.materialOrigin(true, it) }) {
                            host.openMaterials(true)
                        }
                    }
                    com.argentroom.app.editor.PhoneFoliageProof(host) { proof?.invoke(SpPhotoProof.PAPER) }
                    DevelopmentClock(host.state, CinemaDevelopment.PRINT, host.enabled, darkroom = true)
                    SpSimpleTexture(host, proof)
                }
            }
            if (desk != null) SpTextAction(spS(R.string.desk_advanced), desk.enabled, SpStyle.accent) {
                desk.select(studioTouch)
            }
        }
    }
}
