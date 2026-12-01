package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.domain.model.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesDownloadTest {
    private fun book(
        id: Int,
        type: String = "EPUB",
    ) = GrimmoryBook(id, "Book $id", emptyList(), "Saga", id.toFloat(), 1, null, null, 0f, type)

    private val books = listOf(book(1), book(2), book(3), book(4, "AZW3"))

    @Test
    fun `a series is complete only when every book is on the device`() {
        val some = SeriesDownload.of(books, mapOf(1 to DownloadState.Complete, 2 to DownloadState.Partial))
        assertEquals(SeriesDownload(books = 3, downloaded = 1, downloading = 1, unreadable = 1), some)
        assertFalse(some.complete)
        assertTrue(some.busy)
        assertTrue(some.any)
        assertTrue("books the app cannot read do not keep it from being complete", SeriesDownload.of(books, books.associate { it.id to DownloadState.Complete }).complete)
    }

    @Test
    fun `an empty series is neither complete nor holding anything`() {
        val none = SeriesDownload.of(emptyList(), emptyMap())
        assertFalse(none.complete)
        assertFalse(none.any)
    }

    @Test
    fun `only books that are not held are queued, in reading order, and books the app cannot read are left out`() {
        val states = mapOf(1 to DownloadState.Complete, 2 to DownloadState.Partial)
        assertEquals(listOf(3), SeriesDownload.toQueue(books, states, failed = emptySet()).map { it.id })
    }

    @Test
    fun `a book whose download failed is queued again`() {
        val states = mapOf(2 to DownloadState.Partial)
        assertEquals(listOf(1, 2, 3), SeriesDownload.toQueue(books, states, failed = setOf(2)).map { it.id })
    }

    @Test
    fun `PDFs and comics are downloaded with the rest of the series`() {
        val mixed = listOf(book(1), book(2, "PDF"), book(3, "CBX"), book(4, "AZW3"))
        assertEquals(listOf(1, 2, 3), SeriesDownload.toQueue(mixed, emptyMap(), failed = emptySet()).map { it.id })
        assertEquals(SeriesDownload(books = 3, downloaded = 0, downloading = 0, unreadable = 1), SeriesDownload.of(mixed, emptyMap()))
    }
}
