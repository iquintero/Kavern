package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.data.kindle.KindleBook
import com.iquintero.kavern.data.kindle.KindleFile
import com.iquintero.kavern.data.kindle.KindleTocEntry
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap

/**
 * Kindle books (AZW3) from a Grimmory server. The server has no way of reading them page by page as it has for an EPUB, so the
 * file is fetched whole, kept, and taken apart here into what an EPUB holds. The files are then served to the reader as if the
 * server had them, which leaves the reader, the downloads and the reading position none the wiser.
 */
internal class GrimmoryKindle(
    private val client: GrimmoryClient,
    /** Where fetched books are kept, or null to keep them in memory only. */
    private val folder: File? = null,
) {
    private val books = ConcurrentHashMap<Int, KindleBook>()
    private val locks = ConcurrentHashMap<Int, Any>()

    /** The book, fetched and read when this is the first time it is asked for in this run. Throws if it cannot be read. */
    fun of(bookId: Int): KindleBook {
        books[bookId]?.let { return it }
        return synchronized(locks.getOrPut(bookId) { Any() }) { books[bookId] ?: load(bookId).also { books[bookId] = it } }
    }

    /** A file of the book as the reader asks for it, or null when the book has no such file. */
    fun file(
        bookId: Int,
        name: String,
    ): KindleFile? = of(bookId).file(name)

    private fun load(bookId: Int): KindleBook {
        val kept = folder?.resolve("$bookId.$EXTENSION") ?: return KindleBook.open(ByteBuffer.wrap(fetch(bookId)))
        if (kept.isFile) runCatching { return open(kept) }
        fetchTo(bookId, kept)
        return open(kept).also { forgetOldest(kept) }
    }

    /** Fetches the book beside where it will be kept, so that a download that stops half way is not taken for the book. */
    private fun fetchTo(
        bookId: Int,
        target: File,
    ) {
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        try {
            client.open("api/v1/books/$bookId/content").use { response -> copyBody(response.body, partial) }
            if (!partial.renameTo(target)) throw IOException("The book could not be kept")
        } finally {
            partial.delete()
        }
    }

    private fun copyBody(
        body: ResponseBody?,
        to: File,
    ) {
        val source = body ?: throw IOException("The server sent no file")
        source.byteStream().use { input -> to.outputStream().use { input.copyTo(it) } }
    }

    private fun fetch(bookId: Int): ByteArray = client.open("api/v1/books/$bookId/content").use { it.body?.bytes() ?: throw IOException("The server sent no file") }

    private fun open(file: File): KindleBook = FileChannel.open(file.toPath()).use { KindleBook.open(it.map(FileChannel.MapMode.READ_ONLY, 0, it.size())) }

    /** Books fetched only to be read are many megabytes, so only the latest few are kept. */
    private fun forgetOldest(keep: File) {
        val files = folder?.listFiles { f -> f.name.endsWith(".$EXTENSION") }.orEmpty().sortedByDescending { it.lastModified() }
        files.filter { it != keep }.drop(KEPT - 1).forEach { it.delete() }
    }

    internal companion object {
        private const val EXTENSION = "azw3"
        private const val KEPT = 4

        /** A book's contents as the nested entries of an EPUB's: each with a label, a link and the entries inside it. */
        fun contentsOf(entries: List<KindleTocEntry>): List<Json> {
            val roots = mutableListOf<MutableMap<String, Any?>>()
            val open = ArrayList<MutableMap<String, Any?>>()
            for (entry in entries) {
                val item = mutableMapOf<String, Any?>("label" to entry.title, "href" to entry.file + (entry.anchor?.let { "#$it" } ?: ""), "children" to mutableListOf<Any?>())
                while (open.size > entry.depth) open.removeAt(open.size - 1)
                @Suppress("UNCHECKED_CAST")
                val into = if (open.isEmpty()) roots as MutableList<Any?> else open.last()["children"] as MutableList<Any?>
                into += item
                open += item
            }
            return roots
        }
    }
}
