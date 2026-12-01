package com.iquintero.kavern

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.domain.model.ReaderProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.system.measureTimeMillis

/**
 * A book that is on the device opens at once when the server is there but does not answer (a home server from another
 * network): the reader used to freeze until the server's own timeout.
 */
@RunWith(AndroidJUnit4::class)
class OfflineReadingTest {
    @Test
    fun aDownloadedBookOpensAtOnceWhileTheServerDoesNotAnswer() = opensAtOnce(preferOfflinePages = false)

    @Test
    fun aDownloadedBookOpensAtOnceWhenOfflinePagesArePreferred() = opensAtOnce(preferOfflinePages = true)

    private fun opensAtOnce(preferOfflinePages: Boolean) =
        withGrimmory(FakeBook(1, "Kept", "Saga", 1)) { grimmory, session ->
            val preferred = session.preferences.preferOfflinePagesFlow.first()
            session.preferences.setPreferOfflinePages(preferOfflinePages)
            val downloads = session.grimmoryDownloads()
            val book = session.grimmoryBooks(session.server as GrimmoryConfig).book(1)!!
            downloads.download(book, pages = 2)
            withTimeout(30_000) { while (downloads.downloadedParts(book) != 2) delay(50) }

            // From here the server takes the connection and says nothing, and has not been heard from since the app started.
            grimmory.stall = { true }
            session.app.reachability.reset()
            val reader = session.readerRepository

            val page = measureTimeMillis { assertTrue(reader.getPageResult(1, 0).fromOffline) }
            val rest =
                measureTimeMillis {
                    reader.getBookInfo(1)
                    reader.getToc(1)
                    reader.getProgress(1)
                    reader.setProgress(ReaderProgress(chapterId = 1, page = 1, seriesId = 1), totalPages = 2)
                }

            session.preferences.setPreferOfflinePages(preferred)
            assertTrue("the page took ${page}ms", page < PAGE_MS)
            assertTrue("what else opening a book asks took ${rest}ms", rest < REST_MS)
        }

    private companion object {
        const val PAGE_MS = 2_000
        const val REST_MS = 15_000
    }
}
