package com.iquintero.kavern

import android.graphics.Bitmap
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.iquintero.kavern.core.storage.ReaderThemeMode
import com.iquintero.kavern.core.storage.toKavita
import com.iquintero.kavern.domain.model.AppConfig
import com.iquintero.kavern.domain.model.ReaderPageResult
import com.iquintero.kavern.ui.reader.model.ReaderFontOption
import com.iquintero.kavern.ui.reader.model.readerFontOptions
import com.iquintero.kavern.ui.reader.screen.EPUB_SCROLL_ANCHOR_JS
import com.iquintero.kavern.ui.reader.screen.ReaderWebView
import com.iquintero.kavern.ui.reader.screen.epubScrollToElementJs
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class EpubWebViewTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun onlineEpubFollowsFootnoteLinksWithABookResourceBaseUrl() {
        MockWebServer().use { server ->
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404)
                }
            server.start()
            val config = AppConfig(server.url("/kavita/").toString(), "reader-test-key", "", 1)
            assertFootnoteRoundTrip(config, fromOffline = false)
            val paths = List(server.requestCount) { server.takeRequest(1, TimeUnit.SECONDS)?.requestUrl?.encodedPath }
            assertEquals(emptyList<String>(), paths.filterNot { it == "/favicon.ico" })
        }
    }

    @Test
    fun offlineEpubFollowsFootnoteLinks() {
        assertFootnoteRoundTrip(config = null, fromOffline = true)
    }

    @Test
    fun onlineEpubLoadsAuthenticatedImagesAndKeepsReaderControls() {
        MockWebServer().use { kavita ->
            MockWebServer().use { unrelated ->
                unrelated.start()
                kavita.dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse =
                            if (request.requestUrl?.encodedPath == "/api/Book/book-resources") {
                                MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(testImage()))
                            } else {
                                MockResponse().setResponseCode(404)
                            }
                    }
                kavita.start()
                val config = AppConfig(kavita.url("/").toString(), "reader-test-key", "", 1)
                val html =
                    """
                    <p id="title">First page</p>
                    <img id="cover" src="/api/Book/book-resources?file=cover&amp;apiKey=stale">
                    <img id="outside" src="${unrelated.url("/outside.png")}">
                    <script>document.body.dataset.bookScript = 'ran';</script>
                    <iframe src="${unrelated.url("/frame")}"></iframe>
                    <div style="height: 1600px"></div><p id='bookmark"1'>Bookmark</p><div style="height: 1300px"></div>
                    """.trimIndent()
                val reader = mount(ReaderPageResult(html, false), config, """id("bookmark"1")""")
                awaitJs(reader, "document.getElementById('cover')?.naturalWidth === 2")
                awaitJs(reader, "window.scrollY > 500")
                val request = kavita.takeRequest(5, TimeUnit.SECONDS)
                assertNotNull(request)
                assertEquals("reader-test-key", request?.getHeader("x-api-key"))
                assertEquals(listOf("reader-test-key"), request?.requestUrl?.queryParameterValues("apiKey"))
                assertEquals("true", evaluate(reader, "document.body.dataset.bookScript === undefined && !document.querySelector('iframe')"))
                assertEquals("true", evaluate(reader, "!document.getElementById('cover').src.includes('apiKey')"))
                assertEquals(0, unrelated.requestCount)
                compose.runOnIdle {
                    assertFalse(reader.webView.settings.allowFileAccess)
                    assertFalse(reader.webView.settings.allowContentAccess)
                    reader.font.value = notoSans
                }
                awaitJs(reader, "getComputedStyle(document.body).fontFamily.includes('Noto Sans')")
                awaitJs(reader, "Array.from(document.fonts).some(font => font.family === 'Noto Sans' && font.status === 'loaded')")
                compose.runOnIdle { reader.page.value = ReaderPageResult("<p id='next'>Next page</p>", false) }
                awaitJs(reader, "document.getElementById('next')?.textContent === 'Next page'")
            }
        }
    }

    @Test
    fun everyFontTheReaderOffersLoads() {
        val reader = mount(ReaderPageResult("<p id='t'>Příliš žluťoučký kůň, Привіт, Ελληνικά</p>", true), null)
        val offered = readerFontOptions.filter { it.assetPath != null || it.fontFaces.isNotEmpty() }
        assertTrue(offered.size >= 10)
        offered.forEach { option ->
            compose.runOnIdle { reader.font.value = option }
            awaitJs(reader, "getComputedStyle(document.body).fontFamily.includes('${option.cssFamily}')")
            awaitJs(reader, "Array.from(document.fonts).some(font => font.family.replace(/['\"]/g, '') === '${option.cssFamily}' && font.status === 'loaded')")
        }
    }

    @Test
    fun offlineEpubRendersLegacyFileReferencesOnlyFromTheBook() {
        val directory =
            java.nio.file.Files
                .createTempDirectory(compose.activity.cacheDir.toPath(), "epub-web-test")
                .toFile()
        try {
            val allowed =
                File(directory, "cover.png")
                    .apply { writeBytes(testImage()) }
                    .toURI()
                    .toString()
                    .replace("file:/", "file:///")
            val outside =
                File(directory, "outside.png")
                    .apply { writeBytes(testImage()) }
                    .toURI()
                    .toString()
                    .replace("file:/", "file:///")
            val html = """<img id="cover" src="$allowed"><img id="outside" src="$outside">"""
            val reader = mount(ReaderPageResult(html, true, setOf(allowed)), null)
            awaitJs(reader, "document.getElementById('cover')?.naturalWidth === 2")
            assertEquals("true", evaluate(reader, "!document.getElementById('outside').hasAttribute('src')"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun offlineEpubAppliesTheKeptStyleSheetAndLoadsTheFontItNames() {
        val directory =
            java.nio.file.Files
                .createTempDirectory(compose.activity.cacheDir.toPath(), "epub-style-test")
                .toFile()
        try {
            // A font that the app has anyway, kept beside the page as a book keeps its own.
            val font =
                File(directory, "bookfont.woff2").apply {
                    writeBytes(
                        compose.activity.assets
                            .open("fonts/Noto_Sans/NotoSans-Variable.woff2")
                            .use { it.readBytes() },
                    )
                }
            val sheet =
                File(directory, "book.css").apply {
                    writeText(
                        "@font-face { font-family: 'KeptBookFont'; src: url(\"bookfont.woff2\"); } h1 { text-transform: uppercase; letter-spacing: 3px; font-family: 'KeptBookFont', serif; }",
                    )
                }

            fun uri(file: File) = file.toURI().toString().replace("file:/", "file:///")
            val html = """<link rel="stylesheet" href="${uri(sheet)}"><h1 id="title">Kept title</h1>"""
            val reader = mount(ReaderPageResult(html, true, setOf(uri(sheet), uri(font))), null)
            Thread.sleep(3000)
            val seen =
                rawEvaluate(
                    reader,
                    "JSON.stringify({transform: getComputedStyle(document.getElementById('title')).textTransform, sheets: document.styleSheets.length, link: document.querySelector('link') && document.querySelector('link').href, fonts: Array.from(document.fonts).map(f => f.family + ':' + f.status)})",
                )
            awaitJs(reader, "getComputedStyle(document.getElementById('title')).textTransform === 'uppercase'", seen.orEmpty())
            awaitJs(reader, "Array.from(document.fonts).some(font => font.family.replace(/['\"]/g, '') === 'KeptBookFont' && font.status === 'loaded')", seen.orEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun aSavedPositionWithoutAnIdComesBackToTheSameElement() {
        // Empty elements (anchors, line breaks, spacers) are not places the reader can be at, but they are in the page.
        val filler = (1..40).joinToString("") { "<a name=\"n$it\"></a><br><div style=\"height:0\"></div><p>Paragraph $it ${"word ".repeat(60)}</p>" }
        val reader = mount(ReaderPageResult("<div></div><span></span>$filler", true), null)
        awaitJs(reader, "document.readyState === 'complete' && document.querySelectorAll('p').length === 40")
        rawEvaluate(reader, "window.scrollTo(0, document.querySelectorAll('p')[25].getBoundingClientRect().top + window.pageYOffset)")
        val before = rawEvaluate(reader, "Math.round(window.scrollY)")
        val token = rawEvaluate(reader, EPUB_SCROLL_ANCHOR_JS)
        assertNotNull(token)
        rawEvaluate(reader, "window.scrollTo(0, 0)")
        rawEvaluate(reader, epubScrollToElementJs(org.json.JSONTokener(token!!).nextValue() as String))
        val after = rawEvaluate(reader, "Math.round(window.scrollY)")
        assertEquals("the saved place $token is where the reader was", before, after)
    }

    @Test
    fun aScrollingPageComesBackToTheLineItWasLeftAtInsideALongParagraph() {
        val reader = mount(ReaderPageResult("<p id=\"long\">${"word ".repeat(3000)}</p>", true), null)
        awaitJs(reader, "document.readyState === 'complete' && document.getElementById('long') !== null")
        rawEvaluate(reader, "window.scrollTo(0, 1500)")
        val token = org.json.JSONTokener(rawEvaluate(reader, EPUB_SCROLL_ANCHOR_JS)!!).nextValue() as String
        rawEvaluate(reader, "window.scrollTo(0, 0)")
        rawEvaluate(reader, epubScrollToElementJs(token))
        val after = rawEvaluate(reader, "Math.round(window.scrollY)")!!.toInt()
        assertTrue("$token came back to $after, not 1500", kotlin.math.abs(after - 1500) <= 3)
    }

    @Test
    fun aPagedPageComesBackToThePageItWasLeftOnWhenAParagraphRunsOverSeveral() {
        val reader = mount(ReaderPageResult("<p id=\"long\">${"word ".repeat(4000)}</p>", true), null, paged = true)
        awaitJs(reader, "window.__ik && window.__ik.count() > 6")
        rawEvaluate(reader, "window.__ik.go(4)")
        awaitJs(reader, "window.__ik.current() === 4")
        val token = org.json.JSONTokener(rawEvaluate(reader, "window.__ik.anchorToken()")!!).nextValue() as String
        rawEvaluate(reader, "window.__ik.go(0)")
        awaitJs(reader, "window.__ik.current() === 0")
        rawEvaluate(reader, "window.__ik.goToToken(${org.json.JSONObject.quote(token)})")
        assertEquals("the saved place $token is page 5", "4", rawEvaluate(reader, "window.__ik.current()"))
    }

    @Test
    fun aPageIsNotShownUntilItsFontsAreInAndItStaysWhereItWasPutOnceShown() {
        val filler = (1..60).joinToString("") { "<p id=\"p$it\">Paragraph $it ${"Příliš žluťoučký kůň ".repeat(25)}</p>" }
        val reader = mount(ReaderPageResult(filler, true), null, initialScrollId = "id(\"p30\")", font = notoSans)
        var shownAt: Float? = null
        compose.waitUntil(10_000) {
            val alpha = compose.runOnIdle { reader.webView.alpha }
            if (alpha == 1f) shownAt = rawEvaluate(reader, "document.getElementById('p30').getBoundingClientRect().top")?.toFloatOrNull()
            alpha == 1f
        }
        assertEquals("fonts are in when the page is shown", "true", evaluate(reader, "Array.from(document.fonts).every(f => f.status !== 'loading')"))
        Thread.sleep(1500)
        val later = rawEvaluate(reader, "document.getElementById('p30').getBoundingClientRect().top")?.toFloatOrNull()
        assertNotNull(shownAt)
        assertTrue("the place moved from $shownAt to $later after the page was shown", kotlin.math.abs(shownAt!! - later!!) < 1f)
        assertTrue("and it is where it was asked to be: $later", kotlin.math.abs(later) < 40f)
    }

    @Test
    fun aPagedPageDoesNotMoveWhenTheWindowIsResizedJustAfterItOpens() {
        // The reader hides the system bars as it opens, which resizes the window a moment after the page has loaded.
        val text = (1..80).joinToString("") { "<p id=\"p$it\">Paragraph $it ${"word and more words ".repeat(30)}</p>" }
        val reader = mount(ReaderPageResult(text, true), null, initialScrollId = "id(\"p20\")~0.4000", paged = true)
        var seen: String? = null
        compose.waitUntil(10_000) {
            val alpha = compose.runOnIdle { reader.webView.alpha }
            if (alpha == 1f) seen = rawEvaluate(reader, "window.__ik.anchorToken()")
            alpha == 1f
        }
        compose.runOnIdle { reader.inset.value = 140 }
        compose.waitForIdle()
        Thread.sleep(2000)
        val later = rawEvaluate(reader, "window.__ik.anchorToken()")
        assertEquals("the page moved after it was shown", seen, later)
        assertEquals("a line is cut off at the top of the page: ${rawEvaluate(reader, CUT_LINES_JS)}", "0", rawEvaluate(reader, "($CUT_LINES_JS).length"))
        val shownAt =
            Regex("""p20.{1,3}\)~(0\.\d+)""")
                .find(seen.orEmpty())
                ?.groupValues
                ?.get(1)
                ?.toDouble()
        assertTrue("it opens at the saved place, not $seen", shownAt != null && shownAt in 0.25..0.41)
    }

    @Test
    fun aPagedPageNeverStartsInTheMiddleOfALineWhenTheLinesOverlap() {
        // Lines whose boxes are taller than the distance between them overlap; the page must still begin between two of them.
        val text = (1..60).joinToString("") { "<p id=\"p$it\">Paragraph $it ${"word and more words ".repeat(24)}</p>" }
        val reader = mount(ReaderPageResult(text, true), null, initialScrollId = "id(\"p20\")~0.4000", paged = true)
        awaitJs(reader, "window.__ik && window.__ik.count() > 6")
        rawEvaluate(
            reader,
            // The line height is set 2px under the height of a line's box, as it is with real books and fonts.
            "(function(){var r=document.createRange();r.selectNodeContents(document.getElementById('p5').firstChild);var h=r.getClientRects()[0].height;" +
                "var s=document.createElement('style');s.textContent='p{margin:0 !important;line-height:'+(h-2)+'px !important}';document.head.appendChild(s);window.__ik.relayout();})()",
        )
        compose.runOnIdle { reader.inset.value = 90 }
        compose.waitForIdle()
        Thread.sleep(1500)
        assertEquals("a line is cut off at the top of the page: ${rawEvaluate(reader, CUT_LINES_JS)}", "0", rawEvaluate(reader, "($CUT_LINES_JS).length"))
    }

    private fun mount(
        page: ReaderPageResult,
        config: AppConfig?,
        initialScrollId: String? = null,
        paged: Boolean = false,
        font: ReaderFontOption? = null,
    ): ReaderFixture {
        val fixture = ReaderFixture(page, initialScrollId)
        font?.let { fixture.font.value = it }
        compose.setContent {
            TestTheme(darkTheme = false) {
                val currentPage = fixture.page.value
                ReaderWebView(
                    html = currentPage.html,
                    fontSize = 18f,
                    lineHeight = 1.4f,
                    paddingPx = 8f,
                    fontOption = fixture.font.value,
                    textAlignCss = "left",
                    themeMode = ReaderThemeMode.Light,
                    config = config?.toKavita(),
                    fromOffline = currentPage.fromOffline,
                    offlineAssetPaths = currentPage.offlineAssetPaths,
                    onToggleOverlay = {},
                    pendingScrollY = null,
                    onWebViewReady = { fixture.webView = it },
                    pendingScrollId = fixture.scrollId.value,
                    paged = paged,
                    insetTopPx = fixture.inset.value,
                    onConsumeScrollId = { fixture.scrollId.value = null },
                )
            }
        }
        compose.waitForIdle()
        return fixture
    }

    private fun assertFootnoteRoundTrip(
        config: AppConfig?,
        fromOffline: Boolean,
    ) {
        val html =
            """
            <p id="start"><a id="note-link" href="#pozn%C3%A1mka">Read the note</a></p>
            <div style="height: 1600px"></div>
            <p id="poznámka"><a id="back-link" href="#start">Return to the text</a></p>
            <div style="height: 1300px"></div>
            """.trimIndent()
        val reader = mount(ReaderPageResult(html, fromOffline), config)
        awaitJs(reader, "document.readyState === 'complete' && document.getElementById('note-link') !== null")

        clickLink(reader, "note-link")
        awaitJs(reader, "decodeURIComponent(location.hash) === '#poznámka' && window.scrollY > 500")

        clickLink(reader, "back-link")
        awaitJs(reader, "location.hash === '#start' && window.scrollY < 100")
    }

    private fun clickLink(
        reader: ReaderFixture,
        id: String,
    ) {
        compose.runOnUiThread {
            reader.webView.evaluateJavascript("document.getElementById('$id').click()", null)
        }
    }

    private fun awaitJs(
        reader: ReaderFixture,
        expression: String,
        context: String = "",
    ) {
        try {
            compose.waitUntil(10_000) { evaluate(reader, expression) == "true" }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("$expression -> $context", e)
        }
    }

    private fun rawEvaluate(
        reader: ReaderFixture,
        expression: String,
    ): String? {
        val result = ArrayBlockingQueue<String>(1)
        compose.runOnUiThread { reader.webView.evaluateJavascript(expression) { value -> result.offer(value ?: "null") } }
        return result.poll(5, TimeUnit.SECONDS)
    }

    private fun evaluate(
        reader: ReaderFixture,
        expression: String,
    ): String? {
        val result = ArrayBlockingQueue<String>(1)
        compose.runOnUiThread {
            reader.webView.evaluateJavascript("Boolean($expression)") { value -> result.offer(value ?: "null") }
        }
        return result.poll(5, TimeUnit.SECONDS)
    }

    private class ReaderFixture(
        page: ReaderPageResult,
        initialScrollId: String?,
    ) {
        val page = mutableStateOf(page)
        val font = mutableStateOf(ReaderFontOption("default", "Default", "serif"))
        val scrollId = mutableStateOf(initialScrollId)
        val inset = mutableStateOf(0)
        lateinit var webView: WebView
    }

    private val notoSans = readerFontOptions.first { it.id == "noto_sans" }
}

private fun testImage(): ByteArray =
    ByteArrayOutputStream().use { output ->
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.RED)
            compress(Bitmap.CompressFormat.PNG, 100, output)
            recycle()
        }
        output.toByteArray()
    }

/** The text lines that cross the top edge of the window, which a page must never start in the middle of. */
private const val CUT_LINES_JS =
    """
    (function() {
        var out = [];
        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
        var range = document.createRange();
        var node;
        while ((node = walker.nextNode())) {
            if (!node.nodeValue || !node.nodeValue.trim()) continue;
            range.selectNodeContents(node);
            var rects = range.getClientRects();
            for (var i = 0; i < rects.length; i++) {
                if (rects[i].height > 1 && rects[i].top < -3 && rects[i].bottom > 3) out.push(Math.round(rects[i].top) + ':' + Math.round(rects[i].bottom));
            }
        }
        return out;
    })()
    """
