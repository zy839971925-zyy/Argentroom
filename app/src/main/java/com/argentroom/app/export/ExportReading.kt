// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.export

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import com.argentroom.app.silverphase.SpMotion
import java.text.NumberFormat
import kotlin.math.ceil
import kotlin.math.floor

/** One locale-shaped line reserves every real print digit. Affixes and their bidi marks stay
 * in Android's shaping engine, not individual LTR/RTL Row children. No invented leading zero. */
@Composable
internal fun ExportReading(
    caption: String, format: NumberFormat, style: TextStyle, color: Color,
    modifier: Modifier = Modifier, reduce: Boolean,
) {
    val template = remember(format) { format.format(.99) }
    val indices = remember(template) { template.indices.filter { template[it].isDigit() } }
    val digits = caption.filter(Char::isDigit)
    // Preserve unexpected numeral formats instead of clipping or claiming a different value.
    if (indices.isEmpty() || digits.length > indices.size) {
        Text(caption, modifier = modifier, style = style, color = color)
        return
    }
    val blankDigits = remember(template) {
        buildAnnotatedString {
            append(template)
            indices.forEach { addStyle(SpanStyle(color = Color.Transparent), it, it + 1) }
        }
    }
    val ruler = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val layout = remember(ruler, template, style, density, direction) {
        ruler.measure(template, style = style, softWrap = false, maxLines = 1)
    }
    val actual = digits.padStart(indices.size, ' ')
    Box(modifier.clearAndSetSemantics { text = AnnotatedString(caption) }) {
        Text(blankDigits, style = style, color = color, maxLines = 1, softWrap = false)
        indices.forEachIndexed { place, charIndex ->
            val bounds = layout.getBoundingBox(charIndex)
            val left = floor(bounds.left).toInt()
            val width = with(density) { (ceil(bounds.right).toInt() - left).coerceAtLeast(1).toDp() }
            val slot = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset(left, 0) }.width(width)
            if (reduce) {
                Text(actual[place].toString(), modifier = slot, style = style,
                    color = color, softWrap = false, textAlign = TextAlign.Center)
            } else {
                RollingPrintDigit(actual[place], style, color, slot)
            }
        }
    }
}

/** At most two glyphs. A newer backend report cancels the preceding sweep immediately;
 * unlike a queued odometer, it never counts through fabricated intermediate values. */
@Composable
private fun RollingPrintDigit(target: Char, style: TextStyle, color: Color, modifier: Modifier) {
    val phase = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(target) }
    var settled by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        if (settled != target) {
            previous = settled
            settled = target
            phase.snapTo(0f)
            phase.animateTo(1f, SpMotion.easeOut(150))
            previous = target
        }
    }
    Box(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        if (previous != target && previous != ' ') {
            Text(previous.toString(), style = style, color = color, softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val p = phase.value; translationY = -size.height * .42f * p; alpha = 1f - p
                })
        }
        Text(target.toString(), style = style, color = color, softWrap = false,
            modifier = Modifier.graphicsLayer {
                val p = phase.value; translationY = size.height * .42f * (1f - p); alpha = p
            })
    }
}
