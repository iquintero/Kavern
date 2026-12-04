package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.domain.model.withoutOffsetWithinElement
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

/** A reading position in a book is kept in thousandths of the whole book, which is finer than the part (spine file) it is in. */
internal const val POSITION_UNITS = 1000

private val ID_TOKEN = Regex("""id\("((?:[^"\\]|\\.)*)"\)""")

/**
 * How far into a part the reader is, 0 to 1, from the anchor the reader reports for what is at the top of the screen
 * (`id("...")`, or `idx:<n>` for the n-th element of the body) and the text of the part. Where the anchor cannot be found
 * the reader is taken to be at the start of the part.
 */
internal fun fractionWithin(
    html: String?,
    anchor: String?,
): Double {
    if (html.isNullOrBlank() || anchor.isNullOrBlank()) return 0.0
    val anchor = anchor.withoutOffsetWithinElement()
    val body = Jsoup.parse(html).body()
    val target: Element? =
        when {
            anchor.startsWith("idx:") -> anchor.removePrefix("idx:").toIntOrNull()?.let { body.getAllElements().getOrNull(it + 1) }
            else ->
                ID_TOKEN
                    .matchEntire(anchor)
                    ?.groupValues
                    ?.get(1)
                    ?.replace("\\\"", "\"")
                    ?.replace("\\\\", "\\")
                    ?.let { body.getElementById(it) }
        }
    if (target == null) return 0.0
    var seen = 0L
    var before: Long? = null
    body.traverse(
        object : NodeVisitor {
            override fun head(
                node: Node,
                depth: Int,
            ) {
                if (node === target && before == null) before = seen
                if (node is TextNode) seen += node.text().trim().length
            }

            override fun tail(
                node: Node,
                depth: Int,
            ) = Unit
        },
    )
    return if (seen == 0L) 0.0 else ((before ?: 0L).toDouble() / seen).coerceIn(0.0, 1.0)
}

/**
 * How far into the whole book a place is, 0 to 1. Parts are weighed by their size, as a chapter is not a page: [sizes] says
 * how big each part is, and without it every part counts the same, for [parts] parts. Null when neither is known.
 */
internal fun shareOfBook(
    part: Int,
    within: Double,
    sizes: List<Long>?,
    parts: Int?,
): Double? {
    val total = sizes?.sum() ?: 0L
    if (sizes != null && total > 0L && part in sizes.indices) {
        return (sizes.take(part).sum() + within.coerceIn(0.0, 1.0) * sizes[part]) / total
    }
    if (parts == null || parts <= 0) return null
    return ((part + within.coerceIn(0.0, 1.0)) / parts).coerceIn(0.0, 1.0)
}
