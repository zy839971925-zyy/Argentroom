/*
 * Argentroom · Letterpress. Original, programmatic catalogue identifiers, not
 * packaging photographs, official labels or colour samples. GPL-3.0-only.
 */
package com.argentroom.app.silverphase

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

internal const val BOX_ART = "box-art:"

private enum class Face {
    EVERYDAY, SUPERIA, APS, PRO, NEOPAN, SLIDE, ETERNA, ILFORD, DELTA,
    NIGHT, EKTACHROME, CHROME, PORTRA, ROYAL, PRESS, COLOUR, VISION,
}

private data class Carton(val face: Face, val line: String, val model: String, val spot: Int)

// The catalogue ID, not its order, spelling, nominal speed or the current locale,
// identifies a printing plate. Two emulsions at the same speed need different marks.
private val cartons = buildMap<String, Carton> {
    fun plate(id: String, face: Face, line: String, model: String, spot: Int) {
        put(id, Carton(face, line, model, spot))
    }
    plate("fujifilm_200", Face.EVERYDAY, "COLOR", "200", 0xad125a)
    plate("fujifilm_400", Face.EVERYDAY, "COLOR", "400", 0x103d9e)
    plate("fujifilm_64t_type_ii", Face.SLIDE, "TYPE II", "64T", 0x924270)
    plate("fujifilm_astia_100f", Face.SLIDE, "ASTIA", "100F", 0x9e526f)
    plate("fujifilm_eterna_250", Face.ETERNA, "ETERNA", "250", 0x9774bf)
    plate("fujifilm_eterna_250d", Face.ETERNA, "ETERNA", "250D", 0xf99737)
    plate("fujifilm_eterna_400", Face.ETERNA, "ETERNA", "400", 0x2bb18a)
    plate("fujifilm_eterna_500", Face.ETERNA, "ETERNA", "500", 0x43add7)
    plate("fujifilm_eterna_vivid_160", Face.ETERNA, "ETERNA VIVID", "160", 0xe34369)
    plate("fujifilm_f_64d", Face.ETERNA, "F SERIES", "F-64D", 0xc1c74d)
    plate("fujifilm_neopan_1600", Face.NEOPAN, "NEOPAN", "1600", 0xbb354b)
    plate("fujifilm_neopan_400", Face.NEOPAN, "NEOPAN", "400", 0x28788b)
    plate("fujifilm_nexia_400", Face.APS, "NEXIA", "400", 0x085775)
    plate("fujifilm_nexia_800", Face.APS, "NEXIA", "800", 0x6c2f86)
    plate("fujifilm_nexia_a200", Face.APS, "NEXIA", "A200", 0x9d3056)
    plate("fujifilm_npl_160", Face.PRO, "NPL", "160", 0x80285a)
    plate("fujifilm_pro_160c", Face.PRO, "PRO", "160C", 0xb03c38)
    plate("fujifilm_pro_160s", Face.PRO, "PRO", "160S", 0x6b4477)
    plate("fujifilm_pro_800z", Face.PRO, "PRO", "800Z", 0x127178)
    plate("fujifilm_provia_400f", Face.SLIDE, "PROVIA", "400F", 0x15489d)
    plate("fujifilm_reala_500d", Face.ETERNA, "REALA", "500D", 0x67c99f)
    plate("fujifilm_sensia_100", Face.SLIDE, "SENSIA", "100", 0x9b3560)
    plate("fujifilm_sensia_200", Face.SLIDE, "SENSIA", "200", 0x8e4229)
    plate("fujifilm_sensia_400", Face.SLIDE, "SENSIA", "400", 0x383396)
    plate("fujifilm_superia_100", Face.SUPERIA, "SUPERIA", "100", 0xc42f35)
    plate("fujifilm_superia_1600", Face.SUPERIA, "SUPERIA", "1600", 0x583584)
    plate("fujifilm_superia_200", Face.SUPERIA, "SUPERIA", "200", 0xb21472)
    plate("fujifilm_superia_reala", Face.SUPERIA, "SUPERIA REALA", "100", 0x323943)
    plate("fujifilm_superia_xtra_800", Face.SUPERIA, "SUPERIA X-TRA", "800", 0x1b5291)
    plate("fujifilm_true_definition_400", Face.SUPERIA, "TRUE DEFINITION", "400", 0x126569)
    plate("fujifilm_velvia_100f", Face.SLIDE, "VELVIA", "100F", 0x912879)
    plate("fujifilm_velvia_50", Face.SLIDE, "VELVIA", "50", 0xbd1b4d)

    plate("ilford_delta_100", Face.DELTA, "DELTA", "100", 0x4c8baf)
    plate("ilford_delta_3200", Face.DELTA, "DELTA", "3200", 0xd8b770)
    plate("ilford_delta_400", Face.DELTA, "DELTA", "400", 0xb77ebc)
    plate("ilford_fp4_plus_125", Face.ILFORD, "FP4 PLUS", "125", 0x214587)
    plate("ilford_ortho_plus_80", Face.ILFORD, "ORTHO PLUS", "80", 0x92232d)
    plate("ilford_pan_f_plus_50", Face.ILFORD, "PAN F PLUS", "50", 0x7c3815)
    plate("ilford_sfx_200", Face.ILFORD, "SFX", "200", 0x892244)
    plate("ilford_xp2_super_400", Face.ILFORD, "XP2 SUPER", "400", 0x4b3377)

    plate("kodak_double_x_5222", Face.NIGHT, "DOUBLE-X", "5222", 0xf3b645)
    plate("kodak_ektachrome_100_plus", Face.EKTACHROME, "EKTACHROME", "100 PLUS", 0x064dbf)
    plate("kodak_ektachrome_100d_7294", Face.EKTACHROME, "EKTACHROME  7294", "100D", 0x0d527b)
    plate("kodak_ektachrome_160t", Face.EKTACHROME, "EKTACHROME", "160T", 0x5b3682)
    plate("kodak_ektachrome_320t", Face.EKTACHROME, "EKTACHROME", "320T", 0x5c214e)
    plate("kodak_ektachrome_400x", Face.EKTACHROME, "EKTACHROME", "400X", 0x004080)
    plate("kodak_ektachrome_64", Face.EKTACHROME, "EKTACHROME", "64", 0x1446a9)
    plate("kodak_ektachrome_64t", Face.EKTACHROME, "EKTACHROME", "64T", 0x383b91)
    plate("kodak_ektachrome_e100_2", Face.EKTACHROME, "EKTACHROME", "100  #2", 0x142c8c)
    plate("kodak_ektachrome_e100g", Face.EKTACHROME, "EKTACHROME", "E100G", 0x00765d)
    plate("kodak_ektachrome_e100vs", Face.EKTACHROME, "EKTACHROME", "E100VS", 0xac303a)
    plate("kodak_ektachrome_e200", Face.EKTACHROME, "EKTACHROME", "E200", 0x004476)
    plate("kodak_ektachrome_p1600", Face.EKTACHROME, "EKTACHROME", "P1600", 0x0a2350)
    plate("kodak_ektapress_pj100", Face.PRESS, "EKTAPRESS", "PJ100", 0x3781aa)
    plate("kodak_ektapress_pj800", Face.PRESS, "EKTAPRESS", "PJ800", 0xb93d67)
    plate("kodak_elite_chrome_400", Face.EKTACHROME, "ELITE CHROME", "400", 0x024b61)
    plate("kodak_high_definition_400", Face.COLOUR, "HIGH DEFINITION", "400", 0x186760)
    plate("kodak_kodachrome_200", Face.CHROME, "KODACHROME", "200", 0x951b18)
    plate("kodak_kodachrome_25", Face.CHROME, "KODACHROME", "25", 0xbf3422)
    plate("kodak_plus_x_125", Face.NIGHT, "PLUS-X", "125", 0x80bee3)
    plate("kodak_portra_100t", Face.PORTRA, "PORTRA", "100T", 0x35336d)
    plate("kodak_portra_160nc", Face.PORTRA, "PORTRA", "160NC", 0x876041)
    plate("kodak_portra_160vc", Face.PORTRA, "PORTRA", "160VC", 0xb14362)
    plate("kodak_portra_400nc", Face.PORTRA, "PORTRA", "400NC", 0x4a507c)
    plate("kodak_portra_400vc", Face.PORTRA, "PORTRA", "400VC", 0x7c386d)
    plate("kodak_pro_100", Face.COLOUR, "PRO", "100", 0x782e65)
    plate("kodak_pro_400mc", Face.COLOUR, "PRO", "400 MC", 0x313684)
    plate("kodak_pro_image_100", Face.COLOUR, "PRO IMAGE", "100", 0x075277)
    plate("kodak_profoto_100", Face.COLOUR, "PROFOTO", "100", 0x883222)
    plate("kodak_royal_gold_100", Face.ROYAL, "ROYAL GOLD", "100", 0x363341)
    plate("kodak_royal_gold_200", Face.ROYAL, "ROYAL GOLD", "200", 0x512a6d)
    plate("kodak_royal_gold_400", Face.ROYAL, "ROYAL GOLD", "400", 0x17377a)
    plate("kodak_royal_supra_400", Face.ROYAL, "ROYAL SUPRA", "400", 0x15352b)
    plate("kodak_supra_200", Face.PRESS, "SUPRA", "200", 0xb24871)
    plate("kodak_supra_400", Face.PRESS, "SUPRA", "400", 0x37746f)
    plate("kodak_tmax_400", Face.NIGHT, "T-MAX", "400", 0xa595ff)
    plate("kodak_tmax_p3200", Face.NIGHT, "T-MAX", "P3200", 0xe6e4de)
    plate("kodak_ultra_color_100uc", Face.COLOUR, "ULTRA COLOR", "100UC", 0x9c244b)
    plate("kodak_ultra_color_400uc", Face.COLOUR, "ULTRA COLOR", "400UC", 0x681e6f)
    plate("kodak_vericolor_iii", Face.PORTRA, "VERICOLOR", "III", 0x884345)
    plate("kodak_vision2_100t", Face.VISION, "VISION 2", "100T", 0x8dcfe0)
    plate("kodak_vision2_200t", Face.VISION, "VISION 2", "200T", 0x94b5dc)
    plate("kodak_vision2_250d", Face.VISION, "VISION 2", "250D", 0xffac36)
    plate("kodak_vision2_500t", Face.VISION, "VISION 2", "500T", 0xabb4df)
    plate("kodak_vision2_50d", Face.VISION, "VISION 2", "50D", 0xffce3f)
    plate("kodak_vision2_expression_500t", Face.VISION, "VISION 2  EXPRESSION", "500T", 0xf89982)
    plate("kodak_vision_200t", Face.VISION, "VISION", "200T", 0xa4d4d8)
    plate("kodak_vision_250d", Face.VISION, "VISION", "250D", 0xf8b150)
    plate("kodak_vision_320t", Face.VISION, "VISION", "320T", 0x8dafcd)
    plate("kodak_vision_500t", Face.VISION, "VISION", "500T", 0xb2acf0)
    plate("kodak_vision_500t_5263", Face.VISION, "VISION   5263", "500T", 0xe6a3df)
    plate("kodak_vision_800t", Face.VISION, "VISION", "800T", 0x9d9cd3)
}

internal fun spBoxArt(id: String): String? = if (id in cartons) BOX_ART + id else null

/**
 * A 320 × 180 plate. All type fitting, shader construction, paths and paints
 * are cached at layout, not re-created as a contact sheet moves under a finger.
 * Titles outside the artwork remain selectable-scale text and carry semantics.
 */
internal class LabelPlate {
    private val layers = ArrayList<(Canvas) -> Unit>(12)

    fun block(x: Int, y: Int, right: Int, bottom: Int, ink: Int) {
        val p = solid(ink)
        layers += { it.drawRect(x.toFloat(), y.toFloat(), right.toFloat(), bottom.toFloat(), p) }
    }

    fun grad(y: Int, bottom: Int, a: Int, b: Int, c: Int) {
        val p = Paint().apply {
            shader = LinearGradient(0f, y.toFloat(), 320f, bottom.toFloat(),
                intArrayOf(opaque(a), opaque(b), opaque(c)), null, Shader.TileMode.CLAMP)
        }
        layers += { it.drawRect(0f, y.toFloat(), 320f, bottom.toFloat(), p) }
    }

    fun ribbon(x: Int, y: Int, right: Int, bottom: Int, skew: Int, ink: Int) {
        val p = solid(ink)
        val stripe = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(right.toFloat(), y.toFloat())
            lineTo((right + skew).toFloat(), bottom.toFloat())
            lineTo((x + skew).toFloat(), bottom.toFloat())
            close()
        }
        layers += { it.drawPath(stripe, p) }
    }

    fun title(
        value: String, x: Int, baseline: Int, size: Int, width: Int, ink: Int,
        type: Typeface = bold, tracking: Float = -.03f, align: Paint.Align = Paint.Align.LEFT,
    ) {
        val p = solid(ink).apply {
            typeface = type
            textSize = size.toFloat()
            isSubpixelText = true
            textAlign = align
            letterSpacing = tracking
            textScaleX = (width.toFloat() / measureText(value).coerceAtLeast(1f)).coerceAtMost(1f)
        }
        layers += { it.drawText(value, x.toFloat(), baseline.toFloat(), p) }
    }

    fun draw(canvas: Canvas, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val save = canvas.save()
        try {
            canvas.scale(w / 320f, h / 180f)
            canvas.clipRect(0, 0, 320, 180)
            for (i in layers.indices) layers[i](canvas)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    companion object {
        val bold: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        val plain: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val classic: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val italic: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
        val narrow: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        private fun opaque(ink: Int) = ink or 0xff000000.toInt()
        private fun solid(ink: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = opaque(ink) }
    }
}

@Composable
internal fun SpBoxArtwork(id: String, modifier: Modifier) {
    val carton = cartons[id] ?: return
    Box(modifier.drawWithCache {
        val plate = LabelPlate().apply { composeCarton(carton) }
        onDrawBehind {
            drawIntoCanvas { plate.draw(it.nativeCanvas, size.width, size.height) }
        }
    })
}

private const val BLACK = 0x121315
private const val WHITE = 0xfffcf2
private const val GREEN = 0x007b45
private const val GOLD = 0xffc027
private const val RED = 0xa41516
private const val FOIL = 0xffdb91

private fun LabelPlate.yellowBand(y: Int = 0, detail: String = "PROFESSIONAL") {
    block(0, y, 320, y + 45, GOLD)
    title("Kodak", 15, y + 34, 38, 111, RED)
    title(detail, 135, y + 32, 22, 167, BLACK, LabelPlate.narrow, .06f)
}

private fun LabelPlate.fujiMark() {
    block(0, 0, 320, 45, GREEN)
    title("FUJIFILM", 16, 34, 35, 176, WHITE)
}

private fun LabelPlate.composeCarton(box: Carton) {
    val (face, line, model, spot) = box
    val right = Paint.Align.RIGHT
    val centre = Paint.Align.CENTER
    val serif = LabelPlate.classic
    val plain = LabelPlate.plain
    val bold = LabelPlate.bold
    val italic = LabelPlate.italic
    val narrow = LabelPlate.narrow
    when (face) {
        Face.EVERYDAY -> {
            block(0, 0, 320, 180, WHITE)
            title("FUJIFILM", 300, 54, 47, 212, BLACK, bold, -.04f, right)
            grad(68, 180, 0x006431, GREEN, 0x039e4d)
            ribbon(121, 68, 320, 180, 23, spot)
            ribbon(-33, 0, 4, 68, 67, 0xf9bd20)
            ribbon(-12, 0, 16, 68, 67, 0xe53c2b)
            ribbon(-40, 0, -10, 68, 67, GREEN)
            title(line, 18, 130, 32, 102, WHITE, bold, -.01f)
            block(18, 141, 116, 144, WHITE)
            title(model, 302, 153, 95, 159, WHITE, italic, -.06f, right)
        }
        Face.SUPERIA -> {
            grad(0, 180, 0x004e34, GREEN, 0x42a048)
            ribbon(256, 0, 285, 180, -91, 0x097155)
            ribbon(280, 0, 294, 180, -91, 0xb4cc40)
            ribbon(296, 0, 308, 180, -91, 0xf8c52e)
            ribbon(310, 0, 320, 180, -91, 0xde431f)
            ribbon(155, 83, 410, 180, -49, spot)
            title("FUJIFILM", 16, 40, 36, 202, WHITE)
            title(line, 15, 77, 40, 207, WHITE, italic)
            title(model, 300, 158, 85, 177, WHITE, bold, -.04f, right)
        }
        Face.APS -> {
            grad(0, 180, 0x153d2c, GREEN, 0x04946e)
            ribbon(174, 0, 400, 180, -76, spot)
            ribbon(173, 0, 179, 180, -76, WHITE)
            title("FUJIFILM", 16, 39, 30, 139, WHITE)
            title(line, 13, 104, 48, 123, FOIL, italic)
            title("APS", 15, 150, 31, 64, WHITE, plain, .08f)
            title(model, 306, 140, 86, 154, WHITE, bold, -.06f, right)
        }
        Face.PRO -> {
            block(0, 0, 320, 180, WHITE)
            fujiMark()
            block(0, 67, 320, 151, spot)
            title(line, 16, 128, 54, 103, WHITE, narrow)
            title(model, 303, 132, 72, 176, WHITE, bold, -.05f, right)
            title("COLOR  NEGATIVE", 16, 173, 17, 250, BLACK, plain, .15f)
        }
        Face.NEOPAN -> {
            grad(0, 180, 0xb0b7b3, 0xf5f3ee, 0xa7adaf)
            fujiMark()
            block(0, 45, 320, 99, BLACK)
            title(line, 16, 87, 43, 247, WHITE, bold, .025f)
            block(0, 99, 78, 180, spot)
            title(model, 301, 163, 74, 195, BLACK, bold, -.04f, right)
        }
        Face.SLIDE -> {
            grad(0, 180, BLACK, 0x161929, spot)
            fujiMark()
            block(0, 71, 320, 75, FOIL)
            block(165, 74, 320, 145, spot)
            block(161, 74, 165, 146, FOIL)
            block(0, 145, 320, 148, FOIL)
            title(line, 12, 125, 47, 139, FOIL, serif, -.05f)
            title(model, 243, 128, 56, 131, WHITE, bold, -.04f, centre)
            title("COLOR  REVERSAL", 16, 170, 17, 241, FOIL, plain, .12f)
        }
        Face.ETERNA -> {
            grad(0, 180, 0x082f2d, 0x162225, 0x121116)
            block(0, 0, 320, 8, GREEN)
            title("FUJIFILM", 17, 47, 33, 160, WHITE)
            title(line, 14, 95, 52, 287, WHITE, plain, .05f)
            block(0, 105, 320, 180, spot)
            repeat(5) { k -> block(15 + k * 21, 141, 27 + k * 21, 150, BLACK) }
            title(model, 304, 166, 65, 168, BLACK, bold, -.04f, right)
        }
        Face.DELTA -> {
            block(0, 0, 320, 180, BLACK)
            ribbon(238, 0, 274, 180, -78, spot)
            ribbon(292, 0, 298, 180, -78, WHITE)
            title("ILFORD", 15, 45, 43, 175, WHITE)
            title(line, 15, 93, 44, 173, WHITE, narrow, .14f)
            block(0, 108, 320, 180, spot)
            title(model, 304, 165, 64, 181, BLACK, bold, -.03f, right)
        }
        Face.ILFORD -> {
            block(0, 0, 320, 180, WHITE)
            block(0, 0, 320, 54, BLACK)
            title("ILFORD", 16, 43, 45, 179, WHITE)
            block(0, 54, 320, 62, spot)
            title(line, 16, 106, 50, 287, BLACK, narrow)
            block(0, 118, 320, 180, spot)
            title("B&W", 18, 157, 21, 65, WHITE, plain, .08f)
            title(model, 302, 166, 55, 190, WHITE, bold, -.05f, right)
        }
        Face.NIGHT -> {
            block(0, 0, 320, 180, BLACK)
            yellowBand()
            block(0, 45, 17, 180, spot)
            title(line, 32, 95, 46, 269, WHITE, narrow, .02f)
            title(model, 301, 162, 74, 241, spot, bold, -.04f, right)
        }
        Face.EKTACHROME -> {
            grad(0, 180, BLACK, spot, spot)
            yellowBand()
            title(line, 16, 82, 32, 289, WHITE, narrow, .09f)
            block(17, 91, 67, 95, GOLD)
            title(model, 302, 160, 73, 266, WHITE, bold, -.035f, right)
        }
        Face.CHROME -> {
            grad(0, 180, 0xfa982b, GOLD, 0xffcd34)
            title("Kodak", 15, 43, 43, 137, RED)
            block(0, 59, 320, 112, spot)
            title(line, 16, 100, 43, 288, WHITE, narrow, .01f)
            title(model, 300, 164, 58, 159, BLACK, bold, -.04f, right)
        }
        Face.PORTRA -> {
            grad(0, 135, 0x222039, spot, spot)
            title(line, 14, 51, 44, 285, WHITE, plain, .07f)
            block(16, 63, 70, 66, FOIL)
            title(model, 299, 117, 69, 241, WHITE, plain, -.035f, right)
            yellowBand(135)
        }
        Face.ROYAL -> {
            grad(0, 180, 0xf29d30, FOIL, 0xfcbc49)
            title("Kodak", 17, 42, 40, 121, RED)
            ribbon(229, 48, 505, 180, -66, spot)
            ribbon(222, 48, 225, 180, -66, spot)
            block(0, 54, 320, 107, spot)
            title(line, 17, 94, 40, 276, FOIL, serif, -.025f)
            title(model, 300, 162, 60, 114, WHITE, bold, -.05f, right)
        }
        Face.PRESS -> {
            block(0, 0, 320, 180, BLACK)
            yellowBand()
            block(0, 65, 320, 123, spot)
            title(line, 16, 109, 44, 288, WHITE, bold, .03f)
            title(model, 300, 166, 47, 220, WHITE, italic, -.05f, right)
        }
        Face.COLOUR -> {
            block(0, 0, 320, 180, spot)
            yellowBand()
            ribbon(284, 45, 292, 180, -56, GOLD)
            ribbon(300, 45, 306, 180, -56, WHITE)
            title(line, 16, 92, 48, 233, WHITE, narrow)
            title(model, 16, 163, 74, 211, WHITE)
        }
        Face.VISION -> {
            grad(0, 180, 0x0e0f12, 0x242529, 0x121315)
            title("Kodak", 16, 36, 34, 134, 0xff4d42)
            title(line, 16, 77, 45, 284, FOIL, plain, .04f)
            block(0, 89, 320, 180, spot)
            block(0, 93, 320, 96, BLACK)
            title(model, 160, 161, 76, 268, BLACK, bold, -.05f, centre)
        }
    }
}

internal const val LC_ART = "preset-art:lc-standard"

/** A lens scale and orange index, not a manufacturer logo or a roll of film. */
@Composable
internal fun SpLcArtwork(modifier: Modifier) {
    Box(modifier.drawWithCache {
        val plate = LabelPlate().apply {
            grad(0, 180, 0x0e1011, 0x2c3032, 0x101112)
            title("Argentroom Film Lab", 15, 30, 26, 275, WHITE)
            block(0, 40, 320, 44, 0xff6638)
            title("LC", 11, 132, 102, 134, WHITE)
            title("Standard", 155, 91, 35, 151, WHITE, LabelPlate.plain)
            repeat(13) { i ->
                val x = 157 + i * 12
                block(x, 107, x + if (i == 6) 5 else 3, if (i % 3 == 0) 133 else 120,
                    if (i == 6) 0xff6638 else 0xc6cacb)
            }
            block(0, 148, 320, 180, 0xe9e2cd)
            title("PRESET", 14, 171, 21, 90, BLACK, LabelPlate.narrow, .08f)
            title("Provia 100F", 304, 171, 22, 162, BLACK, LabelPlate.plain, .01f, Paint.Align.RIGHT)
        }
        onDrawBehind { drawIntoCanvas { plate.draw(it.nativeCanvas, size.width, size.height) } }
    })
}
