/*
 * Argentroom for Android — shared 800T inspector and extended controls. GPLv3.
 */
package com.argentroom.app.silverphase

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.argentroom.app.R
import com.argentroom.app.look.CineStillHalo
import com.argentroom.app.look.HeadroomDraft
import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.app.look.SILVERPHASE_HEADROOM_EV

@get:StringRes
internal val HeadroomDraft.label: Int get() = when (this) {
    HeadroomDraft.BASE -> R.string.sp_800t_ev_recorded
    HeadroomDraft.SOFT -> R.string.sp_800t_ev_soft
    HeadroomDraft.STOCK -> R.string.sp_800t_ev_default
}

/** Same live value for all workspaces. Tick spacing is visual/tactile, not quantization. */
@Composable
internal fun SpHeadroomRuler(
    halo: CineStillHalo, enabled: Boolean, onInteraction: (Boolean) -> Unit,
    onChange: (Float) -> Unit,
) {
    val bounds = OperationalParamLimits.HALATION_HEADROOM_EV
    SpRulerRow(
        title = stringResource(R.string.sp_highlight_headroom_ev), value = halo.headroomEv.toDouble(),
        lo = bounds.start.toDouble(), hi = bounds.endInclusive.toDouble(),
        defaultValue = SILVERPHASE_HEADROOM_EV.toDouble(), onValue = { onChange(it.toFloat()) },
        onReset = { onChange(SILVERPHASE_HEADROOM_EV) }, onInteraction = onInteraction,
        fractionDigits = 3, step = .2, continuous = true, enabled = enabled && halo.canAdjustHeadroom,
        help = R.string.sp_help_headroom, controlId = "ar_800t_headroom_ruler",
    )
}

/** Optional comparison stops; not a preset, quantizer or mode switch. */
@Composable
internal fun SpHeadroomShortcuts(halo: CineStillHalo, enabled: Boolean, onChange: (Float) -> Unit) {
    SpOptionRail(
        options = HeadroomDraft.entries.map { it.ev to stringResource(it.label) },
        current = halo.headroomEv, enabled = enabled && halo.canAdjustHeadroom,
        role = Role.RadioButton, onSelect = onChange,
    )
    SpHelp(stringResource(R.string.sp_800t_quick_hint))
}

@StringRes
internal fun CineStillHalo.guidance(): Int = when {
    !followsStock -> R.string.sp_800t_headroom_inactive
    !hasStrength -> R.string.sp_800t_amount_zero
    !hasRadius -> R.string.sp_800t_radius_zero
    !headroomEnabled -> R.string.sp_800t_recorded
    headroomAttenuated -> R.string.sp_800t_headroom_attenuated
    else -> R.string.sp_800t_daylight
}
