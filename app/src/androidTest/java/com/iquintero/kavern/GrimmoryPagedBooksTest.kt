package com.iquintero.kavern

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.ui.grimmory.GrimmoryBookScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** PDFs and comics from a Grimmory server: they open, report their pages, and keep the place the reader reaches. */
@RunWith(AndroidJUnit4::class)
class GrimmoryPagedBooksTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun label(id: Int) = context.getString(id)

    private fun waitForText(text: String) = compose.waitUntil(timeoutMillis = 30_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private val comic = FakeBook(1, "Page Turner", "Saga", 1, fileType = "CBX", pages = 5)
    private val pdf = FakeBook(2, "Paper", "Saga", 2, fileType = "PDF", pages = 4)

    @Test
    fun aComicReportsItsPagesAndHandsOutEachPageFromTheServer() =
        withGrimmory(comic) { grimmory, session ->
            val reader = session.readerRepository
            assertEquals(5, reader.getBookInfo(1)?.pages)
            val first = reader.getImageResult(1, 0)
            val last = reader.getImageResult(1, 4)
            assertFalse(first.fromOffline)
            assertTrue(first.url, first.url.endsWith("/api/v1/media/book/1/cbx/pages/1"))
            assertTrue(last.url, last.url.endsWith("/api/v1/media/book/1/cbx/pages/5"))
            assertTrue("a comic has no table of contents to ask the EPUB endpoints for", reader.getToc(1).isEmpty())
            assertTrue(grimmory.paths.none { it.contains("/epub/") })
        }

    @Test
    fun aPdfIsFetchedOnceAndOpens() =
        withGrimmory(pdf) { grimmory, session ->
            val reader = session.readerRepository
            assertEquals(4, reader.getBookInfo(2)?.pages)
            val file = reader.getPdfFile(2)
            assertNotNull(file)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { assertEquals(4, it.pageCount) }
            }
            reader.getPdfFile(2)
            assertEquals("the file is kept after the first time", 1, grimmory.paths.count { it == "GET /api/v1/books/2/content" })
            assertTrue(grimmory.paths.none { it.contains("/epub/") })
        }

    @Test
    fun theServerIsToldTheCurrentPageCountedFromOneAndHowFarThatIs() =
        withGrimmory(comic, pdf) { grimmory, session ->
            val reader = session.readerRepository
            reader.setProgress(ReaderProgress(chapterId = 1, page = 2, seriesId = 1), totalPages = 5)
            reader.setProgress(ReaderProgress(chapterId = 2, page = 3, seriesId = 2), totalPages = 4)
            // The sending is waited for by the reader's own scope, so the fake server is asked until both have arrived.
            runBlocking {
                val deadline = System.currentTimeMillis() + 15_000
                while (grimmory.sent.size < 2 && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(50)
            }
            val byPath = grimmory.sent.toMap()
            val comicBody = byPath["/api/v1/app/books/1/progress"].orEmpty()
            val pdfBody = byPath["/api/v1/app/books/2/progress"].orEmpty()
            assertTrue(comicBody, comicBody.contains("\"positionData\":\"3\"") && comicBody.contains("\"progressPercent\":60.0"))
            assertTrue(pdfBody, pdfBody.contains("\"positionData\":\"4\"") && pdfBody.contains("\"progressPercent\":100.0"))
        }

    @Test
    fun aBookWithNoSavedPlaceHasNoProgress() = withGrimmory(comic) { _, session -> assertNull(session.readerRepository.getProgress(1)) }

    private fun showBook(
        id: Int,
        session: com.iquintero.kavern.core.di.SessionContainer,
    ) {
        val books = session.grimmoryBooks(session.server as GrimmoryConfig)
        compose.setContent {
            TestTheme(darkTheme = false, session = session) {
                GrimmoryBookScreen(bookId = id, books = books, downloads = session.grimmoryDownloads(), onOpenReader = { _, _ -> }, onOpenBook = {}, onBack = {})
            }
        }
    }

    private fun unsupportedNotice() = label(R.string.grimmory_unsupported_format).substringBefore("%")

    @Test
    fun theBookPageOffersToReadAComic() =
        withGrimmory(comic) { _, session ->
            showBook(1, session)
            waitForText(label(R.string.series_detail_start_reading))
            compose.onNodeWithText(label(R.string.series_detail_start_reading)).assertIsEnabled()
            assertEquals(0, compose.onAllNodesWithText(unsupportedNotice(), substring = true).fetchSemanticsNodes().size)
        }

    @Test
    fun theBookPageOffersToReadAPdf() =
        withGrimmory(pdf) { _, session ->
            showBook(2, session)
            waitForText(label(R.string.series_detail_start_reading))
            compose.onNodeWithText(label(R.string.series_detail_start_reading)).assertIsEnabled()
            assertEquals(0, compose.onAllNodesWithText(unsupportedNotice(), substring = true).fetchSemanticsNodes().size)
        }

    @Test
    fun theBookPageStillSaysWhenItCannotOpenTheFile() =
        withGrimmory(FakeBook(3, "Kindle only", "Saga", 3, fileType = "AZW3")) { _, session ->
            showBook(3, session)
            waitForText(unsupportedNotice())
            compose.onNodeWithText(label(R.string.series_detail_start_reading)).assertIsNotEnabled()
        }

    private suspend fun waitUntilKept(
        session: com.iquintero.kavern.core.di.SessionContainer,
        book: com.iquintero.kavern.data.grimmory.GrimmoryBook,
        pages: Int,
    ) {
        val downloads = session.grimmoryDownloads()
        downloads.download(book, pages)
        withTimeout(30_000) { while (downloads.states.first()[book.id] != com.iquintero.kavern.domain.model.DownloadState.Complete) delay(50) }
    }

    @Test
    fun aKeptComicIsReadFromTheDeviceWhileTheServerDoesNotAnswer() =
        withGrimmory(comic) { grimmory, session ->
            val book = session.grimmoryBooks(session.server as GrimmoryConfig).book(1)!!
            waitUntilKept(session, book, pages = 5)
            assertEquals(5, (1..5).count { grimmory.paths.contains("GET /api/v1/media/book/1/cbx/pages/$it") })

            grimmory.stall = { true }
            session.app.reachability.reset()
            val reader = session.readerRepository
            val page = reader.getImageResult(1, 3)
            assertTrue("a kept page is read from the device", page.fromOffline)
            assertTrue(page.url, !page.url.startsWith("http"))
            assertTrue(reader.isPageDownloaded(1, 4))
            assertEquals(5, reader.getBookInfo(1)?.pages)
            assertEquals(5, session.grimmoryDownloads().downloadedParts(book))

            session.grimmoryDownloads().remove(1)
            assertNull(session.grimmoryDownloads().downloadedParts(book))
        }

    @Test
    fun aKeptPdfIsReadFromTheDeviceWhileTheServerDoesNotAnswer() =
        withGrimmory(pdf) { grimmory, session ->
            val book = session.grimmoryBooks(session.server as GrimmoryConfig).book(2)!!
            waitUntilKept(session, book, pages = 4)
            val fetched = grimmory.paths.count { it == "GET /api/v1/books/2/content" }
            assertEquals(1, fetched)

            grimmory.stall = { true }
            session.app.reachability.reset()
            val reader = session.readerRepository
            val file = reader.getPdfFile(2)
            assertNotNull(file)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { assertEquals(4, it.pageCount) }
            }
            assertEquals("the kept file is read, not fetched again", fetched, grimmory.paths.count { it == "GET /api/v1/books/2/content" })
            assertNotNull("the book opens offline", reader.getCachedBookInfo(2))
            assertEquals(1, session.grimmoryDownloads().downloadedParts(book).let { if (it != null) 1 else 0 })

            session.grimmoryDownloads().remove(2)
            assertNull(session.grimmoryDownloads().downloadedParts(book))
        }
}
