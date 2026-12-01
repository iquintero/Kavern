package com.iquintero.kavern.data.grimmory

import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The books read page by page: PDFs and comics. A PDF is one file the app opens itself; a comic's pages are images the server
 * serves one at a time, whatever archive it was made from. Pages are counted from 0 here and from 1 on the server.
 */
internal class GrimmoryPaged(
    private val client: GrimmoryClient,
) {
    private val counts = ConcurrentHashMap<Int, Int>()

    /** How many pages [book] has, asked of the server once per run, or null when it cannot say. */
    fun pagesOf(book: GrimmoryBook): Int? =
        counts[book.id] ?: try {
            count(book)?.also { counts[book.id] = it }
        } catch (_: IOException) {
            null
        }

    /** The page count if it has been read already in this run, without asking the server. */
    fun known(bookId: Int): Int? = counts[bookId]

    private fun count(book: GrimmoryBook): Int? =
        when (book.format) {
            GrimmoryBook.FORMAT_PDF -> client.getObject("api/v1/pdf/${book.id}/info").int("pageCount") ?: book.pageCount
            else -> (client.getJson("api/v1/cbx/${book.id}/pages") as? List<*>)?.size
        }?.takeIf { it > 0 }

    /** Where a comic's page is, as the image loader asks for it: the first page is 0. */
    fun pageUrl(
        bookId: Int,
        page: Int,
    ): String = client.url("api/v1/media/book/$bookId/cbx/pages/${page + 1}").toString()

    /** One page of a comic, unread, for it to be kept. */
    fun page(
        bookId: Int,
        page: Int,
    ): Response = client.open("api/v1/media/book/$bookId/cbx/pages/${page + 1}")

    /** The book's own file, unread, for a PDF to be kept or opened. */
    fun file(bookId: Int): Response = client.open("api/v1/books/$bookId/content")
}
