/*
 * Argentroom • Film Lab mode control and model identification. GPL-3.0-only.
 */
package com.argentroom.app.silverphase

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import com.argentroom.app.R

internal const val LAB_ART = "lab-art:"

/** An icon, not a scaled text button. Keep a 48 dp target, a 36 × 22 dp enamel
 * stamp and a localised TalkBack label even when other text is enlarged. */
@Composable
internal fun SpLabSwitch(active: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val tones = LocalStockDeskTones.current
    val studioTouch = rememberSpHaptics()
    val title = spS(R.string.lab_group)
    val reduce = LocalSpReduceMotion.current
    val plate = animateColorAsState(
        if (active) tones.accent else tones.accent.copy(.13f),
        if (reduce) SpMotion.snap() else SpMotion.easeOut(155), label = "labPlate",
    )
    val ink = animateColorAsState(
        if (active) tones.onAccent else tones.accent,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(155), label = "labInk",
    )
    Box(
        modifier.spPressable(role = Role.Checkbox, pressedScale = .96f) {
            studioTouch.select()
            onToggle()
        }.testTag("materials.lab").semantics {
            contentDescription = title
            toggleableState = ToggleableState(active)
        }.drawWithCache {
            val type = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                textSize = 12f * density
                textAlign = Paint.Align.CENTER
            }
            val baseline = size.height * .5f - (type.descent() + type.ascent()) * .5f
            val corner = CornerRadius(6f * density)
            val stamp = Size(36f * density, 22f * density)
            val origin = Offset((size.width - stamp.width) * .5f, (size.height - stamp.height) * .5f)
            onDrawBehind {
                drawRoundRect(plate.value, origin, stamp, corner)
                type.color = ink.value.toArgb()
                drawIntoCanvas { it.nativeCanvas.drawText("LAB", center.x, baseline, type) }
            }
        },
    )
}

internal fun SpStock.modelNote(): String? {
    if (!isExperimental) return null
    val summary = when (id) {
        "lab_altitude_d" -> R.string.lab_altitude
        "lab_silver_r" -> R.string.lab_silver_r
        "lab_blue_hour" -> R.string.lab_blue_hour
        "lab_nocturne_t" -> R.string.lab_nocturne
        "lab_umber_fibre" -> R.string.lab_umber
        "lab_carbon_print" -> R.string.lab_carbon
        "lab_double_x" -> R.string.lab_double_x
        "lab_tri_x_r" -> R.string.lab_tri_x
        "lab_print_2302" -> R.string.lab_2302
        "lab_prism_64" -> R.string.lab_prism_64
        "lab_lumen_40" -> R.string.lab_lumen_40
        "lab_quartz_25" -> R.string.lab_quartz_25
        else -> return null
    }
    return spS(summary)
}

internal fun SpStock.evidence(): String? = when (labGrade) {
    "B" -> spS(R.string.lab_grade_b)
    "C" -> spS(R.string.lab_grade_c)
    "D" -> spS(R.string.lab_grade_d)
    else -> null
}
