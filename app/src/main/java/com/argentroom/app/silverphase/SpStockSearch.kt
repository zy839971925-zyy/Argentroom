/* Argentroom phone editor: small, local material search. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import java.text.Normalizer
import java.util.Locale

/** Build once per catalogue. Do not change the canonical stock IDs or the displayed names. */
internal class SpStockSearch(
    id: String, name: String, speed: String?, paper: Boolean, positive: Boolean, mono: Boolean,
    balance: String? = null,
) {
    private val fields = listOf(
        compact(id), compact(name), compact(speed.orEmpty()),
        when (id.substringBefore('_')) {
            "kodak" -> "柯达"
            "fujifilm" -> "富士"
            "ilford" -> "伊尔福"
            "lab" -> "film lab filmlab 实验 实验室 试验 " + when (id) {
                "lab_altitude_d" -> "aerial 航空 透明"
                "lab_silver_r" -> "silver 银盐 全色"
                "lab_blue_hour" -> "ortho 正色 蓝调"
                "lab_nocturne_t" -> "retention silver 留银"
                "lab_umber_fibre" -> "warm silver 暖调 银盐"
                "lab_double_x" -> "kodak doublex d-96 d96 黑白 电影 负片 柯达 显影"
                "lab_quartz_25" -> "kodachrome k25 clear quartz slide highlight shoulder 柯达 石英 高光 反转"
                "lab_prism_64" -> "kodachrome k64 violet colour slide 反转 紫光 棱镜 柯达"
                "lab_tri_x_r" -> "kodak trix 反转 银盐 柯达"
                "lab_print_2302" -> "kodak d-97 d97 银盐 黑白 印片 柯达 显影"
                "lab_lumen_40" -> "ultra endura lumen paper base white ra-4 ra4 相纸 白场 纸基 亮部"
                "lab_carbon_print" -> "retention silver 留银 印片"
                else -> ""
            }
            else -> ""
        },
        if (mono) "黑白 monochrome bw" else "彩色 color colour",
        when {
            mono || paper -> ""
            balance == "daylight" -> "daylight 日光型 白天"
            balance == "tungsten" -> "tungsten 钨光型 钨丝灯 灯光型"
            else -> ""
        },
        when {
            paper -> "相纸 paper"
            positive -> "正片 反转片 reversal positive slide"
            else -> "负片 negative"
        },
    )

    fun matches(tokens: List<String>) = tokens.all { token ->
        token.isNotEmpty() && fields.any { token in it }
    }

    companion object {
        private val spaces = Regex("\\s+")
        private fun compact(text: String) =
            Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

        fun tokens(query: String): List<String> {
            if (query.isBlank()) return emptyList()
            val words = spaces.split(Normalizer.normalize(query, Normalizer.Form.NFKC).trim())
                .map(::compact).filter { it.isNotEmpty() }
            // Blank means "show everything"; punctuation alone is not a successful search.
            return words.ifEmpty { listOf("") }
        }
    }
}
