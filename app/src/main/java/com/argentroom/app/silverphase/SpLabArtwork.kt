/*
 * Argentroom • original contact labels for Film Lab. GPL-3.0-only.
 * Decorative illustrations, not package photographs or simulated previews.
 */
package com.argentroom.app.silverphase

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.argentroom.app.R

internal const val LAB_ART = "lab-art:"

/** Identical marks on the camera rail, editor card, list and contact sheet. */
private const val PRINT_STOCK = "PRINT"
private const val NEGATIVE_STOCK = "NEGATIVE"
private const val SLIDE_STOCK = "REVERSAL"

private enum class Label(
    val id: String, val code: String, private val palette: LabPalette,
    val headline: String, val cut: String, val medium: String, val study: String? = null,
) {
    ALTITUDE("lab_altitude_d", "01", LabPalette.ALTITUDE, "Altitude", "D", NEGATIVE_STOCK),
    SILVER("lab_silver_r", "02", LabPalette.SILVER, "Silver", "R", SLIDE_STOCK),
    BLUE("lab_blue_hour", "03", LabPalette.BLUE, "Blue", "Hour", NEGATIVE_STOCK),
    NOCTURNE("lab_nocturne_t", "04", LabPalette.NOCTURNE, "Nocturne", "T", NEGATIVE_STOCK),
    UMBER("lab_umber_fibre", "05", LabPalette.UMBER, "Umber", "Fibre", PRINT_STOCK),
    CARBON("lab_carbon_print", "06", LabPalette.CARBON, "Carbon", "Print", PRINT_STOCK),
    DOUBLE("lab_double_x", "07", LabPalette.DOUBLE, "Double-X", "5222", NEGATIVE_STOCK, "Kodak 5222"),
    REVERSAL("lab_tri_x_r", "08", LabPalette.REVERSAL, "Tri-X", "7266", SLIDE_STOCK, "Kodak 7266"),
    PRINT("lab_print_2302", "09", LabPalette.PRINT, "Silver Print", "2302", PRINT_STOCK, "Kodak 2302"),
    PRISM("lab_prism_64", "10", LabPalette.PRISM, "Prism", "64", SLIDE_STOCK),
    QUARTZ("lab_quartz_25", "11", LabPalette.QUARTZ, "Quartz", "25", SLIDE_STOCK),
    LUMEN("lab_lumen_40", "12", LabPalette.LUMEN, "Lumen", "40", PRINT_STOCK);

    val ink: Color get() = palette.ink
    val paper: Color get() = palette.paper
    val foil: Color get() = palette.foil
}

/** Light header = print material. A study credits its source below the
 * independent imprint; it never puts a manufacturer's mark on a made-up emulsion. */
private fun Label.typeset() = LabelPlate().apply {
    val stock = medium == PRINT_STOCK
    val ground = if (stock) paper.toArgb() else ink.toArgb()
    val text = if (stock) ink.toArgb() else paper.toArgb()
    block(0, 0, 320, 40, ground)
    title("Argentroom Film Lab", 14, 30, 27, 244, text, LabelPlate.bold, -.01f)
    title(code, 298, 30, 24, 34, text, LabelPlate.narrow, .035f, Paint.Align.RIGHT)
    block(0, 40, 320, 44, foil.toArgb())
    title(headline, 13, 88, 43, 145, paper.toArgb(), LabelPlate.narrow)
    title(cut, 13, 134, 51, 145, foil.toArgb())
    block(0, 148, 320, 180, if (stock) paper.toArgb() else foil.toArgb())
    title(medium, 15, 171, 20, 127, ink.toArgb(), LabelPlate.narrow, .08f)
    if (study != null) {
        title("Study: " + study, 303, 171, 20, 158, ink.toArgb(), LabelPlate.plain, .0f, Paint.Align.RIGHT)
    } else {
        repeat(15) { i ->
            val x = 182 + i * 8
            block(x, 157, x + if (i % 3 == 0) 5 else 2, 171, ink.toArgb())
        }
    }
}

@Composable
internal fun SpLabArtwork(id: String, modifier: Modifier) {
    val label = Label.entries.firstOrNull { it.id == id } ?: return
    Box(modifier.drawWithCache {
        val x = size.width / 160f
        val y = size.height / 90f
        val tint = Brush.verticalGradient(
            listOf(label.ink, label.foil.copy(alpha = .16f)), endY = 90f,
        )
        val lines = when (label) {
            Label.ALTITUDE -> List(13) { i ->
                val k = 3.7f * i
                Path().apply {
                    moveTo(0f, 39f + k)
                    cubicTo(23f, 30f + k, 49f, 82f + k, 105f, 27f + k)
                    cubicTo(132f, -4f + k, 145f, 25f + k, 158f, 17f + k)
                }
            }
            Label.QUARTZ -> List(6) { i ->
                val d = 4f * i
                Path().apply {
                    moveTo(0f, 62f + d)
                    cubicTo(50f, 62f + d, 51f, 20f + d, 114f, 20f + d)
                    lineTo(160f, 20f + d)
                    lineTo(160f, 74f)
                    lineTo(0f, 74f)
                    close()
                }
            }
            else -> emptyList()
        }
        val plate = label.typeset()
        onDrawBehind {
            if (x <= 0f || y <= 0f) return@onDrawBehind
            scale(x, y, Offset.Zero) {
                drawRect(label.ink, size = Size(160f, 90f))
                drawRect(tint, size = Size(160f, 90f))
                clipRect(82f, 22f, 160f, 74f) {
                    withTransform({
                        translate(61f, 21f)
                        scale(.75f, .75f, Offset.Zero)
                    }) { drawEmblem(label, lines) }
                }
            }
            drawIntoCanvas { plate.draw(it.nativeCanvas, size.width, size.height) }
        }
    })
}

private fun DrawScope.drawEmblem(label: Label, lines: List<Path>) = with(label) {
    when (this) {
        Label.ALTITUDE -> {
            drawCircle(foil, 15f, Offset(104f, 21f))
            lines.forEachIndexed { i, line ->
                drawPath(line, paper.copy(.96f - i * .042f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(if (i % 4 == 0) 2f else .9f))
            }
        }
        Label.LUMEN -> {
            // Print-room light well: progressively lift the paper above the base.
            for (i in 0..7) {
                val x = 6f + i * 18f
                val rise = i * 4f
                drawRect(foil.copy(.2f + i * .08f), Offset(x, 43f - rise), Size(16f, 42f))
                drawRect(paper.copy(.25f + i * .1f), Offset(x, 41f - rise), Size(16f, 8f))
                drawLine(ink, Offset(x, 57f - rise), Offset(x + 16f, 57f - rise), .75f)
            }
            drawCircle(paper, 11f, Offset(30f, 19f))
            drawLine(paper, Offset(7f, 66f), Offset(152f, 66f), 1.1f)
        }
        Label.SILVER -> {
            val c = Offset(86f, 39f)
            drawCircle(Brush.horizontalGradient(listOf(paper, foil), 50f, 108f), 33f, c)
            drawCircle(ink, 28f, Offset(96f, 30f))
            for (i in 1..3) drawCircle(paper.copy(.44f / i), 35f + i * 5f, c,
                style = androidx.compose.ui.graphics.drawscope.Stroke(.85f))
            drawLine(foil, Offset(5f, 48f), Offset(155f, 26f), .75f)
        }
        Label.BLUE -> {
            drawCircle(foil, 17f, Offset(101f, 32f))
            drawRect(ink, Offset(0f, 39f), Size(160f, 40f))
            repeat(8) { i ->
                val y = 39f + 4.3f * i
                drawLine(paper.copy(.48f - i * .045f), Offset(4f, y), Offset(156f, y), .9f)
                val dx = 15f - i * 1.7f
                val x = 101f + (i % 3 - .9f) * 3.1f
                drawLine(foil.copy(.96f - i * .10f), Offset(x-dx, y), Offset(x+dx, y), 2.2f)
            }
        }
        Label.NOCTURNE -> {
            repeat(19) { i ->
                val x = 6f + i * 8f
                val h = (17 + (i * 13 + i * i * 3) % 37).toFloat()
                drawRect(paper.copy(.10f + .025f * (i % 6)), Offset(x, 71f-h), Size(6f, h))
                repeat(4) { j ->
                    if ((i + j * 2) % 5 < 2) drawRect(if (i % 4 == 0) foil else paper.copy(.84f),
                        Offset(x + 2f, 73f - h + 4f * j), Size(2f, 1.5f))
                }
            }
            for (i in 0..3) {
                val y = 53f + 4f * i
                drawLine(if (i == 1) paper else foil.copy(.91f - i * .1f),
                    Offset(0f, y), Offset(160f, 11f + 8f * i), if (i == 0) 2.5f else 1.2f)
            }
        }
        Label.UMBER -> {
            repeat(8) { i ->
                withTransform({ rotate(-25f + 5.6f * i, Offset(83f, 61f)) }) {
                    val origin = Offset(52f + i * 1.5f, 10f + 3.2f * i)
                    drawRect(if (i == 7) paper else foil.copy(.93f - i * .06f), origin, Size(70f, 53f))
                    drawRect(ink.copy(.87f), origin + Offset(1.8f, 1.8f), Size(66.4f, 49.4f))
                    if (i == 7) drawCircle(paper, 9f, origin + Offset(35f, 19f))
                }
            }
        }
        Label.DOUBLE -> {
            // Two shutters. Their changing width evokes the time family.
            for (k in 0..1) {
                val x = 22f + 60f * k
                repeat(5) { i ->
                    val step = i * 5f
                    drawLine(foil.copy(alpha = .44f + i * .14f),
                        Offset(x + 31f + step, 4f), Offset(x - 11f + step, 72f), 1.6f + i * .46f)
                }
                drawLine(paper, Offset(x - 5f, 6f), Offset(x + 42f, 72f), 8f)
            }
        }
        Label.REVERSAL -> {
            // Positive / negative halves of a daylight disc.
            drawRect(paper, Offset(80f, 0f), Size(80f, 72f))
            drawCircle(ink, 28f, Offset(80f, 38f))
            clipRect(0f, 4f, 80f, 72f) { drawCircle(paper, 28f, Offset(80f, 38f)) }
            repeat(3) { i ->
                val y = 25f + i * 11f
                drawLine(foil, Offset(12f, y), Offset(148f, y), 2.4f)
            }
            drawCircle(foil, 6.5f, Offset(80f, 36f))
        }
        Label.PRINT -> {
            // Contact print: the same frame passed beneath five lamps.
            repeat(5) { i ->
                val x = 6f + i * 30f
                val w = 25.5f
                drawRect(foil.copy(alpha = .36f + i * .15f), Offset(x, 8f), Size(w, 59f))
                drawCircle(paper, 9f, Offset(x + 12.75f, 27f))
                drawRect(ink.copy(alpha = .84f - .14f * i), Offset(x, 40f), Size(w, 19f))
                for (j in 0..2) {
                    val y = 43f + j * 4.5f
                    drawLine(paper.copy(.8f - j * .18f), Offset(x + 3f, y), Offset(x + 22f, y), 1f)
                }
            }
        }
        Label.QUARTZ -> {
            // Late sun on a windscreen: fine concentric facets and a shoulder
            // that rolls gently beneath the horizontal highlight limit.
            val sun = Offset(112f, 24f)
            drawCircle(paper.copy(.12f), 37f, sun)
            drawCircle(foil.copy(.33f), 26f, sun)
            drawCircle(paper, 19f, sun)
            drawLine(paper.copy(.64f), Offset(8f, 17f), Offset(153f, 17f), .75f)
            lines.forEachIndexed { i, layer ->
                drawPath(layer, if (i % 2 == 0) ink else foil.copy(.98f - .10f * i))
            }
            drawLine(paper, Offset(64f, 33f), Offset(64f, 53f), .9f)
            drawLine(paper, Offset(54f, 43f), Offset(74f, 43f), .9f)
            drawCircle(paper, 2.5f, Offset(64f, 43f))
        }
        Label.PRISM -> {
            // A small aperture opens onto four short-wave bands. This is
            // an emblem; the actual coefficients are in the profile viewer.
            val axis = Offset(75f, 38f)
            drawCircle(foil.copy(alpha = .16f), 38f, axis)
            drawCircle(paper, 28f, axis)
            drawCircle(ink, 25f, axis)
            drawCircle(foil, 18f, axis)
            drawCircle(ink, 13f, axis)
            drawLine(paper, Offset(4f, 38f), axis, 2f)
            repeat(4) { i ->
                val ray = Offset(157f, 7f + i * 20f)
                drawLine(ink, axis, ray, 8f)
                drawLine(if (i == 0) paper else foil.copy(alpha = 1f - .14f * i), axis, ray, 4.5f)
            }
            drawCircle(paper, 5f, axis)
        }
        Label.CARBON -> {
            withTransform({ rotate(-13f, Offset(80f, 38f)) }) {
                drawRect(foil, Offset(-8f, 6f), Size(176f, 64f))
                repeat(18) { i ->
                    for (y in listOf(8f, 63f)) drawRect(ink, Offset(i * 10f, y), Size(6.5f, 4.8f))
                }
                repeat(4) { i ->
                    drawRect(ink, Offset(-17f + 63f * i, 16f), Size(59f, 44f))
                }
                drawCircle(paper, 15f, Offset(76f, 38f))
                drawCircle(foil, 8f, Offset(76f, 38f))
            }
        }
    }
}

/** An icon, not a scaled text button. Keep a 48 dp target, a 36 × 22 dp enamel
 * stamp and a localised TalkBack label even when other text is enlarged. */
@Composable
internal fun SpLabSwitch(active: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val view = LocalView.current
    val title = spS(R.string.lab_group)
    val reduce = LocalSpReduceMotion.current
    val plate = animateColorAsState(
        if (active) SpStyle.accent else SpStyle.accent.copy(.13f),
        if (reduce) SpMotion.snap() else SpMotion.easeOut(155), label = "labPlate",
    )
    val ink = animateColorAsState(
        if (active) SpStyle.ink else SpStyle.accent,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(155), label = "labInk",
    )
    Box(
        modifier.spPressable(role = Role.Checkbox, pressedScale = .96f) {
            SpHaptics.select(view)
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
