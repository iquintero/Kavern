package com.iquintero.kavern.data.download.strategies

import java.net.URI

/**
 * The style sheets of a book page, which a downloaded page needs to look as it does online: the sheets it links to, and the fonts
 * and images those sheets use. Finding them and rewriting the sheets is done here; fetching and keeping them is the downloader's.
 */
internal object EpubStyles {
    private val LINK = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val STYLESHEET = Regex("""\brel\s*=\s*["']?[^"'>]*\bstylesheet""", RegexOption.IGNORE_CASE)
    private val HREF = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val CSS_URL = Regex("""url\(\s*(["']?)([^"')]+)\1\s*\)""", RegexOption.IGNORE_CASE)

    /** The addresses of the style sheets a page links to, as the page writes them. */
    fun links(html: String): List<String> =
        LINK
            .findAll(html)
            .map { it.value }
            .filter { STYLESHEET.containsMatchIn(it) }
            .mapNotNull { HREF.find(it)?.groupValues?.get(1) }
            .distinct()
            .toList()

    /** What a style sheet at [sheetUrl] asks for with `url(...)`, each as the sheet writes it and as a full address. */
    fun assets(
        css: String,
        sheetUrl: String,
    ): Map<String, String> =
        CSS_URL
            .findAll(css)
            .map { it.groupValues[2].trim() }
            .filterNot { it.startsWith("data:") || it.startsWith("#") }
            .distinct()
            .mapNotNull { ref -> resolve(sheetUrl, ref)?.let { ref to it } }
            .toMap()

    /** The sheet with each `url(...)` that has a local name written as that name, so that it finds the file beside it. */
    fun rewrite(
        css: String,
        localNames: Map<String, String>,
    ): String =
        CSS_URL.replace(css) { match ->
            val ref = match.groupValues[2].trim()
            localNames[ref]?.let { "url(\"$it\")" } ?: match.value
        }

    private fun resolve(
        base: String,
        ref: String,
    ): String? =
        runCatching { URI(base).resolve(URI(ref.replace(" ", "%20"))).toString() }
            .getOrNull()
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
}
