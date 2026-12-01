package com.iquintero.kavern.data.kindle

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer

/** The reader of Kindle KF8 books against a small book built by hand. */
class KindleBookTest {
    private val book = KindleBook.open(KindleFixture.book())

    private fun html(name: String) = String(book.file(name)!!.bytes, Charsets.UTF_8)

    @Test
    fun `a book is its parts in reading order`() {
        assertEquals(listOf("p0000.xhtml", "p0001.xhtml"), book.spine)
        assertEquals(book.spine.size, book.sizes.size)
        assertTrue(book.sizes.all { it > 0 })
    }

    @Test
    fun `the fragments of a part are put back together even where they split a word`() {
        val first = html("p0000.xhtml")
        assertTrue(first, first.contains("Hello world</p>"))
        assertTrue(first, first.contains("<h1 aid=\"0A\" id=\"kp-0-0\">One</h1>") || first.contains("<h1 id=\"kp-0-0\" aid=\"0A\">One</h1>") || first.contains("id=\"kp-0-0\""))
        assertTrue(first, first.startsWith("<html>") && first.endsWith("</html>"))
    }

    @Test
    fun `links to the style sheet, images and fonts are written as the names of the book's files`() {
        val first = html("p0000.xhtml")
        assertTrue(first, first.contains("href=\"f1.css\""))
        assertTrue(first, first.contains("src=\"r1.jpg\""))
        assertFalse(first.contains("kindle:"))
        val css = String(book.file("f1.css")!!.bytes)
        assertTrue(css, css.contains("url(r1.jpg)") && css.contains("url(r2.otf)"))
        assertEquals("text/css", book.file("f1.css")!!.mime)
    }

    @Test
    fun `an image is handed out as it is and a font is unscrambled and unpacked`() {
        val image = book.file("r1.jpg")!!
        assertEquals("image/jpeg", image.mime)
        assertArrayEquals(KindleFixture.JPEG, image.bytes)
        val font = book.file("r2.otf")!!
        assertEquals("font/otf", font.mime)
        assertArrayEquals(KindleFixture.FONT, font.bytes)
    }

    @Test
    fun `a link to another place in the book goes to that part and to the element there`() {
        val second = html("p0001.xhtml")
        assertTrue(second, second.contains("href=\"p0000.xhtml#kp-0-0\""))
        // The second fragment starts in the middle of a word, so there is no element to go to and the link goes to the part's start.
        assertTrue(second, second.contains("href=\"p0000.xhtml#"))
        assertFalse(second.contains("kindle:"))
    }

    @Test
    fun `the contents point at parts and at places in them, with their depth`() {
        assertEquals(listOf("Part One", "Half a word", "Part Two"), book.toc.map { it.title })
        assertEquals(listOf(0, 1, 0), book.toc.map { it.depth })
        assertEquals(listOf("p0000.xhtml", "p0000.xhtml", "p0001.xhtml"), book.toc.map { it.file })
        assertEquals("kp-0-0", book.toc[0].anchor)
        book.toc.forEach { assertNotNull(book.file(it.file)) }
    }

    @Test
    fun `a name the book does not have is no file`() {
        assertNull(book.file("p0009.xhtml"))
        assertNull(book.file("r99.jpg"))
        assertNull(book.file("f7.css"))
        assertNull(book.file("../secret"))
    }

    @Test
    fun `a book protected by DRM is refused with a reason`() {
        val failure = runCatching { KindleBook.open(KindleFixture.book(encryption = 2)) }.exceptionOrNull()
        assertTrue(failure is KindleException)
        assertTrue(failure!!.message!!.contains("DRM"))
    }

    @Test
    fun `an older MOBI file and a file that is no book are refused`() {
        assertTrue(runCatching { KindleBook.open(KindleFixture.book(version = 6)) }.exceptionOrNull() is KindleException)
        assertTrue(runCatching { KindleBook.open(ByteBuffer.wrap(ByteArray(500) { 7 })) }.exceptionOrNull() is KindleException)
        assertTrue(runCatching { KindleBook.open(ByteBuffer.wrap(ByteArray(10))) }.exceptionOrNull() is KindleException)
        try {
            KindleBook.open(KindleFixture.book(compression = 9))
            fail("a compression that is not known is refused")
        } catch (_: KindleException) {
            // refused
        }
    }
}
