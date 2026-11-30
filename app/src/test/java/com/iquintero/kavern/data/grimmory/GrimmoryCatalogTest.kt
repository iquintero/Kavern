package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.network.ServerConnection
import com.iquintero.kavern.core.storage.GrimmoryAccount
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

class GrimmoryCatalogTest {
    private val origin =
        okhttp3.HttpUrl
            .Builder()
            .scheme("https")
            .host("books.test")
            .build()

    private fun catalog(
        server: FakeServer,
        store: File?,
    ) = GrimmoryCatalog(GrimmoryClient(server.client, server.client, origin, GrimmoryAccount("reader", "x")), store)

    @Test
    fun `a held book is found in the kept list without asking the server`() {
        val store = File.createTempFile("books", ".json").apply { writeText("""[{"id":8,"title":"Red Rising","readProgress":19}]""") }
        val server = FakeServer { Triple(500, "", emptyMap()) }
        val book = catalog(server, store).heldBook(8)
        assertEquals("Red Rising", book?.title)
        assertTrue("the server was not asked", server.requests.isEmpty())
        store.delete()
    }

    @Test
    fun `a book that is not held is not found and the server is still not asked`() {
        val server = FakeServer { Triple(500, "", emptyMap()) }
        assertNull(catalog(server, null).heldBook(8))
        assertTrue(server.requests.isEmpty())
    }

    // What the app does when the library cannot be asked for: the kept copy is used at once, and nothing waits for a connection.

    private var time = 1_000_000L
    private var connection = ServerConnection.Unknown
    private val queued = mutableListOf<Runnable>()
    private val kept = mutableListOf<File>()

    @After
    fun cleanUp() {
        kept.forEach { it.delete() }
    }

    private fun keptCopy(title: String = "Kept"): File =
        File.createTempFile("books", ".json").apply {
            writeText("""[{"id":1,"title":"$title","readProgress":10}]""")
            kept += this
        }

    private fun page(title: String) = Triple(200, """{"content":[{"id":1,"title":"$title"}],"hasNext":false}""", emptyMap<String, String>())

    private fun answering(
        title: String = "Fresh",
        onBooks: () -> Unit = {},
    ) = FakeServer { request: Request ->
        when {
            request.url.encodedPath.endsWith("/login") -> Triple(200, """{"accessToken":"t"}""", emptyMap())
            else -> {
                onBooks()
                page(title)
            }
        }
    }

    private fun lost() =
        FakeServer { request: Request ->
            if (request.url.encodedPath.endsWith("/login")) Triple(200, """{"accessToken":"t"}""", emptyMap()) else throw IOException("no route to host")
        }

    private fun catalogOf(
        server: FakeServer,
        store: File?,
    ) = GrimmoryCatalog(
        GrimmoryClient(server.client, server.client, origin, GrimmoryAccount("reader", "x"), now = { time }),
        store,
        connection = { connection },
        clock = { time },
        background = { queued += it },
    )

    @Test
    fun `a book that two pages both list is listed once`() {
        val server =
            FakeServer { request: Request ->
                when {
                    request.url.encodedPath.endsWith("/login") -> Triple(200, """{"accessToken":"t"}""", emptyMap())
                    request.url.queryParameter("page") == "0" -> Triple(200, """{"content":[{"id":1,"title":"A"},{"id":2,"title":"B"}],"hasNext":true}""", emptyMap())
                    else -> Triple(200, """{"content":[{"id":2,"title":"B"},{"id":3,"title":"C"}],"hasNext":false}""", emptyMap())
                }
            }
        assertEquals(listOf(1, 2, 3), catalogOf(server, null).books().map { it.id })
    }

    private fun booksAsked(server: FakeServer) = server.requests.count { it.url.encodedPath == "/api/v1/app/books" }

    @Test
    fun `without a connection the kept copy is used and the server is not asked`() {
        connection = ServerConnection.NoNetwork
        val server = lost()
        val catalog = catalogOf(server, keptCopy())
        assertEquals("Kept", catalog.books().single().title)
        assertEquals(0, server.requests.size)
        assertTrue(catalog.fromStore)
    }

    @Test
    fun `a server known to be out of reach is not asked either`() {
        connection = ServerConnection.ServerUnreachable
        val server = answering()
        val catalog = catalogOf(server, keptCopy())
        assertEquals("Kept", catalog.books().single().title)
        assertEquals("Kept", catalog.booksQuickly().single().title)
        assertEquals(0, server.requests.size)
        assertTrue(queued.isEmpty())
    }

    @Test
    fun `without a connection and without a kept copy there is nothing to show`() {
        connection = ServerConnection.NoNetwork
        assertThrows(IOException::class.java) { catalogOf(lost(), null).books() }
    }

    @Test
    fun `a lost connection falls back to the kept copy`() {
        val catalog = catalogOf(lost(), keptCopy())
        assertEquals("Kept", catalog.books().single().title)
        assertTrue(catalog.fromStore)
    }

    @Test
    fun `a slow failure does not make the next call wait again`() {
        val server =
            FakeServer { request: Request ->
                if (request.url.encodedPath.endsWith("/login")) {
                    Triple(200, """{"accessToken":"t"}""", emptyMap())
                } else {
                    // The connection attempt runs out of time after half a minute.
                    time += 30_000L
                    throw IOException("timeout")
                }
            }
        val catalog = catalogOf(server, keptCopy())
        catalog.books()
        assertEquals(1, booksAsked(server))
        time += 1_000L
        // The answer came in at the end of the wait, not at its start: the kept copy is still current.
        catalog.books()
        assertEquals("the server was asked again", 1, booksAsked(server))
    }

    @Test
    fun `the kept copy is shown at once while it is not known that the server answers`() {
        val server = answering(title = "Fresh")
        val catalog = catalogOf(server, keptCopy())
        assertEquals("Kept", catalog.booksQuickly().single().title)
        assertEquals("the screen did not wait for the server", 0, server.requests.size)
        assertFalse("it is not offline, only not yet confirmed", catalog.fromStore)
        assertEquals(1, queued.size)
    }

    @Test
    fun `a book page does not wait for a server that has not answered yet`() {
        val server = answering(title = "Fresh")
        val catalog = catalogOf(server, keptCopy())
        assertEquals("Kept", catalog.book(1)?.title)
        assertEquals("Kept", catalog.siblings(catalog.book(1)!!).single().title)
        assertEquals("the page did not wait for the server", 0, server.requests.size)
    }

    @Test
    fun `the answer of the server replaces the kept copy and tells whoever listens`() {
        val server = answering(title = "Fresh")
        val catalog = catalogOf(server, keptCopy())
        val before = catalog.version.value
        catalog.booksQuickly()
        queued.single().run()
        assertEquals("Fresh", catalog.booksQuickly().single().title)
        assertFalse(catalog.fromStore)
        assertTrue(catalog.version.value > before)
    }

    @Test
    fun `a server that does not answer leaves the kept copy and says it is offline`() {
        val catalog = catalogOf(lost(), keptCopy())
        catalog.booksQuickly()
        val before = catalog.version.value
        queued.single().run()
        assertEquals("Kept", catalog.booksQuickly().single().title)
        assertTrue(catalog.fromStore)
        assertTrue("the screen is told", catalog.version.value > before)
    }

    @Test
    fun `asking again while the server is being asked does not start a second ask`() {
        val catalog = catalogOf(answering(), keptCopy())
        repeat(5) { catalog.booksQuickly() }
        assertEquals(1, queued.size)
    }

    @Test
    fun `nothing changes for a screen that asks again and learns nothing new`() {
        val catalog = catalogOf(lost(), keptCopy())
        connection = ServerConnection.NoNetwork
        catalog.booksQuickly()
        val version = catalog.version.value
        repeat(5) { catalog.booksQuickly() }
        assertEquals(version, catalog.version.value)
    }

    @Test
    fun `a server known to answer is asked and waited for`() {
        connection = ServerConnection.Connected
        val server = answering(title = "Fresh")
        val catalog = catalogOf(server, keptCopy())
        assertEquals("Fresh", catalog.booksQuickly().single().title)
        assertEquals(1, booksAsked(server))
        assertTrue(queued.isEmpty())
    }

    @Test
    fun `with no kept copy the server is waited for even when it is not yet known to answer`() {
        val server = answering(title = "Fresh")
        assertEquals("Fresh", catalogOf(server, null).booksQuickly().single().title)
        assertEquals(1, booksAsked(server))
    }

    @Test
    fun `books just loaded are not asked for again`() {
        connection = ServerConnection.Connected
        val server = answering()
        val catalog = catalogOf(server, null)
        catalog.books()
        catalog.booksQuickly()
        catalog.books()
        assertEquals(1, booksAsked(server))
    }

    @Test
    fun `a held book can be found while the server is being asked`() {
        connection = ServerConnection.Connected
        var found: String? = "not looked for"
        lateinit var catalog: GrimmoryCatalog
        val server =
            answering(title = "Fresh") {
                // Another part of the app wants a book while the library is loading, e.g. to open the reader offline.
                val worker = thread { found = catalog.heldBook(1)?.title }
                worker.join(2_000)
                assertFalse("held books waited for the load", worker.isAlive)
            }
        catalog = catalogOf(server, keptCopy())
        catalog.books()
        assertEquals("Kept", found)
    }
}
