/* Argentroom — compare the two looks in place, without opening another dialog. GPLv3. */
package com.argentroom.app.settings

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
import androidx.compose.ui.graphics.Color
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

@Composable
internal fun StudioStylePicker(style: StudioStyle, onStyle: (StudioStyle) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    @Composable
    fun Tile(look: StudioStyle, card: Modifier) {
        val active = style == look
        Column(
            card.clip(shape).background(colors.surfaceContainerHigh)
                .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                .selectable(selected = active, role = Role.RadioButton, onClick = { if (!active) onStyle(look) })
                .padding(6.dp),
        ) {
            StyleSample(look, Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(12.dp)))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 34.dp).padding(horizontal = 7.dp, vertical = 4.dp),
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
    Canvas(Modifier.size(width = 50.dp, height = 30.dp)) {
        val p = value.value.coerceIn(0f, 1f)
        val r = size.height * .5f
        val thumb = r - 3.dp.toPx()
        val x = r + (size.width - 2f * r) * if (layoutDirection == LayoutDirection.Rtl) 1f - p else p
        val centre = Offset(x, r)
        drawRoundRect(lerp(Color(0xFF545458), on, p), cornerRadius = CornerRadius(r))
        if (!opaque) {
            drawCircle(Color(0x3C000000), thumb + .7.dp.toPx(), centre + Offset(0f, 1.dp.toPx()))
            drawRoundRect(Color(0x3AFFFFFF), cornerRadius = CornerRadius(r), style = Stroke(.8.dp.toPx()))
        } else {
            drawRoundRect(Color(0xFFBABABC), cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx()))
        }
        drawCircle(Color.White, thumb, centre)
        // Distinguishable without hue. The mark is independent of which end means "on" in RTL.
        if (checked) {
            val mark = Color(0xFF40321C)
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
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF22344C), Color(0xFF956D70), Color(0xFFEEB174))))
        drawCircle(Color(0xFFFFE8B6), 9.dp.toPx(), Offset(w * .72f, h * .39f))
        drawOval(Color(0xFF3B3543), Offset(-.25f * w, h * .52f), Size(w * 1.15f, h))
        drawOval(Color(0xFF1E222F), Offset(.26f * w, h * .59f), Size(w, h))
        val base = Offset(w * .1f, h * .52f)
        val bar = Size(w * .8f, h * .4f)
        val radius = if (glass) bar.height / 2 else 6.dp.toPx()
        drawRoundRect(if (glass) Color(0xAA252831) else Color(0xFFFAF0E4), base, bar, CornerRadius(radius))
        if (glass) drawRoundRect(
            Brush.linearGradient(listOf(Color(0xBBFFFFFF), Color(0x24FFFFFF), Color(0x99FFFFFF))),
            base, bar, CornerRadius(radius), style = Stroke(.9.dp.toPx()),
        )
        val centerY = base.y + bar.height / 2
        val step = bar.width / 3
        val middle = Offset(w / 2, centerY)
        drawRoundRect(
            if (glass) Color(0x42FFFFFF) else Color(0xFFFAD59E),
            middle - Offset(step * .46f, bar.height * .37f), Size(step * .92f, bar.height * .74f),
            CornerRadius(bar.height / 2),
        )
        val ink = if (glass) Color.White else Color(0xFF503B20)
        drawCircle(ink, 4.dp.toPx(), middle - Offset(step, 0f), style = Stroke(1.2.dp.toPx()))
        val side = 4.dp.toPx()
        drawRoundRect(
            if (glass) Color(0xFFFFBF5C) else ink, middle - Offset(side, side),
            Size(side * 2, side * 2), CornerRadius(side * .34f), style = Stroke(1.4.dp.toPx()),
        )
        for (i in -1..1) drawCircle(ink, 1.2.dp.toPx(), middle + Offset(step + i * side, 0f))
    }
}
