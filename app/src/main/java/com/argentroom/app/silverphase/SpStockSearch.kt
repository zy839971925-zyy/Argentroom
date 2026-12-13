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
