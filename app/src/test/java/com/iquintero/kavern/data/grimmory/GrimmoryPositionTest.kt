package com.iquintero.kavern.data.grimmory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where in a book the reader is, measured finely enough for a chapter read to count as more than one step. */
class GrimmoryPositionTest {
    private val part = """<html><body><p id="a">aaaaaaaaaa</p><p id="b">bbbbbbbbbb</p><div><p id="c">cccccccccc</p></div><p id="d">dddddddddd</p></body></html>"""

    @Test
    fun `an anchor by id is as far into the part as the text before it`() {
        assertEquals(0.0, fractionWithin(part, """id("a")"""), 0.001)
        assertEquals(0.25, fractionWithin(part, """id("b")"""), 0.001)
        assertEquals(0.75, fractionWithin(part, """id("d")"""), 0.001)
    }

    @Test
    fun `an anchor by element number counts the elements of the body, not the body itself`() {
        // body *: p#a, p#b, div, p#c, p#d
        assertEquals(0.25, fractionWithin(part, "idx:1"), 0.001)
        assertEquals(0.5, fractionWithin(part, "idx:2"), 0.001)
        assertEquals(0.5, fractionWithin(part, "idx:3"), 0.001)
    }

    @Test
    fun `an anchor that cannot be found, or no anchor or text, is the start of the part`() {
        assertEquals(0.0, fractionWithin(part, """id("missing")"""), 0.0)
        assertEquals(0.0, fractionWithin(part, "idx:99"), 0.0)
        assertEquals(0.0, fractionWithin(part, null), 0.0)
        assertEquals(0.0, fractionWithin(null, """id("a")"""), 0.0)
        assertEquals(0.0, fractionWithin("<body><img src='x'></body>", "idx:0"), 0.0)
    }

    @Test
    fun `how far down the element the reader was does not change which element it is`() {
        assertEquals(0.25, fractionWithin(part, "idx:1~0.4231"), 0.001)
        assertEquals(0.75, fractionWithin(part, """id("d")~0.9900"""), 0.001)
    }

    @Test
    fun `an id with quotes in it is found`() {
        assertEquals(0.5, fractionWithin("""<body><p id='x'>12345</p><p id='a"b'>12345</p></body>""", """id("a\"b")"""), 0.001)
    }

    @Test
    fun `parts are weighed by their size`() {
        val sizes = listOf(100L, 900L, 1000L)
        assertEquals(0.025, shareOfBook(0, 0.5, sizes, 3)!!, 0.0001)
        assertEquals(0.05, shareOfBook(1, 0.0, sizes, 3)!!, 0.0001)
        assertEquals(0.275, shareOfBook(1, 0.5, sizes, 3)!!, 0.0001)
        assertEquals(1.0, shareOfBook(2, 1.0, sizes, 3)!!, 0.0001)
    }

    @Test
    fun `reading a whole big part moves the position by that part's share, not by one equal step`() {
        val sizes = List(90) { 100L }.toMutableList().also { it[12] = 4_000L }
        val whole = shareOfBook(12, 1.0, sizes, 90)!! - shareOfBook(12, 0.0, sizes, 90)!!
        assertEquals(4_000.0 / sizes.sum(), whole, 0.0001)
    }

    @Test
    fun `without sizes every part counts the same`() {
        assertEquals(0.25, shareOfBook(1, 0.0, null, 4)!!, 0.0001)
        assertEquals(0.375, shareOfBook(1, 0.5, emptyList(), 4)!!, 0.0001)
        assertEquals(0.5, shareOfBook(1, 0.0, listOf(0L, 0L), 2)!!, 0.0001)
    }

    @Test
    fun `with nothing known there is no place`() {
        assertNull(shareOfBook(1, 0.0, null, null))
        assertNull(shareOfBook(1, 0.0, null, 0))
    }
}
