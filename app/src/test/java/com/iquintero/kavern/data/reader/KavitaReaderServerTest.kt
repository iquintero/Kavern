package com.iquintero.kavern.data.reader

import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.repository.LocalHttpServer
import com.iquintero.kavern.data.repository.ProgressUploadResult
import com.iquintero.kavern.data.repository.Seen
import com.iquintero.kavern.domain.model.ReaderProgress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** What the reader asks of a Kavita server and what it makes of the answers, against a real HTTP server. */
class KavitaReaderServerTest {
    private val servers = mutableListOf<LocalHttpServer>()

    @After
    fun cleanUp() = servers.forEach { it.close() }

    private fun kavita(answer: (Seen) -> Pair<Int, String>): Pair<LocalHttpServer, ReaderServer> {
        val http = LocalHttpServer(answer).also { servers += it }
        val apis = KavitaApis(ServerReachability())
        val config = KavitaConfig(http.url, "KEY", "KEY", 1)
        return http to KavitaReaderServer { apis.createAuthenticated(config) }
    }

    @Test
    fun `a page is the text the server gives, and a refusal or an empty answer is an error`() {
        val (http, server) = kavita { 200 to "<p>hi</p>" }
        assertEquals("<p>hi</p>", runBlocking { server.page(5, 2) })
        assertEquals("/api/Book/5/book-page", http.seen.single().path)
        val (_, refusing) = kavita { 500 to "" }
        try {
            runBlocking { refusing.page(5, 2) }
            fail("a refused page is an error")
        } catch (e: Exception) {
            assertTrue(e.message, "HTTP 500" in e.message.orEmpty())
        }
    }

    @Test
    fun `the position the server has is returned, and none is none`() {
        val (_, server) = kavita { 200 to """{"volumeId":2,"chapterId":5,"pageNum":14,"seriesId":4,"libraryId":1,"bookScrollId":"x"}""" }
        val progress = runBlocking { server.progress(5) }
        assertEquals(14, progress?.page)
        assertEquals("x", progress?.bookScrollId)
        assertNull(runBlocking { kavita { 404 to "" }.second.progress(5) })
    }

    @Test
    fun `a position is sent and what the server made of it is said`() {
        val (http, server) = kavita { 200 to "" }
        assertEquals(ProgressUploadResult.Sent, runBlocking { server.send(ReaderProgress(5, 14, null, 4, 2, 1, 1)) })
        assertTrue(http.seen.single().body, "\"pageNum\":14" in http.seen.single().body)
        assertEquals(ProgressUploadResult.RetryableFailure, runBlocking { kavita { 503 to "" }.second.send(ReaderProgress(5, 1)) })
        assertEquals(ProgressUploadResult.Rejected, runBlocking { kavita { 400 to "" }.second.send(ReaderProgress(5, 1)) })
    }

    @Test
    fun `the next and the previous chapter are asked for apart`() {
        val (http, server) = kavita { 200 to "9" }
        assertEquals(9, runBlocking { server.neighbour(1, 2, 3, 1) }?.chapterId)
        assertEquals(9, runBlocking { server.neighbour(1, 2, 3, -1) }?.chapterId)
        assertEquals(listOf("/api/reader/next-chapter", "/api/reader/prev-chapter"), http.seen.map { it.path })
    }

    @Test
    fun `no neighbour is given when the server has none`() {
        assertNull(runBlocking { kavita { 204 to "" }.second.neighbour(1, 2, 3, 1) })
    }

    @Test
    fun `the contents are flattened in reading order with their depth`() {
        val (_, server) =
            kavita {
                200 to
                    """[{"title":"One","part":"#a","page":0,"children":[{"title":"A","part":null,"page":1,"children":null}]},""" +
                    """{"title":" ","part":null,"page":2,"children":[{"title":"B","part":null,"page":3,"children":null}]}]"""
            }
        val contents = runBlocking { server.contents(5) }
        assertEquals(listOf("One" to 0, "A" to 1, "B" to 0), contents.map { it.title to it.depth })
        assertEquals("a", contents.first().anchor)
    }

    @Test
    fun `where to continue is the chapter the server names`() {
        val (_, server) = kavita { 200 to """{"id":8,"volumeId":3,"pagesRead":12}""" }
        val nav = runBlocking { server.continuePoint(4) }
        assertEquals(8, nav?.chapterId)
        assertEquals(3, nav?.volumeId)
        assertEquals(12, nav?.pagesRead)
    }
}
