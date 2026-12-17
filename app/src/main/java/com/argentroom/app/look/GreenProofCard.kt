/* Argentroom · paired green controls. GPL-3.0-only. */
package com.argentroom.app.look

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.silverphase.spPressable
import kotlin.math.abs
import kotlin.math.max

private val names = listOf(
    R.string.green_grey, R.string.green_pine, R.string.green_leaf,
    R.string.green_emerald, R.string.green_lime,
)

private fun chipColor(hex: String): Color = Color(0xff000000.toInt() or hex.toInt(16))

/** The loupe changes only the chip column. Statistics stay paired to the full fixture. */
@Composable
internal fun GreenProofCard(proof: GreenProof) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var chip by rememberSaveable(proof.asset) { mutableIntStateOf(2) }
    val input = proof.source[chip]
    CurveDisclosure(
        binding = proof.asset, tag = "green", subtitleTag = "green.medium",
        title = stringResource(R.string.green_title),
        subtitle = proof.print ?: stringResource(R.string.green_direct),
        show = R.string.green_open, hide = R.string.green_close,
    ) {
        Text(
            stringResource(R.string.green_context), color = colors.onSurfaceVariant,
            style = type.bodySmall.copy(textDirection = TextDirection.Content),
            modifier = Modifier.fillMaxWidth().testTag("curve.green.context"),
        )
        SourcePatches(proof.source, chip) { chip = it }
        Text(
            stringResource(names[chip]) + "  ·  #" + input.uppercase(),
            style = type.titleSmall,
            modifier = Modifier.fillMaxWidth().testTag("curve.green.chip")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            stringResource(R.string.green_pair), color = colors.onSurfaceVariant, style = type.labelMedium,
            modifier = Modifier.fillMaxWidth().testTag("curve.green.pair"),
        )
        for (path in proof.paths) {
            val output = path.chips[chip]
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // A clean straight seam makes small changes visible. Never tween
                // the values, grade the chips, or animate the colour of either half.
                Row(
                    Modifier.width(84.dp)
                        .height(44.dp).clip(MaterialTheme.shapes.small)
                        .testTag("curve.green.pair.${path.intent.name}"),
                ) {
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(chipColor(input)))
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(chipColor(output)))
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(path.intent.title), style = type.labelLarge)
                    Text(
                        "#" + output.uppercase(), style = type.bodySmall.copy(textDirection = TextDirection.Ltr),
                        fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().testTag("curve.green.value.${path.intent.name}"),
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = colors.outlineVariant)
        Distribution(proof)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcePatches(source: List<String>, index: Int, choose: (Int) -> Unit) {
    val touch = rememberSpHaptics()
    val reduce = LocalSpReduceMotion.current
    val ink = MaterialTheme.colorScheme.onSurface
    val shape = MaterialTheme.shapes.small
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = when {
            maxWidth >= 240.dp -> 5
            maxWidth >= 144.dp -> 3
            maxWidth >= 96.dp -> 2
            else -> 1
        }
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), maxItemsInEachRow = count) {
            source.forEachIndexed { i, hex ->
                val active = i == index
                val cursor = animateFloatAsState(
                    if (active) 1f else 0f, label = "chipCursor",
                    animationSpec = if (reduce) SpMotion.snap() else SpMotion.smooth028(),
                )
                val name = stringResource(names[i])
                Box(
                    Modifier.weight(1f).height(52.dp).testTag("curve.green.input.$i")
                        .semantics { selected = active; contentDescription = name + " · #" + hex.uppercase() }
                        .spPressable(role = Role.RadioButton) {
                            if (!active) { choose(i); touch.select() }
                        }
                        .padding(1.dp)
                        .drawBehind {
                            if (cursor.value > 0f) {
                                val pad = 1.dp.toPx()
                                drawRoundRect(
                                    ink, Offset(pad, pad), Size(size.width - 2 * pad, size.height - 2 * pad),
                                    CornerRadius(10.dp.toPx()), alpha = cursor.value, style = Stroke(2 * pad),
                                )
                            }
                        }
                        .padding(4.dp).clip(shape).background(chipColor(hex)),
                )
            }
        }
    }
}

/** Direction is encoded by signed text as well as a centre-zero strip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Distribution(proof: GreenProof) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val extent = max(30, kotlin.math.ceil(proof.paths.maxOf { abs(it.angle ?: 0.0) }).toInt())
    Text(
        stringResource(R.string.green_evidence, proof.common), style = type.titleSmall,
        modifier = Modifier.fillMaxWidth().testTag("curve.green.count").semantics { heading() },
    )
    Text(
        stringResource(if (proof.common < 3) R.string.green_missing else R.string.green_summary),
        style = type.bodySmall.copy(textDirection = TextDirection.Content), color = colors.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("curve.green.summary"),
    )
    proof.paths.forEach { path ->
        val angle = path.angle
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(stringResource(path.intent.title), style = type.labelLarge)
                val degree = when {
                    angle == null -> "—"
                    abs(angle) < .05 -> "≈0°"
                    else -> stringResource(R.string.green_angle, angle)
                }
                Text(
                    degree + "  ·  " + stringResource(R.string.green_boundaries, path.bounds),
                    color = colors.onSurfaceVariant, style = type.bodySmall.copy(textDirection = TextDirection.ContentOrLtr),
                    modifier = Modifier.then(if (LocalDensity.current.fontScale > 1.3f) Modifier.fillMaxWidth() else Modifier)
                        .testTag("curve.green.stat.${path.intent.name}"),
                )
            }
            if (angle != null) Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                val x = center.x
                val y = center.y
                val pad = 3.dp.toPx()
                val end = x + ((x - pad) * angle / extent).toFloat()
                val tint = if (angle < 0) Color(0xffe8af58) else Color(0xff59b9b6)
                drawLine(colors.outlineVariant, Offset(pad, y), Offset(size.width - pad, y), 1.dp.toPx())
                drawLine(tint, center, Offset(end, y), 4.dp.toPx(), StrokeCap.Round)
                drawCircle(tint, pad, Offset(end, y))
                drawLine(colors.onSurface, Offset(x, y - pad * 1.7f), Offset(x, y + pad * 1.7f), 1.dp.toPx())
            }
        }
    }
}
