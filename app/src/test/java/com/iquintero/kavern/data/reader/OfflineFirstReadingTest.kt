package com.iquintero.kavern.data.reader

import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.network.networkStatus
import com.iquintero.kavern.data.local.db.entity.CachedPageEntity
import com.iquintero.kavern.data.mapper.toEntity
import com.iquintero.kavern.data.repository.ProgressUploadResult
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderPageResult
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTocItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * The rules the reader follows with a server that may not be there. They are the same for every kind of server, so they are
 * fixed once here, against a server that answers as the test says, instead of once per kind of server.
 */
class OfflineFirstReadingTest {
    private val scope = CoroutineScope(Job())
    private val network = MutableStateFlow(networkStatus())
    private val reachability = ServerReachability(clock = { 1_000_000L }, scope = scope)
    private val connectivity = ServerConnectivity(network, reachability)
    private val dao = FakeReaderDao()
    private val server = FakeServer()
    private val downloads = FakeDownloads()
    private val scheduler = FakeScheduler()
    private var preferOffline = false
    private var activeSession = true
    private val reading =
        OfflineFirstReading(
            server,
            downloads,
            dao,
            connectivity,
            scheduler,
            preferOfflinePages = { preferOffline },
            isActiveSession = { activeSession },
            now = { 5_000L },
        )

    @After
    fun cleanUp() = scope.cancel()

    private suspend inline fun <reified T : Throwable> failsWith(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw e
        }
        fail("expected ${T::class.simpleName}")
    }

    private fun confirmed() = reachability.markReachable()

    private fun offline() {
        network.value = networkStatus(offlineMode = true)
    }

    private fun progress(
        chapter: Int = 1,
        page: Int = 3,
        at: Long = 100,
    ) = ReaderProgress(chapter, page, null, 7, 8, 9, at)

    private class FakeServer : ReaderServer {
        var calls = 0
        var hang = false
        var failure: Exception? = null
        var html = "from the server"
        var remote: ReaderProgress? = null
        var sendResult = ProgressUploadResult.Sent
        val sent = mutableListOf<ReaderProgress>()
        var info: ReaderBookInfo? = ReaderBookInfo(pages = 10, title = "server title")
        var toc = listOf(ReaderTocItem("One", 0))
        var nav: ReaderChapterNav? = ReaderChapterNav(1, 2, 3)

        private suspend fun <T> answer(value: () -> T): T {
            calls++
            if (hang) delay(60_000)
            failure?.let { throw it }
            return value()
        }

        override suspend fun page(
            chapterId: Int,
            page: Int,
        ) = answer { html }

        override suspend fun progress(chapterId: Int) = answer { remote }

        override suspend fun send(progress: ReaderProgress) =
            answer {
                sent += progress
                sendResult
            }

        override suspend fun bookInfo(chapterId: Int) = answer { info }

        override suspend fun contents(chapterId: Int) = answer { toc }

        override suspend fun neighbour(
            seriesId: Int,
            volumeId: Int,
            chapterId: Int,
            step: Int,
        ) = answer { nav }

        override suspend fun continuePoint(seriesId: Int) = answer { nav }
    }

    private class FakeDownloads : ReaderDownloads {
        var page: ReaderPageResult? = null
        var info: ReaderBookInfo? = null

        override suspend fun page(
            chapterId: Int,
            page: Int,
        ) = this.page

        override suspend fun bookInfo(chapterId: Int) = info
    }

    private class FakeScheduler : ProgressSyncScheduler {
        var soon = 0
        var afterFailure = 0

        override fun soon() {
            soon++
        }

        override fun afterFailure() {
            afterFailure++
        }
    }

    // --- pages -----------------------------------------------------------------------------------------------------------

    @Test
    fun `without a server a page comes from the download, else from the page read before, else it is missing`() =
        runTest {
            offline()
            downloads.page = ReaderPageResult("downloaded", true)
            assertEquals("downloaded", reading.pageResult(1, 0).html)
            downloads.page = null
            dao.upsertPage(CachedPageEntity(1, 0, "cached", 1))
            assertEquals(ReaderPageResult("cached", false), reading.pageResult(1, 0))
            failsWith<PageNotDownloadedException> { reading.pageResult(1, 1) }
            assertEquals(0, server.calls)
        }

    @Test
    fun `a downloaded page is used at once while the server has not been heard from`() =
        runTest {
            downloads.page = ReaderPageResult("downloaded", true)
            assertEquals("downloaded", reading.pageResult(1, 0).html)
            assertEquals(0, server.calls)
        }

    @Test
    fun `a downloaded page is used at once when the reader prefers them, even from a server that answers`() =
        runTest {
            confirmed()
            preferOffline = true
            downloads.page = ReaderPageResult("downloaded", true)
            assertEquals("downloaded", reading.pageResult(1, 0).html)
            assertEquals(0, server.calls)
        }

    @Test
    fun `a server that answers gives the page, which is kept for reading without it`() =
        runTest {
            confirmed()
            assertEquals(ReaderPageResult("from the server", false), reading.pageResult(1, 4))
            assertEquals("from the server", dao.getPage(1, 4)?.html)
            assertEquals(5_000L, dao.getPage(1, 4)?.updatedAt)
        }

    @Test
    fun `a server that fails falls back to the download, then to the page read before, then fails`() =
        runTest {
            confirmed()
            server.failure = IOException("down")
            downloads.page = ReaderPageResult("downloaded", true)
            assertEquals("downloaded", reading.pageResult(1, 0).html)
            downloads.page = null
            dao.upsertPage(CachedPageEntity(1, 0, "cached", 1))
            assertEquals("cached", reading.pageResult(1, 0).html)
            failsWith<IOException> { reading.pageResult(1, 9) }
        }

    @Test
    fun `a server that fails with something else than the network falls back the same way`() =
        runTest {
            confirmed()
            server.failure = IllegalStateException("bad answer")
            dao.upsertPage(CachedPageEntity(1, 0, "cached", 1))
            assertEquals("cached", reading.pageResult(1, 0).html)
        }

    @Test
    fun `when the reader prefers downloads a failing server does not replace a download that is missing with nothing`() =
        runTest {
            confirmed()
            preferOffline = true
            server.failure = IOException("down")
            dao.upsertPage(CachedPageEntity(1, 0, "cached", 1))
            assertEquals("cached", reading.pageResult(1, 0).html)
        }

    @Test
    fun `a server that has not been heard from and does not answer is given up on after a short wait`() =
        runTest {
            server.hang = true
            dao.upsertPage(CachedPageEntity(1, 0, "cached", 1))
            assertEquals("cached", reading.pageResult(1, 0).html)
            assertEquals(ServerConnectivity.UNCONFIRMED_WAIT_MS, currentTime)
        }

    @Test
    fun `a server that has not been heard from and does not answer, with nothing on the device, is an error not a hang`() =
        runTest {
            server.hang = true
            failsWith<IOException> { reading.pageResult(1, 0) }
        }

    // --- progress --------------------------------------------------------------------------------------------------------

    @Test
    fun `without a server the position is the one on the device`() =
        runTest {
            offline()
            dao.upsertLocalProgress(progress().toEntity())
            assertEquals(progress(), reading.progress(1))
            assertEquals(0, server.calls)
        }

    @Test
    fun `a server's newer position wins, and is kept on the device to open the book without it`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress(page = 3, at = 100).toEntity())
            server.remote = progress(page = 8, at = 200)
            assertEquals(8, reading.progress(1)?.page)
            assertEquals(8, dao.getLocalProgress(1)?.page)
            assertTrue(server.sent.isEmpty())
        }

    @Test
    fun `a position only on the device, or newer there, is the one used and is sent on`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress(page = 9, at = 300).toEntity())
            server.remote = progress(page = 2, at = 200)
            assertEquals(9, reading.progress(1)?.page)
            assertEquals(listOf(9), server.sent.map { it.page })
            server.sent.clear()
            dao.progress.clear()
            server.remote = null
            assertNull(reading.progress(1))
        }

    @Test
    fun `a server that does not answer leaves the position on the device`() =
        runTest {
            server.hang = true
            dao.upsertLocalProgress(progress().toEntity())
            assertEquals(3, reading.progress(1)?.page)
            assertEquals(ServerConnectivity.UNCONFIRMED_WAIT_MS, currentTime)
        }

    @Test
    fun `a book with no position anywhere has none`() =
        runTest {
            confirmed()
            assertNull(reading.progress(1))
        }

    // --- saving ----------------------------------------------------------------------------------------------------------

    @Test
    fun `without a server a position is kept and a send scheduled`() =
        runTest {
            offline()
            assertNull(reading.setProgress(progress(at = 0)))
            assertEquals(5_000L, dao.getLocalProgress(1)?.lastModifiedUtc)
            assertEquals(1, scheduler.soon)
            assertEquals(0, server.calls)
        }

    @Test
    fun `a position the server took is not kept`() =
        runTest {
            confirmed()
            assertEquals(ProgressUploadResult.Sent, reading.setProgress(progress()))
            assertNull(dao.getLocalProgress(1))
            assertEquals(0, scheduler.afterFailure)
        }

    @Test
    fun `a newer position stored while sending is kept`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress(page = 20, at = 900).toEntity())
            reading.setProgress(progress(page = 3, at = 100))
            assertEquals(20, dao.getLocalProgress(1)?.page)
        }

    @Test
    fun `a position the server could not take now is kept and tried again`() =
        runTest {
            confirmed()
            server.sendResult = ProgressUploadResult.RetryableFailure
            assertEquals(ProgressUploadResult.RetryableFailure, reading.setProgress(progress()))
            assertEquals(3, dao.getLocalProgress(1)?.page)
            assertEquals(1, scheduler.afterFailure)
        }

    @Test
    fun `a send the server never answers is kept to be tried again`() =
        runTest {
            server.hang = true
            assertEquals(ProgressUploadResult.RetryableFailure, reading.setProgress(progress()))
            assertEquals(3, dao.getLocalProgress(1)?.page)
            assertEquals(1, scheduler.afterFailure)
        }

    @Test
    fun `a send that fails on the network is kept, one that breaks is kept without a retry being asked`() =
        runTest {
            confirmed()
            server.failure = IOException("down")
            assertEquals(ProgressUploadResult.RetryableFailure, reading.setProgress(progress()))
            server.failure = IllegalStateException("broken")
            assertEquals(ProgressUploadResult.Rejected, reading.setProgress(progress(chapter = 2)))
            assertEquals(1, scheduler.afterFailure)
        }

    @Test
    fun `saving locally keeps the position and schedules a send without asking the server`() =
        runTest {
            reading.saveProgressLocally(progress(at = 0))
            assertEquals(5_000L, dao.getLocalProgress(1)?.lastModifiedUtc)
            assertEquals(1, scheduler.soon)
            assertEquals(0, server.calls)
        }

    // --- syncing ---------------------------------------------------------------------------------------------------------

    @Test
    fun `nothing is synced without a server`() =
        runTest {
            offline()
            dao.upsertLocalProgress(progress().toEntity())
            assertFalse(reading.syncLocalProgress())
            assertEquals(3, dao.getLocalProgress(1)?.page)
        }

    @Test
    fun `a position the server is behind on is sent and dropped from the device`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress(page = 6, at = 300).toEntity())
            server.remote = progress(page = 2, at = 200)
            assertTrue(reading.syncLocalProgress())
            assertEquals(listOf(6), server.sent.map { it.page })
            assertNull(dao.getLocalProgress(1))
        }

    @Test
    fun `a position the server already has, or has a newer one than, is dropped without being sent`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress(chapter = 1, page = 6, at = 300).toEntity())
            dao.upsertLocalProgress(progress(chapter = 2, page = 1, at = 100).toEntity())
            server.remote = progress(page = 6, at = 200)
            assertTrue(reading.syncLocalProgress())
            assertTrue(server.sent.isEmpty())
            assertTrue(dao.progress.isEmpty())
        }

    @Test
    fun `a failed send is kept for the next try`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress().toEntity())
            server.sendResult = ProgressUploadResult.RetryableFailure
            assertFalse(reading.syncLocalProgress())
            assertEquals(3, dao.getLocalProgress(1)?.page)
        }

    @Test
    fun `a position the server will never take is dropped rather than retried for ever`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress().toEntity())
            server.sendResult = ProgressUploadResult.Rejected
            assertTrue(reading.syncLocalProgress())
            assertNull(dao.getLocalProgress(1))
        }

    @Test
    fun `with no way to tell what the server has nothing is sent, and it is tried again`() =
        runTest {
            confirmed()
            dao.upsertLocalProgress(progress().toEntity())
            server.failure = IOException("down")
            assertFalse(reading.syncLocalProgress())
            assertTrue(server.sent.isEmpty())
            assertEquals(3, dao.getLocalProgress(1)?.page)
        }

    @Test
    fun `a server that does not answer is tried again later`() =
        runTest {
            server.hang = true
            dao.upsertLocalProgress(progress().toEntity())
            assertFalse(reading.syncLocalProgress())
            assertEquals(3, dao.getLocalProgress(1)?.page)
        }

    @Test
    fun `the sync stops when the account is no longer the one in use`() =
        runTest {
            confirmed()
            activeSession = false
            dao.upsertLocalProgress(progress().toEntity())
            assertTrue(reading.syncLocalProgress())
            assertEquals(0, server.calls)
        }

    // --- the rest --------------------------------------------------------------------------------------------------------

    @Test
    fun `what the downloads say about a book is used at once while the server has not been heard from`() =
        runTest {
            downloads.info = ReaderBookInfo(pages = 4, title = "downloaded")
            assertEquals("downloaded", reading.bookInfo(1)?.title)
            assertEquals(0, server.calls)
        }

    @Test
    fun `a confirmed server tells what the book is, and the downloads only when it does not`() =
        runTest {
            confirmed()
            downloads.info = ReaderBookInfo(pages = 4, title = "downloaded")
            assertEquals("server title", reading.bookInfo(1)?.title)
            server.info = null
            assertEquals("downloaded", reading.bookInfo(1)?.title)
            server.failure = IOException("down")
            assertEquals("downloaded", reading.bookInfo(1)?.title)
        }

    @Test
    fun `a book is described from its downloads without a server, and not at all with neither`() =
        runTest {
            offline()
            assertNull(reading.bookInfo(1))
            downloads.info = ReaderBookInfo(pages = 4)
            assertEquals(4, reading.bookInfo(1)?.pages)
        }

    @Test
    fun `the contents are asked once and kept, and nothing empty is kept`() =
        runTest {
            confirmed()
            assertEquals(listOf(ReaderTocItem("One", 0)), reading.contents(1))
            reading.contents(1)
            assertEquals(1, server.calls)
            server.toc = emptyList()
            reading.contents(2)
            reading.contents(2)
            assertEquals(3, server.calls)
        }

    @Test
    fun `there are no contents without a server`() =
        runTest {
            offline()
            assertTrue(reading.contents(1).isEmpty())
            assertEquals(0, server.calls)
        }

    @Test
    fun `the neighbours and the place to continue from are given up on after a short wait`() =
        runTest {
            server.hang = true
            assertNull(reading.neighbour(1, 2, 3, 1))
            assertNull(reading.continuePoint(1))
            assertEquals(ServerConnectivity.UNCONFIRMED_WAIT_MS * 2, currentTime)
        }

    @Test
    fun `a server that answers gives the neighbours`() =
        runTest {
            confirmed()
            assertEquals(ReaderChapterNav(1, 2, 3), reading.neighbour(1, 2, 3, -1))
            assertEquals(ReaderChapterNav(1, 2, 3), reading.continuePoint(1))
        }

    @Test
    fun `the latest position kept on the device is found for a series or for some chapters`() =
        runTest {
            dao.upsertLocalProgress(progress(chapter = 1, page = 1, at = 100).toEntity())
            dao.upsertLocalProgress(progress(chapter = 2, page = 2, at = 300).toEntity())
            dao.upsertLocalProgress(progress(chapter = 3, page = 3, at = 200).toEntity())
            assertEquals(2, reading.latestLocalProgress(7)?.chapterId)
            assertEquals(3, reading.latestLocalProgressForChapters(setOf(1, 3))?.chapterId)
            assertNull(reading.latestLocalProgressForChapters(emptySet()))
            assertNull(reading.latestLocalProgress(99))
        }
}
