package com.iquintero.kavern.data.grimmory

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** The parts of an EPUB the app needs: its spine files, which are its pages, and its table of contents. */
internal class GrimmoryEpub(
    val spine: List<String>,
    /** Entries with a label, an href into the spine and children. */
    val contents: List<Json>,
    /** How big each spine file is, in the order of [spine]; empty when the server did not say. */
    val sizes: List<Long> = emptyList(),
) {
    /** The index of the spine file that [href] points into (an anchor is ignored), or -1. */
    fun pageOf(href: String): Int {
        val file = decoded(href.substringBefore('#'))
        return spine.indexOfFirst { it == file || it.endsWith("/$file") || file.endsWith("/$it") }
    }
}

/**
 * An href as the book's own files name it. Hrefs in a package are addresses, so a file called "Bane's end.htm" is written
 * "Bane%27s%20end.htm"; the paths asked of the server are built from the real name, so they have to be turned back first or
 * the percent signs would be encoded a second time. A plus sign is a plus sign here, not a space.
 */
internal fun decoded(href: String): String = runCatching { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)

/** A path of a book's files as a URL path: each part encoded once. */
internal fun encodePath(path: String): String = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

/** Reads and remembers the structure of the EPUBs on a Grimmory server. */
internal class GrimmoryEpubs(
    private val client: GrimmoryClient,
) {
    private val epubs = ConcurrentHashMap<Int, GrimmoryEpub>()

    fun of(bookId: Int): GrimmoryEpub = epubs.getOrPut(bookId) { load(bookId) }

    /** The structure of the book if it has been read already in this run, without asking the server. */
    fun known(bookId: Int): GrimmoryEpub? = epubs[bookId]

    /** The spine of [book] when it is an EPUB, else nothing to read. */
    fun spineOf(book: GrimmoryBook): List<String> = if (book.format == GrimmoryBook.FORMAT_EPUB) of(book.id).spine else emptyList()

    /** How many pages an EPUB has, or null for other formats or when the server cannot read it. */
    fun pagesOf(book: GrimmoryBook): Int? =
        try {
            spineOf(book).size.takeIf { it > 0 }
        } catch (_: IOException) {
            null
        }

    private fun load(bookId: Int): GrimmoryEpub =
        try {
            fromInfo(bookId)
        } catch (failed: GrimmoryHttpException) {
            // The server's summary of a book can fail on a file the book is allowed to have (a manifest item with a media type it
            // does not know) while the book's files are still served one by one, so the package is read here instead.
            if (failed.code !in SERVER_ERRORS) throw failed
            try {
                fromPackage(bookId)
            } catch (_: IOException) {
                throw failed
            }
        }

    /** The structure of a book read from its own package: container.xml names the OPF, whose manifest and spine give the rest. */
    private fun fromPackage(bookId: Int): GrimmoryEpub {
        val container = readXml("api/v1/epub/$bookId/file/META-INF/container.xml")
        val opfPath = decoded(container.selectFirst("rootfile")?.attr("full-path").orEmpty()).trimStart('/')
        if (opfPath.isEmpty()) throw IOException("The book names no package file")
        val base = opfPath.substringBeforeLast('/', "")
        val opf = readXml("api/v1/epub/$bookId/file/${encodePath(opfPath)}")
        val manifest =
            opf.select("manifest > item").associate { item ->
                item.attr("id") to
                    mapOf(
                        "href" to joinPath(base, item.attr("href")),
                        "mediaType" to item.attr("media-type"),
                        "properties" to item.attr("properties"),
                    )
            }
        val spine = opf.select("spine > itemref").mapNotNull { manifest[it.attr("idref")]?.get("href") }.map { decoded(it) }
        if (spine.isEmpty()) throw IOException("The book has nothing to read")
        val info = mapOf("manifest" to manifest.values.toList())
        return GrimmoryEpub(spine, readContents(bookId, info).orEmpty())
    }

    private fun readXml(path: String): Document = Jsoup.parse(client.open(path).use { it.body?.string().orEmpty() }, "", Parser.xmlParser())

    private fun fromInfo(bookId: Int): GrimmoryEpub {
        val info = client.getObject("api/v1/epub/$bookId/info")
        val root = info.str("rootPath").orEmpty().trim('/')
        val rooted = { href: String -> if (root.isEmpty() || href.startsWith("$root/")) href else "$root/$href" }
        val spine = info.objects("spine").mapNotNull { it.str("href") }.map { rooted(decoded(it)) }
        val sizeOf = info.objects("manifest").mapNotNull { item -> item.str("href")?.let { rooted(decoded(it)) to (item.num("size")?.toLong() ?: 0L) } }.toMap()
        // Grimmory's own table of contents repeats the book title for every entry, so the book's own is read.
        return GrimmoryEpub(spine, readContents(bookId, info) ?: info.obj("toc")?.objects("children").orEmpty(), spine.map { sizeOf[it] ?: 0L })
    }

    /** The EPUB's real table of contents, from its nav document (EPUB 3) or NCX (EPUB 2). */
    private fun readContents(
        bookId: Int,
        info: Json,
    ): List<Json>? {
        val manifest = info.objects("manifest")
        val nav = manifest.firstOrNull { it.str("properties")?.split(' ')?.contains("nav") == true }
        val ncx = manifest.firstOrNull { it.str("mediaType") == "application/x-dtbncx+xml" }
        val source = nav ?: ncx ?: return null
        val href = decoded(source.str("href") ?: return null)
        return try {
            val text = client.open("api/v1/epub/$bookId/file/${href.trimStart('/')}").use { it.body?.string().orEmpty() }
            val xml = Jsoup.parse(text, "", Parser.xmlParser())
            val base = href.substringBeforeLast('/', "")
            val items = if (source === nav) navItems(xml, base) else ncxItems(xml.selectFirst("navMap"), base)
            items.takeIf { it.isNotEmpty() }
        } catch (_: IOException) {
            null
        }
    }

    private fun ncxItems(
        parent: Element?,
        base: String,
    ): List<Json> =
        parent
            ?.children()
            ?.filter { it.tagName() == "navPoint" }
            ?.map { point ->
                mapOf(
                    "label" to
                        point
                            .selectFirst("navLabel > text")
                            ?.text()
                            .orEmpty()
                            .trim(),
                    "href" to joinPath(base, point.selectFirst("content")?.attr("src").orEmpty()),
                    "children" to ncxItems(point, base),
                )
            }.orEmpty()

    private fun navItems(
        xml: Document,
        base: String,
    ): List<Json> {
        val toc = xml.select("nav").firstOrNull { it.attr("epub:type") == "toc" } ?: xml.selectFirst("nav")
        return listItems(toc?.selectFirst("ol"), base)
    }

    private fun listItems(
        list: Element?,
        base: String,
    ): List<Json> =
        list
            ?.children()
            ?.filter { it.tagName() == "li" }
            ?.map { item ->
                val link = item.children().firstOrNull { it.tagName() == "a" || it.tagName() == "span" }
                mapOf(
                    "label" to link?.text().orEmpty().trim(),
                    "href" to joinPath(base, link?.attr("href").orEmpty()),
                    "children" to listItems(item.selectFirst("ol"), base),
                )
            }.orEmpty()

    private fun joinPath(
        base: String,
        path: String,
    ): String = if (path.isEmpty() || path.startsWith("/") || base.isEmpty() || path.startsWith("$base/")) path.trimStart('/') else "$base/$path"

    private companion object {
        val SERVER_ERRORS = 500..599
    }
}
