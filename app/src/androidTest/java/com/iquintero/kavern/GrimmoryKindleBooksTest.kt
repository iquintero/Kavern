package com.iquintero.kavern

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.domain.model.DownloadState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Kindle books (AZW3) from a Grimmory server that can only give the file: read, kept for offline with their styles, and removed. */
@RunWith(AndroidJUnit4::class)
class GrimmoryKindleBooksTest {
    private val book = FakeBook(1, "Kindle book", "Saga", 1, fileType = "AZW3")

    @Test
    fun anAzw3IsReadPartByPartFromTheFileTheServerGives() =
        withGrimmory(book) { grimmory, session ->
            val reader = session.readerRepository
            assertEquals(2, reader.getBookInfo(1)?.pages)
            val page = reader.getPageResult(1, 0)
            assertTrue(page.html, page.html.contains("Hello world"))
            assertEquals(listOf("Part One", "Half a word", "Part Two"), reader.getToc(1).map { it.title })
            assertEquals("the file is fetched once", 1, grimmory.paths.count { it == "GET /api/v1/books/1/content" })
            assertTrue("the server is never asked for the parts of a Kindle book", grimmory.paths.none { it.contains("/epub/") })
        }

    @Test
    fun aKeptAzw3KeepsItsStylesFontsAndImagesAndOneCopyOfThemForAllParts() =
        withGrimmory(book) { grimmory, session ->
            val books = session.grimmoryBooks(session.server as GrimmoryConfig)
            val kindle = books.book(1)!!
            val downloads = session.grimmoryDownloads()
            downloads.download(kindle, books.parts(kindle)!!)
            withTimeout(30_000) { while (downloads.states.first()[1] != DownloadState.Complete) delay(50) }

            grimmory.stall = { true }
            session.app.reachability.reset()
            val reader = session.readerRepository
            val first = reader.getPageResult(1, 0)
            val second = reader.getPageResult(1, 1)
            assertTrue(first.fromOffline && second.fromOffline)
            assertFalse("every reference points at a kept file", first.html.contains("api/v1/"))
            val sheets = first.offlineAssetPaths.filter { it.endsWith(".css") }
            assertEquals("the style sheet is kept once, for both parts", 1, sheets.size)
            assertTrue(second.html.contains(sheets.single()))
            assertTrue(first.html.contains(".jpg"))

            val css = File(Uri.parse(sheets.single()).path!!).readText()
            val names = Regex("""url\("([0-9a-f]{32}\.(?:jpg|otf))"\)""").findAll(css).map { it.groupValues[1] }.toList()
            assertEquals("the image and the font the sheet uses are named in it: $css", 2, names.size)
            val kept = first.offlineAssetPaths.map { File(Uri.parse(it).path!!).name }
            assertTrue(names.all { it in kept })

            val folder = File(Uri.parse(sheets.single()).path!!).parentFile!!
            downloads.remove(1)
            assertFalse("the assets go with the book", folder.exists() && folder.listFiles().orEmpty().isNotEmpty())
        }
}
