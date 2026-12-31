/* Argentroom · matched sRGB readout on cached preview plates. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/** Right minus left; signed hue in [-180, 180), omitted near the neutral axis. */
internal data class PatchDelta(
    val light: Double,
    val a: Double,
    val b: Double,
    val hue: Double?,
    val limit: Boolean,
)

private data class LabSample(val l: Double, val a: Double, val b: Double, val limit: Boolean)

/** Readbacks only. Never average codes or the displayed divider, crosshair or hatching. */
private fun sampleLab(argb: IntArray): LabSample? {
    if (argb.size != 25) return null
    var r = 0.0
    var g = 0.0
    var b = 0.0
    var limit = false
    fun linear(code: Int): Double {
        if (code == 0 || code == 255) limit = true
        val v = code / 255.0
        return if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
    }
    for (pixel in argb) {
        if (pixel ushr 24 != 255) return null
        r += linear((pixel ushr 16) and 255)
        g += linear((pixel ushr 8) and 255)
        b += linear(pixel and 255)
    }
    // sRGB/D65. Normalize by each matrix row's white and the number of samples.
    fun f(v: Double): Double =
        if (v > 216.0 / 24389.0) cbrt(v) else (841.0 / 108.0) * v + 4.0 / 29.0
    val x = f((.4124564 * r + .3575761 * g + .1804375 * b) / (.9504700 * 25))
    val y = f((.2126729 * r + .7151522 * g + .0721750 * b) / (1.0000001 * 25))
    val z = f((.0193339 * r + .1191920 * g + .9503041 * b) / (1.0888300 * 25))
    return LabSample(116 * y - 16, 500 * (x - y), 200 * (y - z), limit)
}

internal fun compareProofPatch(left: IntArray, right: IntArray): PatchDelta? {
    val l = sampleLab(left) ?: return null
    val r = sampleLab(right) ?: return null
    val hue = if (hypot(l.a, l.b) < 5 || hypot(r.a, r.b) < 5) null
    else (Math.toDegrees(atan2(r.b, r.a) - atan2(l.b, l.a)) + 540) % 360 - 180
    return PatchDelta(r.l - l.l, r.a - l.a, r.b - l.b, hue, l.limit || r.limit)
}

private fun readPair(left: ImageBitmap, right: ImageBitmap, cursor: Offset): PatchDelta? {
    if (left.width != right.width || left.height != right.height ||
        left.width !in 5..512 || left.height !in 5..512
    ) return null
    val x = ((cursor.x * left.width).toInt() - 2).coerceIn(0, left.width - 5)
    val y = ((cursor.y * left.height).toInt() - 2).coerceIn(0, left.height - 5)
    fun pixels(image: ImageBitmap) = IntArray(25).also {
        image.readPixels(it, startX = x, startY = y, width = 5, height = 5, stride = 5)
    }
    return try {
        compareProofPatch(pixels(left), pixels(right))
    } catch (_: RuntimeException) {
        null // unreadable software or hardware backing; don't invent a value
    } catch (_: OutOfMemoryError) {
        null
    }
}

@Composable
internal fun Modifier.patchGestures(point: MutableState<Offset?>): Modifier {
    val cursor = point.value ?: return this
    val title = stringResource(R.string.patch_toggle)
    val position = "X ${(cursor.x * 100).roundToInt()}% · Y ${(cursor.y * 100).roundToInt()}%"
    val actions = listOf(
        stringResource(R.string.patch_left) to Offset(-.05f, 0f),
        stringResource(R.string.patch_right) to Offset(.05f, 0f),
        stringResource(R.string.patch_up) to Offset(0f, -.05f),
        stringResource(R.string.patch_down) to Offset(0f, .05f),
    )
    fun nudge(delta: Offset): Boolean {
        val old = point.value ?: return false
        val next = old + delta
        point.value = Offset(next.x.coerceIn(0f, 1f), next.y.coerceIn(0f, 1f))
        return point.value != old
    }
    return this
        .pointerInput(point) {
            detectTapGestures { p ->
                if (size.width > 0 && size.height > 0 && point.value != null) {
                    point.value = Offset((p.x / size.width).coerceIn(0f, 1f), (p.y / size.height).coerceIn(0f, 1f))
                }
            }
        }
        .semantics {
            contentDescription = title
            stateDescription = position
            customActions = actions.map { (label, d) -> CustomAccessibilityAction(label) { nudge(d) } }
        }
        .onKeyEvent {
            if (it.type != KeyEventType.KeyDown) false
            else when (it.key) {
                Key.DirectionLeft -> nudge(actions[0].second)
                Key.DirectionRight -> nudge(actions[1].second)
                Key.DirectionUp -> nudge(actions[2].second)
                Key.DirectionDown -> nudge(actions[3].second)
                else -> false
            }
        }
        .focusable()
}

@Composable
internal fun ProofLoupe(cursor: Offset?, image: ImageBitmap) {
    if (cursor == null || image.width < 5 || image.height < 5) return
    Canvas(Modifier.fillMaxSize()) {
        fun centre(v: Float, n: Int) = ((v * n).toInt().coerceIn(2, n - 3) + .5f) / n
        val p = Offset(centre(cursor.x, image.width) * size.width, centre(cursor.y, image.height) * size.height)
        val radius = maxOf(6.dp.toPx(), 2.5f * size.width / image.width)
        drawCircle(SpStyle.ink.copy(alpha = .8f), radius, p, style = Stroke(3.dp.toPx()))
        drawCircle(SpStyle.primary, radius, p, style = Stroke(1.dp.toPx()))
    }
}

@Composable
internal fun ProofPatch(
    tag: String, point: MutableState<Offset?>, left: ImageBitmap, right: ImageBitmap,
) {
    if (left.width !in 5..512 || left.height !in 5..512) return
    SpFlag(spS(R.string.patch_toggle), point.value != null) {
        point.value = if (it) Offset(.5f, .5f) else null
    }
    val cursor = point.value ?: return
    var sample by remember(left, right, cursor) { mutableStateOf<PatchDelta?>(null) }
    var ready by remember(left, right, cursor) { mutableStateOf(false) }
    LaunchedEffect(left, right, cursor) {
        sample = withContext(Dispatchers.Default) { readPair(left, right, cursor) }
        ready = true
    }
    val delta = sample
    if (delta != null) {
        val numbers = NumberFormat.getNumberInstance().apply {
            maximumFractionDigits = 1
            minimumFractionDigits = 1
        }
        fun signed(v: Double) = when {
            abs(v) < .05 -> numbers.format(0)
            v > 0 -> "+" + numbers.format(v)
            else -> numbers.format(v)
        }
        val angle = delta.hue?.let { signed(it) + "°" } ?: "—"
        Text(
            "ΔL* ${signed(delta.light)}    Δa* ${signed(delta.a)}    Δb* ${signed(delta.b)}    Δh $angle",
            Modifier.testTag("$tag.photo.sample"), color = SpStyle.primary, style = SpDesign.label,
        )
        if (delta.limit) Text(spS(R.string.patch_limit), style = SpDesign.help, color = SpStyle.accent)
    } else if (ready) {
        Text(spS(R.string.patch_unavailable), style = SpDesign.help, color = SpStyle.secondaryText)
    }
    SpHelp(spS(R.string.patch_guide))
}
