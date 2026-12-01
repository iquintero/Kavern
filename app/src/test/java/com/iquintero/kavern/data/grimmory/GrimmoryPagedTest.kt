package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.storage.GrimmoryAccount
import okhttp3.HttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PDFs and comics, which are read page by page, against answers shaped like the real server's. */
class GrimmoryPagedTest {
    private val origin =
        HttpUrl
            .Builder()
            .scheme("https")
            .host("books.test")
            .build()

    private val books =
        """[{"id":1,"title":"Comic","primaryFileType":"CBX","readProgress":50.0},""" +
            """{"id":2,"title":"Paper","primaryFileType":"PDF","readProgress":0.0,"pageCount":99},""" +
            """{"id":3,"title":"Novel","primaryFileType":"EPUB","readProgress":0.0}]"""

    private class Place(
        var progress: String = "{}",
    )

    private fun serverWith(
        place: Place = Place(),
        pdfInfo: String = """{"pageCount":6,"outline":[]}""",
        extra: (Request) -> Triple<Int, String, Map<String, String>>? = { null },
    ): Pair<GrimmoryServer, FakeServer> {
        val fake =
            FakeServer { request ->
                val path = request.url.encodedPath
                extra(request) ?: when {
                    path.endsWith("/login") -> Triple(200, """{"accessToken":"t"}""", emptyMap())
                    path == "/api/v1/app/books" -> Triple(200, """{"content":$books,"hasNext":false}""", emptyMap())
                    path == "/api/v1/cbx/1/pages" -> Triple(200, "[1,2,3,4,5,6]", emptyMap())
                    path == "/api/v1/pdf/2/info" -> Triple(200, pdfInfo, emptyMap())
                    path.endsWith("/progress") && request.method == "GET" -> Triple(200, place.progress, emptyMap())
                    path.matches(Regex("/api/v1/app/books/\\d+")) -> Triple(200, """{"files":[{"id":70}]}""", emptyMap())
                    else -> Triple(200, "{}", emptyMap())
                }
            }
        val account = GrimmoryAccount("reader", "x")
        return GrimmoryServer(GrimmoryClient(fake.client, fake.client, origin, account), account) to fake
    }

    private fun GrimmoryServer.book(id: Int) = catalog.book(id)!!

    @Test
    fun `which formats are read page by page`() {
        val (server, _) = serverWith()
        assertTrue(server.book(1).isPaged)
        assertTrue(server.book(2).isPaged)
        assertFalse(server.book(3).isPaged)
        assertTrue(server.book(3).isReadable)
        assertFalse(GrimmoryBook.from(mapOf("id" to 4, "primaryFileType" to "FB2"))!!.isReadable)
    }

    @Test
    fun `a comic has as many pages as the server lists, and a PDF as many as it says`() {
        val (server, fake) = serverWith()
        assertEquals(6, server.reading.parts(server.book(1)))
        assertEquals(6, server.reading.parts(server.book(2)))
        server.reading.parts(server.book(1))
        assertEquals("the count is asked once", 1, fake.requests.count { it.url.encodedPath == "/api/v1/cbx/1/pages" })
        assertNull("a format the app cannot read has no parts", server.reading.parts(GrimmoryBook.from(mapOf("id" to 4, "primaryFileType" to "FB2"))!!))
    }

    @Test
    fun `a PDF the server cannot count falls back on the pages the library knows`() {
        val (server, _) = serverWith(pdfInfo = "{}")
        assertEquals(99, server.reading.parts(server.book(2)))
    }

    @Test
    fun `a book the server cannot read has no page count`() {
        val (server, _) = serverWith(extra = { if (it.url.encodedPath.startsWith("/api/v1/cbx")) Triple(500, "", emptyMap()) else null })
        assertNull(server.reading.parts(server.book(1)))
    }

    @Test
    fun `a comic page is asked for from 1 while the reader counts from 0`() {
        val (server, _) = serverWith()
        assertEquals("https://books.test/api/v1/media/book/1/cbx/pages/1", server.paged.pageUrl(1, 0))
        assertEquals("https://books.test/api/v1/media/book/1/cbx/pages/6", server.paged.pageUrl(1, 5))
    }

    @Test
    fun `only the pages of a comic are handed to the image loader`() {
        assertTrue(GrimmoryInterceptor.servesToViews("GET", "/api/v1/media/book/1/cbx/pages/3"))
        assertFalse(GrimmoryInterceptor.servesToViews("GET", "/api/v1/media/book/1/cbx/pages/x"))
        assertFalse(GrimmoryInterceptor.servesToViews("GET", "/api/v1/media/book/1/cbx/pages/3/../4"))
        assertFalse(GrimmoryInterceptor.servesToViews("GET", "/api/v1/cbx/1/pages"))
        assertFalse(GrimmoryInterceptor.servesToViews("GET", "/api/v1/books/2/content"))
    }

    @Test
    fun `the place of a comic is the page the server holds, counted from 1`() {
        val (server, _) =
            serverWith(Place("""{"readProgress":50.0,"cbxProgress":{"page":3,"percentage":50.0,"updatedAt":"2026-12-01T00:55:07Z"}}"""))
        val place = server.reading.place(1)!!
        assertEquals(2, place.page)
        assertTrue(place.updatedAtMs > 0)
    }

    @Test
    fun `the place of a PDF is read from its own progress`() {
        val (server, _) = serverWith(Place("""{"pdfProgress":{"page":4,"percentage":66.7}}"""))
        assertEquals(3, server.reading.place(2)!!.page)
    }

    @Test
    fun `progress saved elsewhere as a share of the book becomes a page`() {
        val (server, _) = serverWith(Place("""{"readProgress":50.0}"""))
        assertEquals(2, server.reading.place(1)!!.page)
    }

    @Test
    fun `a book that was never read has no place`() {
        val (server, _) = serverWith()
        assertNull(server.reading.place(1))
    }

    @Test
    fun `saving a page sends it counted from 1 with how far into the book it is`() {
        val (server, fake) = serverWith()
        server.reading.save(1, 2, null)
        val put = fake.requests.last { it.method == "PUT" }
        val body = okio.Buffer().also { put.body!!.writeTo(it) }.readUtf8()
        assertEquals("/api/v1/app/books/1/progress", put.url.encodedPath)
        assertTrue(body, body.contains("\"positionData\":\"3\""))
        assertTrue(body, body.contains("\"progressPercent\":50.0"))
        assertTrue(body, body.contains("\"bookFileId\":70"))
    }

    @Test
    fun `the last page is the whole book`() {
        val (server, fake) = serverWith()
        server.reading.save(2, 5, null)
        val body =
            okio
                .Buffer()
                .also {
                    fake.requests
                        .last { it.method == "PUT" }
                        .body!!
                        .writeTo(it)
                }.readUtf8()
        assertTrue(body, body.contains("\"progressPercent\":100.0"))
        assertTrue(body, body.contains("\"positionData\":\"6\""))
    }
}
