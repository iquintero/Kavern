package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.storage.GrimmoryAccount
import com.iquintero.kavern.data.repository.ProgressUploadResult
import com.iquintero.kavern.domain.model.ReaderProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the reader asks of a Grimmory server, against a client that talks to a server that exists only in the test. */
class GrimmoryReaderServerTest {
    private val calls = CoroutineScope(Job() + Dispatchers.IO)
    private val origin =
        okhttp3.HttpUrl
            .Builder()
            .scheme("https")
            .host("books.test")
            .build()

    @After
    fun cleanUp() = calls.cancel()

    private fun readerOf(books: String): GrimmoryReaderServer {
        val fake =
            FakeServer { request: Request ->
                if (request.url.encodedPath.endsWith("/login")) {
                    Triple(200, """{"accessToken":"t"}""", emptyMap())
                } else {
                    Triple(200, """{"content":$books,"hasNext":false}""", emptyMap())
                }
            }
        val client = GrimmoryClient(fake.client, fake.client, origin, GrimmoryAccount("reader", "x"))
        return GrimmoryReaderServer(GrimmoryServer(client, GrimmoryAccount("reader", "x")), calls)
    }

    @Test
    fun `a book the server does not have cannot be sent to, and that is not worth retrying`() {
        val server = readerOf("[]")
        assertEquals(ProgressUploadResult.Rejected, runBlocking { server.send(ReaderProgress(9, 2)) })
    }

    @Test
    fun `a book the server does not have has no place, no neighbour and no description`() {
        val server = readerOf("[]")
        assertNull(runBlocking { server.progress(9) })
        assertNull(runBlocking { server.neighbour(9, 9, 9, 1) })
        assertNull(runBlocking { server.bookInfo(9) })
    }

    @Test
    fun `where to continue from is the book itself`() {
        val nav = runBlocking { readerOf("[]").continuePoint(9) }
        assertEquals(9, nav.chapterId)
        assertEquals(9, nav.seriesId)
    }
}
