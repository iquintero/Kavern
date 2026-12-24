package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.storage.GrimmoryAccount
import okhttp3.HttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Books whose files have spaces and quotes in their names, which an EPUB writes as percent codes. */
class GrimmoryEpubPathTest {
    private val origin =
        HttpUrl
            .Builder()
            .scheme("https")
            .host("books.test")
            .build()

    private val info =
        """{"rootPath":"OEBPS","spine":[{"href":"Betrayer%27s%20Bane_split_000.htm"},{"href":"jacket.xhtml"}],""" +
            """"manifest":[{"href":"Betrayer%27s%20Bane_split_000.htm","size":120},{"href":"jacket.xhtml","size":10}],"toc":{"children":[]}}"""

    private fun serverWith(fake: FakeServer): GrimmoryServer {
        val client = GrimmoryClient(fake.client, fake.client, origin, GrimmoryAccount("reader", "x"))
        return GrimmoryServer(client, GrimmoryAccount("reader", "x"))
    }

    private fun answer(request: Request): Triple<Int, String, Map<String, String>> {
        val path = request.url.encodedPath
        return when {
            path.endsWith("/login") -> Triple(200, """{"accessToken":"t"}""", emptyMap())
            path.endsWith("/info") -> Triple(200, info, emptyMap())
            // The path is encoded once, as the space; an encoded percent sign would be a file that does not exist.
            path.endsWith("/file/OEBPS/Betrayer's%20Bane_split_000.htm") -> Triple(200, "<html><body><p>Chapter</p></body></html>", emptyMap())
            else -> Triple(400, "", emptyMap())
        }
    }

    @Test
    fun `a file with a space and a quote in its name is asked for by that name`() {
        val fake = FakeServer(::answer)
        val html = serverWith(fake).reading.page(7, 0)
        assertTrue(html.contains("Chapter"))
        assertEquals(
            "the path is encoded once",
            "/api/v1/epub/7/file/OEBPS/Betrayer's%20Bane_split_000.htm",
            fake.requests
                .last()
                .url.encodedPath,
        )
    }

    @Test
    fun `the spine holds real names and a contents link in the same encoding finds its part`() {
        val epub = serverWith(FakeServer(::answer)).epubs.of(7)
        assertEquals(listOf("OEBPS/Betrayer's Bane_split_000.htm", "OEBPS/jacket.xhtml"), epub.spine)
        assertEquals(0, epub.pageOf("Betrayer%27s%20Bane_split_000.htm#start"))
        assertEquals(listOf(120L, 10L), epub.sizes)
    }

    @Test
    fun `a plus sign in a name stays a plus sign`() {
        assertEquals("a+b c.htm", decoded("a+b%20c.htm"))
    }

    @Test
    fun `the contents are the book's own when its nav document is marked in a list of properties`() {
        val info =
            """{"spine":[{"href":"cover.xhtml"},{"href":"c1.xhtml"}],"manifest":[{"href":"nav.xhtml","properties":["nav"]}],""" +
                """"toc":{"children":[{"label":"t","href":"cover.xhtml"}]}}"""
        val nav = """<html><body><nav epub:type="toc"><ol><li><a href="cover.xhtml">Cover</a></li><li><a href="c1.xhtml">Chapter 1</a></li></ol></nav></body></html>"""
        val fake =
            FakeServer { request ->
                val path = request.url.encodedPath
                when {
                    path.endsWith("/login") -> Triple(200, """{"accessToken":"t"}""", emptyMap())
                    path.endsWith("/info") -> Triple(200, info, emptyMap())
                    path.endsWith("/file/nav.xhtml") -> Triple(200, nav, emptyMap())
                    else -> Triple(404, "", emptyMap())
                }
            }
        assertEquals(
            listOf("Cover", "Chapter 1"),
            serverWith(fake)
                .epubs
                .of(7)
                .contents
                .map { it["label"] },
        )
    }
}
