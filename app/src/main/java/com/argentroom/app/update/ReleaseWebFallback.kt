/* Argentroom — bounded parsing of canonical GitHub web release metadata. GPL-3.0-only. */
package com.argentroom.app.update

import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

internal object ReleaseWebFallback {
    private const val ATOM = "http://www.w3.org/2005/Atom"
    private val sha = Regex("""sha256:([0-9a-f]{64})(?![0-9a-f])""")
    private val rows = Regex("""<li\b[^>]*>(.*?)</li>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val href = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    /**
     * The feed is only supplemental for an already validated /releases/latest stable tag.
     * A feed entry cannot select a new release or authorize an APK. No DTD, external entities,
     * remote images, clickable links or HTML execution.
     */
    fun atomNotes(xml: String, tag: String): String? {
        if (!AppUpdater.validTag(tag) || xml.length > AppUpdater.MAX_RESPONSE_BYTES ||
            xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) return null
        return runCatching {
            val doc = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
            }.newDocumentBuilder().apply {
                setEntityResolver { _, _ -> throw SAXException("External entity forbidden") }
            }.parse(InputSource(StringReader(xml)))
            if (doc.documentElement.namespaceURI != ATOM || doc.documentElement.localName != "feed") return null
            val expected = AppUpdater.releasePageUrl(tag)
            val entries = doc.documentElement.getElementsByTagNameNS(ATOM, "entry")
            val matches = (0 until entries.length).mapNotNull { entries.item(it) as? Element }.filter { entry ->
                val links = entry.getElementsByTagNameNS(ATOM, "link")
                (0 until links.length).any { i ->
                    val link = links.item(i) as? Element
                    link != null && link.parentNode == entry && link.getAttribute("rel") == "alternate" &&
                        link.getAttribute("href") == expected
                }
            }
            val entry = matches.singleOrNull() ?: return null
            val content = entry.getElementsByTagNameNS(ATOM, "content")
            if (content.length != 1) return null
            val value = content.item(0) as? Element ?: return null
            if (value.parentNode != entry || value.hasAttribute("src")) return null
            when (value.getAttribute("type")) {
                "html" -> AppUpdater.cleanNotes(htmlAsMarkdown(value.textContent))
                "text", "" -> AppUpdater.cleanNotes(value.textContent)
                else -> null
            }
        }.getOrNull()
    }

    /** GitHub's own asset fragment exposes a SHA-256 in the row with the exact APK link.
     * This is a best-effort metadata fallback, not an alternative signature authority.
     * Markup changes, duplicate matches or absent digest fail closed. */
    fun assetDigest(html: String, tag: String): String? {
        if (!AppUpdater.validTag(tag) || html.length > AppUpdater.MAX_RESPONSE_BYTES) return null
        val url = AppUpdater.apkDownloadUrl(tag)
        val path = java.net.URI(url).rawPath
        val matches = rows.findAll(html).filter { row ->
            href.findAll(row.value).any { m -> m.groupValues[1] == path || m.groupValues[1] == url }
        }.toList()
        val row = matches.singleOrNull() ?: return null
        val exactLinks = href.findAll(row.value).count { m -> m.groupValues[1] == path || m.groupValues[1] == url }
        if (exactLinks != 1) return null
        return sha.findAll(row.value).map { it.groupValues[1] }.distinct().singleOrNull()
    }

    private fun htmlAsMarkdown(html: String): String {
        val bounded = html.take(AppUpdater.MAX_RESPONSE_BYTES)
        return decodeEntities(bounded
            .replace(Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("""<(script|style|template)\b[^>]*>.*?</\1\s*>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""<h([1-6])\b[^>]*>""", RegexOption.IGNORE_CASE)) {
                "\n" + "#".repeat(it.groupValues[1].toInt()) + " "
            }
            .replace(Regex("""<li\b[^>]*>""", RegexOption.IGNORE_CASE), "\n- ")
            .replace(Regex("""<\/?(?:strong|b)\b[^>]*>""", RegexOption.IGNORE_CASE), "**")
            .replace(Regex("""<\/?code\b[^>]*>""", RegexOption.IGNORE_CASE), "`")
            .replace(Regex("""<(?:br\b[^>]*|/(?:h[1-6]|li|p|div|ul|ol|tr|pre)\s*)>""",
                RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]{1,2048}>"""), "")
        ).lines().map(String::trimEnd).joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun decodeEntities(text: String): String =
        Regex("""&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|amp|lt|gt|quot|apos|nbsp);""").replace(text) { match ->
            val token = match.groupValues[1]
            when (token) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
                else -> {
                    val cp = if (token.startsWith("#x")) token.substring(2).toIntOrNull(16)
                        else token.substring(1).toIntOrNull()
                    if (cp != null && Character.isValidCodePoint(cp) && cp !in 0xd800..0xdfff)
                        String(Character.toChars(cp)) else ""
                }
            }
        }
}
