package com.iquintero.kavern

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/** A book on the fake server; [fileType] other than EPUB is a book the app cannot read. */
internal data class FakeBook(
    val id: Int,
    val title: String,
    val series: String? = null,
    val number: Int? = null,
    val fileType: String = "EPUB",
    /** The names of the book's parts as the EPUB writes them (percent codes and all), under `OEBPS`. */
    val parts: List<String> = listOf("part1.xhtml", "part2.xhtml"),
    /** How many pages a PDF or a comic has. */
    val pages: Int = 3,
)

/**
 * A Grimmory server that exists only in a test: sign-in, the book list, and the EPUB files. What the app asked for is kept in
 * [paths], and a file that is asked for by a name the server does not have (for instance an encoded percent sign) is a 404.
 */
internal class FakeGrimmory(
    val books: List<FakeBook>,
) : AutoCloseable {
    private val server = MockWebServer()
    val paths = CopyOnWriteArrayList<String>()

    /** What the app sent with each PUT, keyed by the path. */
    val sent = CopyOnWriteArrayList<Pair<String, String>>()
    val url: String get() = server.url("/").toString().trimEnd('/')

    private val held = java.util.concurrent.CountDownLatch(1)

    /** Which requests the server does not answer (until it is closed), for tests of a server that is there but silent. */
    @Volatile var stall: (String) -> Boolean = { false }

    init {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl?.encodedPath.orEmpty()
                    paths += "${request.method} $path"
                    if (request.method == "PUT") sent += path to request.body.readUtf8()
                    if (stall(path)) held.await(STALL_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                    return answer(request.method.orEmpty(), path)
                }
            }
        server.start()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun answer(
        method: String,
        path: String,
    ): MockResponse {
        val epub = Regex("^/api/v1/epub/(\\d+)/(info|file/(.+))$").matchEntire(path)
        return when {
            method == "POST" && path == "/api/v1/auth/login" -> json("""{"accessToken":"access","refreshToken":"refresh","expires":7200}""")
            path == "/api/v1/app/users/me" -> json("""{"username":"reader"}""")
            path == "/api/v1/libraries" -> json("[]")
            path == "/api/v1/app/books" -> json("""{"content":[${books.joinToString(",") { bookJson(it) }}],"hasNext":false}""")
            Regex("^/api/v1/app/books/(\\d+)$").matches(path) ->
                books.firstOrNull { "/api/v1/app/books/${it.id}" == path }?.let { json(bookJson(it)) }
                    ?: MockResponse().setResponseCode(404)
            Regex("^/api/v1/cbx/(\\d+)/pages$").matches(path) ->
                pagedBook(path, "CBX")?.let { json((1..it.pages).joinToString(",", "[", "]")) }
                    ?: MockResponse().setResponseCode(500)
            Regex("^/api/v1/media/book/(\\d+)/cbx/pages/(\\d+)$").matches(path) -> comicPage(path)
            Regex("^/api/v1/pdf/(\\d+)/info$").matches(path) ->
                pagedBook(path, "PDF")?.let { json("""{"pageCount":${it.pages},"outline":[]}""") }
                    ?: MockResponse().setResponseCode(500)
            Regex("^/api/v1/books/(\\d+)/content$").matches(path) ->
                pagedBook(path, "PDF")?.let { pdf(it.pages) } ?: pagedBook(path, "AZW3")?.let { kindleFile() } ?: MockResponse().setResponseCode(404)
            epub != null -> epubAnswer(books.firstOrNull { it.id == epub.groupValues[1].toInt() }, epub.groupValues[2], epub.groupValues[3])
            path.endsWith("/progress") || path.startsWith("/api/v1/reading-sessions") -> json("{}")
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun pagedBook(
        path: String,
        type: String,
    ): FakeBook? {
        val id =
            Regex("/(?:cbx|pdf|books)/(\\d+)/")
                .find(path)
                ?.groupValues
                ?.get(1)
                ?.toInt()
        return books.firstOrNull { it.id == id && it.fileType == type }
    }

    private fun comicPage(path: String): MockResponse {
        val (id, page) = Regex("/book/(\\d+)/cbx/pages/(\\d+)$").find(path)!!.destructured
        val book = books.firstOrNull { it.id == id.toInt() && it.fileType == "CBX" }
        if (book == null || page.toInt() !in 1..book.pages) return MockResponse().setResponseCode(500)
        return MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(png()))
    }

    private fun png(): ByteArray =
        java.io.ByteArrayOutputStream().use { out ->
            android.graphics.Bitmap.createBitmap(8, 12, android.graphics.Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.BLUE)
                compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
            out.toByteArray()
        }

    private fun kindleFile(): MockResponse {
        val buffer =
            com.iquintero.kavern.data.kindle.KindleFixture
                .book()
        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(okio.Buffer().write(bytes))
    }

    private fun pdf(pages: Int): MockResponse {
        val document = android.graphics.pdf.PdfDocument()
        repeat(pages) { number ->
            val page =
                document.startPage(
                    android.graphics.pdf.PdfDocument.PageInfo
                        .Builder(200, 300, number + 1)
                        .create(),
                )
            page.canvas.drawText("Page ${number + 1}", 20f, 40f, android.graphics.Paint())
            document.finishPage(page)
        }
        val bytes =
            java.io
                .ByteArrayOutputStream()
                .also { document.writeTo(it) }
                .toByteArray()
        document.close()
        return MockResponse().setHeader("Content-Type", "application/pdf").setBody(okio.Buffer().write(bytes))
    }

    private fun epubAnswer(
        book: FakeBook?,
        what: String,
        file: String,
    ): MockResponse {
        if (book == null || book.fileType != "EPUB") return MockResponse().setResponseCode(404)
        if (what == "info") {
            val spine = book.parts.joinToString(",") { """{"href":"$it"}""" }
            val manifest = book.parts.joinToString(",") { """{"href":"$it","size":60}""" }
            return json("""{"rootPath":"OEBPS","spine":[$spine],"manifest":[$manifest],"toc":{"children":[]}}""")
        }
        // A part is found by its real name once the path is decoded: the file is called "Betrayer's Bane", not "Betrayer%27s%20Bane".
        val known = book.parts.any { "OEBPS/${java.net.URLDecoder.decode(it, "UTF-8")}" == java.net.URLDecoder.decode(file, "UTF-8") && !file.contains("%25") }
        return if (known) {
            MockResponse().setHeader("Content-Type", "application/xhtml+xml").setBody("<html><body><p>${book.title} / $file</p></body></html>")
        } else {
            MockResponse().setResponseCode(404)
        }
    }

    private fun bookJson(book: FakeBook): String =
        buildString {
            append("""{"id":${book.id},"title":"${book.title}","authors":["Ann Author"],"libraryId":1,"addedOn":"2026-01-0${book.id}T00:00:00Z",""")
            append(""""readProgress":0,"primaryFileType":"${book.fileType}"""")
            book.series?.let { append(""","seriesName":"$it"""") }
            book.number?.let { append(""","seriesNumber":$it""") }
            append("}")
        }

    /** How many files of [bookId] were asked for. */
    fun fileRequests(bookId: Int): List<String> = paths.filter { it.startsWith("GET /api/v1/epub/$bookId/file/") }

    override fun close() {
        held.countDown()
        server.shutdown()
    }

    private companion object {
        const val STALL_MS = 60_000L
    }
}
