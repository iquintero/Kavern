package com.iquintero.kavern.ui.grimmory

import com.iquintero.kavern.data.grimmory.GrimmoryBook
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which part a book opens at: where the reader left off, and the start for a book not begun or already finished. */
class StartPartTest {
    private fun book(
        type: String,
        progress: Float,
    ) = GrimmoryBook.from(mapOf("id" to 1, "primaryFileType" to type, "readProgress" to progress.toDouble()))!!

    @Test
    fun `a book not begun or already finished opens at the start`() {
        assertEquals(0, startPart(book("EPUB", 0f), 10))
        assertEquals(0, startPart(book("EPUB", 100f), 10))
        assertEquals(0, startPart(book("CBX", 100f), 10))
    }

    @Test
    fun `an EPUB opens in the part its share reaches`() {
        assertEquals(5, startPart(book("EPUB", 50f), 10))
        assertEquals(9, startPart(book("EPUB", 98f), 10))
    }

    @Test
    fun `a page was saved as how far the page it was on reaches, so the page before the share's end is where it opens`() {
        // Page 3 of 5 is sixty percent.
        assertEquals(2, startPart(book("CBX", 60f), 5))
        assertEquals(2, startPart(book("PDF", 60f), 5))
        assertEquals(0, startPart(book("PDF", 10f), 5))
    }

    @Test
    fun `a book without a part count opens at the start`() {
        assertEquals(0, startPart(book("PDF", 60f), 0))
    }
}
