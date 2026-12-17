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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.silverphase.spPressable
import com.argentroom.app.ui.SpektraBrand
import kotlin.math.abs
import kotlin.math.max

private val names = listOf(
    R.string.green_grey, R.string.green_pine, R.string.green_leaf,
    R.string.green_emerald, R.string.green_lime,
)

/** The loupe changes only the chip column. The sample switch never changes any pixels. */
@Composable
internal fun GreenProofCard(proof: GreenProof) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var chip by rememberSaveable(proof.asset) { mutableIntStateOf(2) }
    val input = proof.source[chip]
    // Remember an inspection choice for this film, not an editor preference.
    var individualFor by rememberSaveable { mutableStateOf<String?>(null) }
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
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(SpektraBrand.proofPatch(input)))
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(SpektraBrand.proofPatch(output)))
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
        val different = proof.paths.any { it.available != proof.common }
        val individual = different && individualFor == proof.asset
        if (different) {
            SampleSelector(individual) { individualFor = if (it) proof.asset else null }
        }
        Distribution(proof, individual)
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
                        .padding(4.dp).clip(shape).background(SpektraBrand.proofPatch(hex)),
                )
            }
        }
    }
}

/** Neither option is a colour intent. Keep these with the statistics, below the loupe. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SampleSelector(individual: Boolean, choose: (Boolean) -> Unit) {
    val touch = rememberSpHaptics()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth / LocalDensity.current.fontScale < 228.dp
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup(), maxItemsInEachRow = if (stack) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (own in listOf(false, true)) {
                val active = individual == own
                val key = if (own) "own" else "shared"
                val title = stringResource(if (own) R.string.green_own else R.string.green_shared)
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).testTag("curve.green.mode.$key")
                        .clip(shape)
                        .background(if (active) colors.secondaryContainer else colors.surfaceContainerHigh)
                        .semantics { selected = active }
                        .spPressable(role = Role.RadioButton) {
                            if (!active) { choose(own); touch.select() }
                        }
                        .drawBehind {
                            if (active) {
                                val y = size.height - 4.dp.toPx()
                                drawLine(colors.onSecondaryContainer, Offset(center.x - 7.dp.toPx(), y),
                                    Offset(center.x + 7.dp.toPx(), y), 2.dp.toPx(), StrokeCap.Round)
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                        color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().testTag("curve.green.mode.$key.label"),
                    )
                }
            }
        }
    }
}

/** Direction is encoded by signed text as well as a centre-zero strip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Distribution(proof: GreenProof, individual: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    // One axis across both populations, even if one path extends beyond ±30°.
    val extent = max(30, kotlin.math.ceil(proof.paths.maxOf {
        max(abs(it.angle ?: 0.0), abs(it.ownAngle ?: 0.0))
    }).toInt())
    Text(
        if (individual) stringResource(R.string.green_own_heading)
        else stringResource(R.string.green_evidence, proof.common),
        style = type.titleSmall,
        modifier = Modifier.fillMaxWidth().testTag("curve.green.count").semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
    )
    Text(
        stringResource(when {
            individual -> R.string.green_own_summary
            proof.common < 3 -> R.string.green_missing
            else -> R.string.green_summary
        }),
        style = type.bodySmall.copy(textDirection = TextDirection.Content), color = colors.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("curve.green.summary"),
    )
    proof.paths.forEach { path ->
        val angle = if (individual) path.ownAngle else path.angle
        val n = if (individual) path.available else proof.common
        Column(
            Modifier.fillMaxWidth().testTag("curve.green.row.${path.intent.name}")
                .semantics(mergeDescendants = true) {},
        ) {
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
                    degree + "  ·  " + stringResource(R.string.green_used, n) +
                        "  ·  " + stringResource(R.string.green_boundaries, path.bounds),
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
                val tint = if (angle < 0) SpektraBrand.proofTowardYellow else SpektraBrand.proofTowardCyan
                drawLine(colors.outlineVariant, Offset(pad, y), Offset(size.width - pad, y), 1.dp.toPx())
                drawLine(tint, center, Offset(end, y), 4.dp.toPx(), StrokeCap.Round)
                drawCircle(tint, pad, Offset(end, y))
                drawLine(colors.onSurface, Offset(x, y - pad * 1.7f), Offset(x, y + pad * 1.7f), 1.dp.toPx())
            }
        }
    }
}
