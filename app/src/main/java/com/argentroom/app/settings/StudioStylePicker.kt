/* Argentroom — compare the two looks in place, without opening another dialog. GPLv3. */
package com.argentroom.app.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import com.argentroom.app.ui.liquidControl
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.ui.SpektraBrand
import com.argentroom.app.ui.glassPalette

@Composable
internal fun StudioStylePicker(style: StudioStyle, onStyle: (StudioStyle) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    @Composable
    fun Tile(look: StudioStyle, card: Modifier) {
        val active = style == look
        val input = remember { MutableInteractionSource() }
        val glass = LocalStudioChrome.current.glass
        val affordance = if (glass) Modifier.liquidControl(input).selectable(
            selected = active, role = Role.RadioButton, interactionSource = input, indication = null,
            onClick = { if (!active) onStyle(look) },
        ) else Modifier.selectable(selected = active, role = Role.RadioButton, onClick = { if (!active) onStyle(look) })
        Column(
            card.clip(shape).background(if (active) colors.surfaceContainerHigh else colors.surfaceContainer)
                .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant.copy(alpha = .48f), shape)
                .then(affordance)
                .padding(6.dp),
        ) {
            StyleSample(look, Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(12.dp)))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 7.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(if (look == StudioStyle.GLASS) R.string.studio_glass else R.string.studio_material),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) colors.primary else colors.onSurface,
                )
                if (active) Icon(MaterialSymbols.Check, null, Modifier.size(18.dp), tint = colors.primary)
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().selectableGroup()) {
        if (maxWidth < 260.dp || LocalDensity.current.fontScale > 1.3f) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioStyle.entries.forEach { Tile(it, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioStyle.entries.forEach { Tile(it, Modifier.weight(1f)) }
            }
        }
    }
}

/** The row owns the only switch semantics and the full touch target. */
@Composable
internal fun StudioGlassSwitch(checked: Boolean) {
    val opaque = LocalStudioChrome.current.opaque
    val value = animateFloatAsState(
        if (checked) 1f else 0f,
        if (LocalSpReduceMotion.current) SpMotion.snap() else SpMotion.smooth028(.001f),
        label = "studioSwitch",
    )
    val on = MaterialTheme.colorScheme.primary
    val palette = glassPalette()
    val off = if (palette.light) MaterialTheme.colorScheme.outline else SpektraBrand.switchTrackOff
    Canvas(Modifier.size(width = 50.dp, height = 30.dp)) {
        val p = value.value.coerceIn(0f, 1f)
        val r = size.height * .5f
        val thumb = r - 3.dp.toPx()
        val x = r + (size.width - 2f * r) * if (layoutDirection == LayoutDirection.Rtl) 1f - p else p
        val centre = Offset(x, r)
        drawRoundRect(lerp(off, on, p), cornerRadius = CornerRadius(r))
        if (!opaque) {
            drawCircle(SpektraBrand.scrim.copy(alpha = 0x3C / 255f), thumb + .7.dp.toPx(), centre + Offset(0f, 1.dp.toPx()))
            drawRoundRect(SpektraBrand.onCanvas.copy(alpha = 0x3A / 255f), cornerRadius = CornerRadius(r), style = Stroke(.8.dp.toPx()))
        } else {
            drawRoundRect(palette.outline, cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx()))
        }
        // The moving thumb stretches along travel and settles round at both ends.
        // Its switch semantics remain entirely on the parent row (tap/D-pad/TalkBack).
        val travel = (4f * p * (1f - p)).coerceIn(0f, 1f)
        val rx = thumb * (1f + .12f * travel)
        val ry = thumb * (1f - .09f * travel)
        val knobTop = centre - Offset(rx, ry)
        val knobSize = Size(rx * 2, ry * 2)
        drawOval(SpektraBrand.onCanvas, knobTop, knobSize)
        if (!opaque) {
            drawOval(
                Brush.verticalGradient(
                    0f to SpektraBrand.onCanvas, .52f to SpektraBrand.onCanvas.copy(alpha = .08f),
                    1f to SpektraBrand.scrim.copy(alpha = .17f),
                ),
                knobTop, knobSize, style = Stroke(.8.dp.toPx()),
            )
        }
        // Distinguishable without hue. The mark is independent of which end means "on" in RTL.
        if (checked) {
            val mark = SpektraBrand.switchThumbMark
            val pivot = centre + Offset(-1.dp.toPx(), 3.5.dp.toPx())
            drawLine(mark, centre - Offset(5.dp.toPx(), 0f), pivot, 2.dp.toPx())
            drawLine(mark, pivot, centre + Offset(5.dp.toPx(), -4.dp.toPx()), 2.dp.toPx())
        }
    }
}

/** The same tiny dusk scene in both samples. No permissions or image decoder required. */
@Composable
private fun StyleSample(style: StudioStyle, modifier: Modifier) {
    val glass = style == StudioStyle.GLASS
    val palette = glassPalette()
    val barColor = if (glass) palette.base.copy(alpha = .77f) else MaterialTheme.colorScheme.surfaceContainer
    val mark = MaterialTheme.colorScheme.primary
    val ink = palette.ink
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(SpektraBrand.styleSampleSky))
        drawCircle(SpektraBrand.styleSampleSun, 9.dp.toPx(), Offset(w * .72f, h * .39f))
        drawOval(SpektraBrand.styleSampleHillFar, Offset(-.25f * w, h * .52f), Size(w * 1.15f, h))
        drawOval(SpektraBrand.styleSampleHillNear, Offset(.26f * w, h * .59f), Size(w, h))
        val base = Offset(w * .1f, h * .52f)
        val bar = Size(w * .8f, h * .4f)
        val radius = if (glass) bar.height / 2 else 6.dp.toPx()
        drawRoundRect(barColor, base, bar, CornerRadius(radius))
        if (glass) drawRoundRect(
            Brush.linearGradient(listOf(SpektraBrand.onCanvas.copy(alpha = 0xBB / 255f), SpektraBrand.onCanvas.copy(alpha = 0x24 / 255f), SpektraBrand.onCanvas.copy(alpha = 0x99 / 255f))),
            base, bar, CornerRadius(radius), style = Stroke(.9.dp.toPx()),
        )
        val centerY = base.y + bar.height / 2
        val step = bar.width / 3
        val middle = Offset(w / 2, centerY)
        drawRoundRect(
            if (glass) palette.lens.copy(alpha = .82f) else mark.copy(alpha = .14f),
            middle - Offset(step * .46f, bar.height * .37f), Size(step * .92f, bar.height * .74f),
            CornerRadius(bar.height / 2),
        )
        drawCircle(ink, 4.dp.toPx(), middle - Offset(step, 0f), style = Stroke(1.2.dp.toPx()))
        val side = 4.dp.toPx()
        drawRoundRect(
            if (glass) palette.accent else mark, middle - Offset(side, side),
            Size(side * 2, side * 2), CornerRadius(side * .34f), style = Stroke(1.4.dp.toPx()),
        )
        for (i in -1..1) drawCircle(ink, 1.2.dp.toPx(), middle + Offset(step + i * side, 0f))
    }
}
