package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.storage.GrimmoryAccount
import com.iquintero.kavern.data.kindle.KindleFixture
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Kindle books (AZW3) from a server that can only give the file: it is fetched once, taken apart, and read like an EPUB. */
class GrimmoryKindleTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val origin =
        HttpUrl
            .Builder()
            .scheme("https")
            .host("books.test")
            .build()

    private val fixture = KindleFixture.book().let { buffer -> ByteArray(buffer.remaining()).also { buffer.get(it) } }

    private val books = """[{"id":3,"title":"Kindle","primaryFileType":"AZW3","readProgress":0.0},{"id":4,"title":"Novel","primaryFileType":"EPUB","readProgress":0.0}]"""

    private fun serverWith(folder: java.io.File? = null): Pair<GrimmoryServer, FakeServer> {
        val fake =
            FakeServer { request ->
                when (request.url.encodedPath) {
                    "/api/v1/auth/login" -> Triple(200, """{"accessToken":"t"}""", emptyMap())
                    "/api/v1/app/books" -> Triple(200, """{"content":$books,"hasNext":false}""", emptyMap())
                    else -> Triple(404, "", emptyMap())
                }
            }.also { server -> server.files = { if (it.url.encodedPath == "/api/v1/books/3/content") fixture else null } }
        val account = GrimmoryAccount("reader", "x")
        return GrimmoryServer(GrimmoryClient(fake.client, fake.client, origin, account), account, null, folder) to fake
    }

    private fun GrimmoryServer.kindleBook() = catalog.book(3)!!

    private fun contentFetches(fake: FakeServer) = fake.requests.count { it.url.encodedPath == "/api/v1/books/3/content" }

    @Test
    fun `an AZW3 is a book that is read part by part and the app can open`() {
        val (server, _) = serverWith()
        val book = server.kindleBook()
        assertEquals(GrimmoryBook.FORMAT_KINDLE, book.format)
        assertTrue(book.isKindle && book.isParted && book.isReadable && !book.isPaged)
    }

    @Test
    fun `its parts are those of the file, which is fetched once`() {
        val (server, fake) = serverWith()
        assertEquals(2, server.reading.parts(server.kindleBook()))
        assertEquals(listOf("p0000.xhtml", "p0001.xhtml"), server.epubs.of(3).spine)
        server.reading.page(3, 0)
        server.reading.page(3, 1)
        assertEquals(1, contentFetches(fake))
    }

    @Test
    fun `a part is the book's own HTML with what it refers to pointing at the files of the book`() {
        val (server, _) = serverWith()
        server.reading.parts(server.kindleBook())
        val html = server.reading.page(3, 0)
        assertTrue(html, html.contains("Hello world"))
        assertTrue(html, html.contains("api/v1/epub/3/file/r1.jpg"))
        assertTrue(html, html.contains("api/v1/epub/3/file/f1.css"))
    }

    @Test
    fun `the contents are the book's own, nested, with a link to each part`() {
        val (server, _) = serverWith()
        server.reading.parts(server.kindleBook())
        val toc = server.reading.contents(3)
        assertEquals(listOf("Part One", "Half a word", "Part Two"), toc.map { it.title })
        assertEquals(listOf(0, 1, 0), toc.map { it.depth })
        assertEquals(listOf(0, 0, 1), toc.map { it.page })
        assertEquals("kp-0-0", toc[0].anchor)
    }

    @Test
    fun `the reader's requests for the book's files are answered from the book and never reach the server`() {
        val (server, fake) = serverWith()
        server.reading.parts(server.kindleBook())
        val before = fake.requests.size
        val client = OkHttpClient.Builder().addInterceptor(GrimmoryInterceptor(server)).build()
        client.newCall(Request.Builder().url("https://books.test/api/v1/epub/3/file/r1.jpg").build()).execute().use { response ->
            assertEquals(200, response.code)
            assertEquals("image/jpeg", response.header("Content-Type"))
            assertArrayEquals(KindleFixture.JPEG, response.body!!.bytes())
        }
        client.newCall(Request.Builder().url("https://books.test/api/v1/epub/3/file/f1.css").build()).execute().use { response ->
            assertEquals("text/css", response.header("Content-Type"))
            assertTrue(response.body!!.string().contains("url(r1.jpg)"))
        }
        client.newCall(Request.Builder().url("https://books.test/api/v1/epub/3/file/nothing.png").build()).execute().use { assertEquals(404, it.code) }
        assertEquals("nothing went to the server", before, fake.requests.size)
    }

    @Test
    fun `a kept copy is read again without fetching, and only the latest few are kept`() {
        val folder = temporary.newFolder()
        val (server, fake) = serverWith(folder)
        server.reading.parts(server.kindleBook())
        assertTrue(folder.resolve("3.azw3").isFile)
        val (again, fakeAgain) = serverWith(folder)
        assertEquals(2, again.reading.parts(again.kindleBook()))
        assertEquals(1, contentFetches(fake))
        assertEquals("a second run uses the kept file", 0, contentFetches(fakeAgain))
        (10..20).forEach {
            folder.resolve("$it.azw3").apply {
                writeText("x")
                setLastModified(it * 1000L)
            }
        }
        folder.resolve("3.azw3").delete()
        val (fresh, _) = serverWith(folder)
        fresh.kindle.of(3)
        assertEquals(listOf("18.azw3", "19.azw3", "20.azw3", "3.azw3"), folder.listFiles()!!.map { it.name }.sorted())
    }

    @Test
    fun `a book the server cannot give has no parts rather than a crash`() {
        val fake = FakeServer { request -> if (request.url.encodedPath.endsWith("/login")) Triple(200, """{"accessToken":"t"}""", emptyMap()) else Triple(404, "", emptyMap()) }
        val account = GrimmoryAccount("reader", "x")
        val server = GrimmoryServer(GrimmoryClient(fake.client, fake.client, origin, account), account)
        val book = GrimmoryBook.from(mapOf("id" to 3, "primaryFileType" to "AZW3"))!!
        assertEquals(null, server.reading.parts(book))
    }
}
