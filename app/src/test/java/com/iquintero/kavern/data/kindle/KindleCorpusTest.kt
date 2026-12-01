package com.iquintero.kavern.data.kindle

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.channels.FileChannel
import java.util.zip.ZipFile

/**
 * Real books, which cannot be kept in the repository: point `KAVERN_AZW3_CORPUS` at a folder of AZW3 files (and the EPUB of
 * one of them) to run these. They are skipped without it.
 */
class KindleCorpusTest {
    private val folder = System.getenv("KAVERN_AZW3_CORPUS")?.let(::File)?.takeIf { it.isDirectory }

    private fun open(file: File): KindleBook = FileChannel.open(file.toPath()).use { KindleBook.open(it.map(FileChannel.MapMode.READ_ONLY, 0, it.size())) }

    private fun azw3() = folder!!.listFiles { f -> f.name.endsWith(".azw3") }!!.sortedBy { it.name }

    @Test
    fun `every book opens with its parts, contents and no link left unresolved`() {
        assumeTrue(folder != null)
        val problems = mutableListOf<String>()
        for (file in azw3()) {
            val book =
                runCatching { open(file) }.getOrElse {
                    problems += "${file.name}: $it"
                    continue
                }
            if (book.spine.isEmpty()) problems += "${file.name}: no parts"
            if (book.toc.isEmpty()) problems += "${file.name}: no contents"
            val referenced = mutableSetOf<String>()
            for (name in book.spine) {
                val html = String(book.file(name)!!.bytes, Charsets.UTF_8)
                if (html.contains("kindle:")) problems += "${file.name}/$name: kindle: link left"
                Regex("""(?:src|href)="(r\d+\.\w+|f\d+\.\w+)"""").findAll(html).forEach { referenced += it.groupValues[1] }
            }
            referenced.forEach { if (book.file(it) == null) problems += "${file.name}: $it does not resolve" }
            book.toc.forEach { if (book.file(it.file) == null) problems += "${file.name}: contents point at missing ${it.file}" }
            for (entry in book.toc.filter { it.anchor != null }) {
                val html = String(book.file(entry.file)!!.bytes, Charsets.UTF_8)
                if (!html.contains("id=\"${entry.anchor}\"") && !html.contains("id='${entry.anchor}'")) problems += "${file.name}: no element ${entry.anchor} in ${entry.file}"
            }
            val css = book.spine.flatMap { Regex("""href="(f\d+\.css)"""").findAll(String(book.file(it)!!.bytes)).map { m -> m.groupValues[1] }.toList() }.toSet()
            css.forEach { assertFalse("${file.name}/$it", String(book.file(it)!!.bytes).contains("kindle:")) }
        }
        assertEquals(problems.joinToString("\n"), 0, problems.size)
    }

    private fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun epubWords(epub: File): List<String> =
        ZipFile(epub).use { zip ->
            val opf = zip.entries().asSequence().first { it.name.endsWith(".opf") }
            val base = opf.name.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val doc =
                Jsoup.parse(
                    zip.getInputStream(opf).readBytes().toString(Charsets.UTF_8),
                    "",
                    org.jsoup.parser.Parser
                        .xmlParser(),
                )
            val hrefs = doc.select("manifest > item").associate { it.attr("id") to it.attr("href") }
            words(
                doc.select("spine > itemref").mapNotNull { hrefs[it.attr("idref")] }.filter { it.endsWith("html") }.joinToString(" ") { href ->
                    Jsoup.parse(zip.getInputStream(zip.getEntry(base + href)).readBytes().toString(Charsets.UTF_8)).body().text()
                },
            )
        }

    @Test
    fun `the text of every book is the text of its EPUB`() {
        assumeTrue(folder != null)
        val epubs = folder!!.listFiles { f -> f.name.endsWith(".epub") }!!.associateBy { it.name.substringAfter('-') }
        assumeTrue(epubs.isNotEmpty())
        val problems = mutableListOf<String>()
        var compared = 0
        for (file in azw3()) {
            val epub = epubs[file.name.substringAfter('-').removeSuffix(".azw3") + ".epub"] ?: continue
            val book = open(file)
            val fromAzw3 = words(book.spine.joinToString(" ") { Jsoup.parse(String(book.file(it)!!.bytes, Charsets.UTF_8)).body().text() })
            val fromEpub = epubWords(epub)
            compared++
            val first = fromAzw3.indices.firstOrNull { it >= fromEpub.size || fromAzw3[it] != fromEpub[it] } ?: if (fromAzw3.size == fromEpub.size) -1 else fromAzw3.size
            if (first >= 0) {
                problems +=
                    "${file.name}: words ${fromAzw3.size} vs ${fromEpub.size}, first difference at $first: azw3 ${fromAzw3.drop(maxOf(0, first - 3)).take(8)} epub ${fromEpub.drop(
                        maxOf(
                            0,
                            first - 3,
                        ),
                    ).take(8)}"
            }
        }
        assertTrue("only $compared books had an EPUB to compare with", compared >= 1)
        assertEquals(problems.joinToString("\n"), 0, problems.size)
    }
}
