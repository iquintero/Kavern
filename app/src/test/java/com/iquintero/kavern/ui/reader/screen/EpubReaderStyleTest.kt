package com.iquintero.kavern.ui.reader.screen

import com.iquintero.kavern.core.storage.ReaderThemeMode
import com.iquintero.kavern.domain.model.ReaderTocItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class EpubReaderStyleTest {
    private val settings =
        ReaderCssSettings(
            fontFaceCss = "@font-face{font-family:Serif}",
            fontFamily = "Serif",
            fontSize = 18f,
            lineHeight = 1.5f,
            paddingPx = 40f,
            textAlignCss = "justify",
            backgroundColor = "#121212",
            textColor = "#E0E0E0",
            paged = false,
        )

    @Test
    fun `reader css carries the font, sizes, alignment and theme`() {
        val css = readerCss(settings)
        assertTrue(css.contains("@font-face{font-family:Serif}"))
        assertTrue(css.contains("font-family: 'Serif' !important"))
        assertTrue(css.contains("font-size: 18.0px !important"))
        assertTrue(css.contains("line-height: 1.5 !important"))
        assertTrue(css.contains("text-align: justify !important"))
        assertTrue(css.contains("background: #121212 !important"))
        assertTrue(css.contains("color: #E0E0E0 !important"))
    }

    @Test
    fun `top and bottom padding are half the side padding`() {
        val css = readerCss(settings)
        assertTrue(css.contains("padding-left: 40.0px !important"))
        assertTrue(css.contains("padding-right: 40.0px !important"))
        assertTrue(css.contains("padding-top: 20.0px !important"))
        assertTrue(css.contains("padding-bottom: 20.0px !important"))
    }

    @Test
    fun `reader css keeps the book's page box and links out of the layout`() {
        val css = readerCss(settings)
        assertTrue(css.contains(bookContentLayoutCss("justify")))
        assertTrue(css.contains("pointer-events: none"))
    }

    @Test
    fun `code wraps only in paged mode`() {
        assertFalse(readerCss(settings).contains("pre-wrap"))
        assertTrue(readerCss(settings.copy(paged = true)).contains("white-space: pre-wrap !important"))
    }

    @Test
    fun `every theme has a distinct readable colour pair`() {
        val pairs = ReaderThemeMode.entries.map { themeColorsFor(it) }
        assertEquals(ReaderThemeMode.entries.size, pairs.size)
        pairs.forEach { (background, text) ->
            assertTrue(background.matches(Regex("#[0-9A-F]{6}")))
            assertTrue(text.matches(Regex("#[0-9A-F]{6}")))
            assertFalse(background == text)
        }
        assertEquals(pairs.size, pairs.toSet().size)
    }

    @Test
    fun `scroll anchor script reports both position formats the restore script understands`() {
        assertTrue(EPUB_SCROLL_ANCHOR_JS.contains("'idx:' + raw.indexOf(best)"))
        assertTrue(EPUB_SCROLL_ANCHOR_JS.contains("'id(\\\"' + best.id"))
        assertNotNull(EPUB_SCROLL_ANCHOR_JS.trim().takeIf { it.startsWith("(function()") && it.endsWith("})();") })
    }

    @Test
    fun `page text joins the position and the page title`() {
        assertEquals("Chapter 3 / 10 – Intro", pageText(2, 10, "Intro", "Chapter"))
        assertEquals("Chapter 3 / 10", pageText(2, 10, null, "Chapter"))
        assertEquals("Chapter 3 / 10", pageText(2, 10, "  ", "Chapter"))
        assertEquals("Intro", pageText(0, 0, "Intro", "Chapter"))
        assertEquals("", pageText(0, 0, null, "Chapter"))
    }

    @Test
    fun `the part of a book is named by its contents, not by the number of the file it is in`() {
        val toc = listOf(ReaderTocItem("Cover", 0), ReaderTocItem("Credits", 1), ReaderTocItem("One", 3), ReaderTocItem("Two", 5), ReaderTocItem("Two, later", 5, "x"))
        assertEquals("Cover", tocTitleAt(toc, 0))
        assertEquals("Credits", tocTitleAt(toc, 2))
        assertEquals("One", tocTitleAt(toc, 3))
        assertEquals("Two", tocTitleAt(toc, 9))
        assertEquals(null, tocTitleAt(emptyList(), 4))
        assertEquals(null, tocTitleAt(listOf(ReaderTocItem("Late", 4)), 2))
        assertEquals(45, bookPercent(4, 10, 0.5f))
        assertEquals(0, bookPercent(0, 0, 1f))
        assertEquals(100, bookPercent(9, 10, 1f))
    }

    @Test
    fun `time left is formatted with one decimal, and is absent without an estimate`() {
        assertEquals("Time left: 2.8 h", formatTimeLeft("Time left", 2.76f, Locale.US))
        assertEquals("Time left: 0.5 h", formatTimeLeft("Time left", 0.5, Locale.US))
        assertEquals("Time left: 2,8 h", formatTimeLeft("Time left", 2.8f, Locale.GERMANY))
        assertEquals(null, formatTimeLeft("Time left", null))
    }

    @Test
    fun selectionIsInverseVideoOnlyWhenAsked() {
        val on = readerCss(settings.copy(solidSelection = true))
        assertTrue(on, on.contains("::selection { background: #E0E0E0 !important; color: #121212 !important; }"))
        assertFalse(readerCss(settings).contains("::selection"))
    }

    @Test
    fun `scroll mode adds the top and bottom margin to the page padding`() {
        val css = readerCss(settings.copy(verticalPaddingPx = 30f))

        // Half the side padding (20) plus the extra 30.
        assertTrue(css.contains("padding-top: 50.0px !important"))
        assertTrue(css.contains("padding-bottom: 50.0px !important"))
    }

    @Test
    fun `paged mode leaves the margin to the page size, not the css`() {
        val css = readerCss(settings.copy(paged = true, verticalPaddingPx = 30f))

        assertTrue(css.contains("padding-top: 20.0px !important"))
    }

    @Test
    fun `a negative margin never makes the css padding negative`() {
        val css = readerCss(settings.copy(verticalPaddingPx = -30f))

        // Half the side padding is 20, so 20 - 30 would be below zero.
        assertTrue(css.contains("padding-top: 0.0px !important"))
        assertTrue(css.contains("padding-bottom: 0.0px !important"))
    }
}
