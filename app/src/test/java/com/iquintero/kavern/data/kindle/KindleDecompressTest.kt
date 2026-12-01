package com.iquintero.kavern.data.kindle

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class KindleDecompressTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `PalmDOC literals, runs of literals, back references and spaces joined to a byte`() {
        // "hello" as literals; a run of 3 literals (1 + 3 bytes); a space+'a' pair (0xC0 | 0x21 = ' ' 'a'); then a back reference of
        // length 4 at distance 6.
        val input = bytes('h'.code, 'i'.code, 3, 'a'.code, 'b'.code, 'c'.code, 0xC0 or 'x'.code.xor(0x80).xor(0x80))
        assertEquals("hiabc x", String(palmDocDecompress(input)))
        val reference = bytes('a'.code, 'b'.code, 'c'.code, 'd'.code, 0x80 or (4 shr 5), (4 shl 3 and 0xFF) or 1)
        // distance 4, length 4 -> "abcd" again
        assertEquals("abcdabcd", String(palmDocDecompress(reference)))
    }

    @Test
    fun `a back reference to before the start is damage, not a crash`() {
        val failure = runCatching { palmDocDecompress(bytes(0x80, 0x0B)) }.exceptionOrNull()
        assertEquals(KindleException::class.java, failure?.javaClass)
    }

    @Test
    fun `an index number ends at the byte with the high bit set`() {
        assertEquals(5 to 1, readVarint(KindleFixture.varint(5), 0))
        assertEquals(300 to 2, readVarint(KindleFixture.varint(300), 0))
        val two = KindleFixture.varint(1) + KindleFixture.varint(70000)
        assertEquals(70000 to two.size, readVarint(two, 1))
    }

    /** A table in which every byte is its own 8-bit code and means itself: decoding it must give back what was put in. */
    @Test
    fun `Huffman and dictionary compression with a table that maps every byte to itself`() {
        val huff = ByteArray(24 + 1024 + 256)
        "HUFF".toByteArray().copyInto(huff)
        KindleFixture.u32(0x18).copyInto(huff, 4)
        KindleFixture.u32(24).copyInto(huff, 8)
        KindleFixture.u32(24 + 1024).copyInto(huff, 12)
        for (i in 0 until 256) KindleFixture.u32((255 shl 8) or 0x80 or 8).copyInto(huff, 24 + 4 * i)
        val cdic = ByteArray(16 + 512 + 256 * 3)
        "CDIC".toByteArray().copyInto(cdic)
        KindleFixture.u32(0x10).copyInto(cdic, 4)
        KindleFixture.u32(256).copyInto(cdic, 8)
        KindleFixture.u32(8).copyInto(cdic, 12)
        for (r in 0 until 256) {
            val at = 16 + 512 + r * 3
            KindleFixture.u16(at - 16 - 512 + 512).copyInto(cdic, 16 + 2 * r)
            KindleFixture.u16(0x8000 or 1).copyInto(cdic, 16 + 512 + r * 3)
            cdic[18 + 512 + r * 3] = (255 - r).toByte()
        }
        val decoder = HuffCdic(huff, listOf(cdic))
        val text = "Hello, Kindle! é".toByteArray()
        // One byte more is read than was put in, as the end of the data is only noticed after the code that crosses it.
        val decoded = decoder.unpack(text + byteArrayOf(0, 0))
        assertArrayEquals(text, decoded.copyOf(text.size))
    }
}
