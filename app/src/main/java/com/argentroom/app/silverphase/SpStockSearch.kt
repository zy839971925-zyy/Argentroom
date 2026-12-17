/* Argentroom phone editor: small, local material search. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import java.text.Normalizer
import java.util.Locale

/** Build once per catalogue. Do not change the canonical stock IDs or the displayed names. */
internal class SpStockSearch(
    id: String, name: String, speed: String?, paper: Boolean, positive: Boolean, mono: Boolean,
    balance: String? = null, printFilm: Boolean = false, motion: Boolean = false,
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
        if (!paper || printFilm) "胶片 胶卷 film" else "",
        if (motion || id == "kodak_double_x_5222") "电影 cinema motion picture" else "",
        if (mono) "黑白 monochrome bw" else "彩色 color colour",
        when {
            mono || paper -> ""
            balance == "daylight" -> "daylight 日光型 白天"
            balance == "tungsten" -> "tungsten 钨光型 钨丝灯 灯光型"
            else -> ""
        },
        when {
            printFilm -> "电影正片 印片 print film printfilm"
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
        private val runs = Regex("[\u3400-\u9fff]+|[^\u3400-\u9fff]+")
        private fun compact(text: String) =
            Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

        // Split only complete catalogue phrases. Never fall back to one-letter matches:
        // 黑白胶片 is two terms; 富士正色 must not turn into a generic hit on 正片 + 彩色.
        private val phrases = (
            "柯达 富士 伊尔福 实验室 实验 试验 航空 透明 银盐 全色 正色 蓝调 留银 暖调 电影 " +
                "显影 石英 高光 紫光 棱镜 印片 白场 纸基 亮部 黑白 彩色 日光型 日光 白天 " +
                "钨光型 钨光 钨丝灯 灯光型 灯光 相纸 正片 反转片 反转 负片 胶片 胶卷 徕卡 仿色 预设"
            ).split(' ').sortedByDescending { it.length }.groupBy { it.first() }

        private fun appendRun(run: String, terms: MutableList<String>) {
            val start = terms.size
            var position = 0
            while (position < run.length) {
                val word = phrases[run[position]]?.firstOrNull { run.startsWith(it, position) }
                if (word == null) {
                    while (terms.size > start) terms.removeAt(terms.lastIndex)
                    terms.add(run)
                    return
                }
                terms.add(word)
                position += word.length
            }
        }

        fun tokens(query: String): List<String> {
            if (query.isBlank()) return emptyList()
            val terms = mutableListOf<String>()
            for (word in spaces.split(Normalizer.normalize(query, Normalizer.Form.NFKC).trim())) {
                // Keep model, EI and process codes together, including 500T, EI1600 and D-96.
                for (part in runs.findAll(compact(word))) appendRun(part.value, terms)
            }
            // Blank means "show everything"; punctuation alone is not a successful search.
            return terms.distinct().ifEmpty { listOf("") }
        }
    }
}
