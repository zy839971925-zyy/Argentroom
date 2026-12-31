/* Argentroom for Android — film preview and picker routing. GPLv3. */
package com.argentroom.app.look

import com.argentroom.engine.SpektraParams

internal const val CINESTILL_800T = "cinestill_800t"

/**
 * Drafts and stock proofs skip grain. But removing the halo from 800T also removes what
 * distinguishes it from Vision3 500T. Keep it there, and on other films while the user
 * edits halation. Never enable a stage the user disabled. No export/settled key is mutated.
 */
internal fun SpektraParams.interactiveProof(edge: Int, editingHalation: Boolean = false): SpektraParams {
    val halo = filmRender.halation
    return copy(
        settings = settings.copy(previewMaxSize = edge),
        filmRender = filmRender.copy(
            grain = filmRender.grain.copy(active = false),
            halation = halo.copy(active = halo.active && (filmProfile == CINESTILL_800T || editingHalation)),
        ),
    )
}

/** The phone, the wide editor and the preview tile must all take the same route on a tap. */
internal data class FilmRoute(val scanFilm: Boolean, val digitalIntermediate: Boolean) {
    fun changeFilm(oldPositive: Boolean, newPositive: Boolean): FilmRoute = when {
        newPositive -> FilmRoute(scanFilm = true, digitalIntermediate = false)
        oldPositive -> PRINT
        else -> this // An explicit scan or DI on negative film stays the user's choice.
    }

    fun proof(base: SpektraParams, filmId: String, paperId: String, edge: Int): SpektraParams =
        base.copy(
            filmProfile = filmId, printProfile = paperId,
            io = base.io.copy(scanFilm = scanFilm, digitalIntermediate = digitalIntermediate),
        ).interactiveProof(edge)

    companion object {
        val PRINT = FilmRoute(scanFilm = false, digitalIntermediate = false)
    }
}

/** Shared choices for the ruler shortcuts and the optional three-frame light test. */
internal enum class HeadroomDraft(val ev: Float) {
    BASE(0f), SOFT(1f), STOCK(SILVERPHASE_HEADROOM_EV),
}

/** Distinguish the fitted back-reflection model from a generic layer override. */
internal data class CineStillHalo(
    val active: Boolean, val mode: String, val amount: Float, val headroomEv: Float,
    val radius: Float = 1f,
) {
    val followsStock: Boolean get() = active && mode == "profile"
    val hasStrength: Boolean get() = amount.isFinite() && amount > 0f
    val hasRadius: Boolean get() = radius.isFinite() && radius > 0f
    // The actual back-reflection/headroom stage (scanned_reflection_weight)
    // requires BOTH optical controls. A saved EV stays adjustable only when
    // changing it can affect rendering. 0 EV remains a valid recorded-light choice.
    val canAdjustHeadroom: Boolean get() = followsStock && hasStrength && hasRadius
    val headroomEnabled: Boolean get() = canAdjustHeadroom && headroomEv.isFinite() && headroomEv > 0f
    // Native smoothstep^2 turns headroom on over the first quarter of either
    // control. Report the gate without quantizing or replacing the saved EV.
    val headroomAttenuated: Boolean get() = headroomEnabled && minOf(amount, radius) < .25f

    /** Explicit user action. Do not erase a positive custom amount, radius or highlight setting. */
    fun restored() = CineStillHalo(
        active = true, mode = "profile",
        amount = if (hasStrength) amount else 1f,
        headroomEv = if (headroomEv.isFinite() && headroomEv > 0f) headroomEv else SILVERPHASE_HEADROOM_EV,
        radius = if (hasRadius) radius else 1f,
    )
}

/** The inspector and the extended tools must agree on which control can change the photo. */
internal fun ParamsState.cineStillHalo(): CineStillHalo? =
    if (filmProfile != CINESTILL_800T) null else CineStillHalo(
        halationActive,
        antihalationMode.takeIf { it in com.argentroom.engine.ANTIHALATION_MODES } ?: "profile",
        halHalationAmount,
        halationHeadroomEv,
        halHalationSpatialScale,
    )

/** Explicit reset only. Never infer daylight or rewrite a recipe when the panel opens. */
internal fun ParamsState.restoreCineStillHalo(setMode: (String) -> Unit = { antihalationMode = it }) {
    val restored = cineStillHalo()?.restored() ?: return
    halationActive = restored.active
    setMode(restored.mode)
    halHalationAmount = restored.amount
    halHalationSpatialScale = restored.radius
    halationHeadroomEv = restored.headroomEv
}
