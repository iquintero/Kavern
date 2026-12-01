package com.iquintero.kavern.data.kindle

import java.io.IOException
import java.nio.ByteBuffer

/** A file that is not a book the app can read: not a Kindle KF8 file, protected by DRM, or damaged. */
internal class KindleException(
    message: String,
) : IOException(message)

/** Gives up on a file that cannot be read, with the reason. */
internal fun fail(message: String): Nothing = throw KindleException(message)

internal fun u16(
    b: ByteArray,
    o: Int,
): Int = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

internal fun u32(
    b: ByteArray,
    o: Int,
): Int = (u16(b, o) shl 16) or u16(b, o + 2)

/** A Palm database: numbered records in one file, which is what a MOBI or AZW3 file is made of. */
internal class PalmDatabase(
    private val data: ByteBuffer,
) {
    private val starts: IntArray

    val recordCount: Int

    init {
        if (data.limit() < HEADER) fail("Not a Kindle file")
        val head = ByteArray(HEADER)
        data.duplicate().get(head)
        recordCount = u16(head, COUNT_AT)
        if (recordCount < 2 || data.limit() < HEADER + recordCount * RECORD_INFO) fail("Not a Kindle file")
        val table = ByteArray(recordCount * RECORD_INFO)
        data.duplicate().position(HEADER).let { (it as ByteBuffer).get(table) }
        starts = IntArray(recordCount + 1) { if (it < recordCount) u32(table, it * RECORD_INFO) else data.limit() }
        if (starts.indices.any { it > 0 && (starts[it] < starts[it - 1] || starts[it] > data.limit()) }) fail("Damaged Kindle file")
    }

    /** The first [count] bytes of a record, for telling what a big record holds without copying it all. */
    fun head(
        index: Int,
        count: Int,
    ): ByteArray {
        if (index !in 0 until recordCount) fail("Missing record $index")
        val out = ByteArray(minOf(count, starts[index + 1] - starts[index]))
        data.duplicate().position(starts[index]).let { (it as ByteBuffer).get(out) }
        return out
    }

    fun record(index: Int): ByteArray {
        if (index !in 0 until recordCount) fail("Missing record $index")
        val out = ByteArray(starts[index + 1] - starts[index])
        data.duplicate().position(starts[index]).let { (it as ByteBuffer).get(out) }
        return out
    }

    private companion object {
        const val HEADER = 78
        const val COUNT_AT = 76
        const val RECORD_INFO = 8
    }
}

/** A buffer that grows as bytes are added and can be copied from its own end, as the LZ77 decoders need. */
internal class ByteSink(
    capacity: Int = 4096,
) {
    private var buffer = ByteArray(capacity)
    var size = 0
        private set

    private fun room(extra: Int) {
        if (size + extra > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + extra))
    }

    fun write(b: Int) {
        room(1)
        buffer[size++] = b.toByte()
    }

    fun write(
        bytes: ByteArray,
        from: Int = 0,
        length: Int = bytes.size - from,
    ) {
        room(length)
        System.arraycopy(bytes, from, buffer, size, length)
        size += length
    }

    fun copyBack(
        distance: Int,
        length: Int,
    ) {
        if (distance <= 0 || distance > size) fail("Damaged text")
        room(length)
        repeat(length) {
            buffer[size] = buffer[size - distance]
            size++
        }
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)
}

/** PalmDOC's LZ77: literals, runs of literals, back references, and a space joined to the next byte. */
internal fun palmDocDecompress(input: ByteArray): ByteArray {
    val out = ByteSink(input.size * 3)
    var i = 0
    while (i < input.size) {
        val c = input[i++].toInt() and 0xFF
        when {
            c == 0 || c in 0x09..0x7F -> out.write(c)
            c in 1..8 -> {
                val n = minOf(c, input.size - i)
                out.write(input, i, n)
                i += n
            }
            c >= 0xC0 -> {
                out.write(' '.code)
                out.write(c xor 0x80)
            }
            else -> {
                if (i >= input.size) fail("Damaged text")
                val pair = (c shl 8) or (input[i++].toInt() and 0xFF)
                out.copyBack((pair shr 3) and 0x7FF, (pair and 7) + 3)
            }
        }
    }
    return out.toByteArray()
}

/** The Huffman and dictionary compression some Kindle files use (HUFF and CDIC records). */
internal class HuffCdic(
    huff: ByteArray,
    cdics: List<ByteArray>,
) {
    private val codeLength = IntArray(256)
    private val terminal = BooleanArray(256)
    private val maxCode = LongArray(256)
    private val minCodeByLength = LongArray(33)
    private val maxCodeByLength = LongArray(33)
    private val slices = ArrayList<ByteArray>()
    private val raw = ArrayList<Boolean>()
    private val expanded = HashMap<Int, ByteArray>()

    init {
        if (huff.size < 24 || String(huff, 0, 4, Charsets.ISO_8859_1) != "HUFF") fail("Damaged Huffman table")
        val table1 = u32(huff, 8)
        val table2 = u32(huff, 12)
        for (i in 0 until 256) {
            val v = u32(huff, table1 + 4 * i).toLong() and MASK32
            val length = (v and 0x1F).toInt()
            val term = (v and 0x80) != 0L
            if (length == 0 || (length <= 8 && !term)) fail("Damaged Huffman table")
            codeLength[i] = length
            terminal[i] = term
            maxCode[i] = (((v shr 8) + 1) shl (32 - length)) - 1
        }
        for (length in 1..32) {
            val min = u32(huff, table2 + 8 * (length - 1)).toLong() and MASK32
            val max = u32(huff, table2 + 8 * (length - 1) + 4).toLong() and MASK32
            minCodeByLength[length] = min shl (32 - length)
            maxCodeByLength[length] = ((max + 1) shl (32 - length)) - 1
        }
        for (cdic in cdics) {
            if (cdic.size < 16 || String(cdic, 0, 4, Charsets.ISO_8859_1) != "CDIC") fail("Damaged dictionary")
            val phrases = u32(cdic, 8)
            val bits = u32(cdic, 12)
            val n = minOf(1 shl bits, phrases - slices.size)
            for (i in 0 until n) {
                val offset = u16(cdic, 16 + 2 * i)
                val length = u16(cdic, 16 + offset)
                slices += cdic.copyOfRange(18 + offset, 18 + offset + (length and 0x7FFF))
                raw += (length and 0x8000) != 0
            }
        }
    }

    private fun readLong(
        data: ByteArray,
        pos: Int,
    ): Long {
        var v = 0L
        for (k in 0 until 8) v = (v shl 8) or (if (pos + k < data.size) (data[pos + k].toLong() and 0xFF) else 0L)
        return v
    }

    private fun phrase(index: Int): ByteArray {
        if (index !in slices.indices) fail("Damaged dictionary")
        if (raw[index]) return slices[index]
        return expanded.getOrPut(index) { unpack(slices[index]) }
    }

    fun unpack(input: ByteArray): ByteArray {
        val out = ByteSink(input.size * 4)
        var bitsLeft = input.size * 8L
        var pos = 0
        var x = readLong(input, pos)
        var n = 32
        while (true) {
            if (n <= 0) {
                pos += 4
                x = readLong(input, pos)
                n += 32
            }
            val code = (x ushr n) and MASK32
            val top = (code ushr 24).toInt()
            var length = codeLength[top]
            var max = maxCode[top]
            if (!terminal[top]) {
                while (length < 32 && code < minCodeByLength[length]) length++
                max = maxCodeByLength[length]
            }
            n -= length
            bitsLeft -= length
            if (bitsLeft < 0) break
            val index = ((max - code) ushr (32 - length)).toInt()
            out.write(phrase(index))
        }
        return out.toByteArray()
    }

    private companion object {
        const val MASK32 = 0xFFFFFFFFL
    }
}

/** What one entry of an index holds: its label and, for each tag, the numbers that came with it. */
internal class IndexEntry(
    val label: String,
    val tags: Map<Int, List<Int>>,
)

/** An index of a Kindle file (skeletons, fragments or contents) and the strings its entries point into. */
internal class IndexData(
    val entries: List<IndexEntry>,
    val strings: Map<Int, String>,
)

/** A number in an index, whose last byte is the one with the high bit set. Returns the value and where it ended. */
internal fun readVarint(
    b: ByteArray,
    start: Int,
): Pair<Int, Int> {
    var value = 0
    var pos = start
    while (pos < b.size) {
        val x = b[pos++].toInt() and 0xFF
        value = (value shl 7) or (x and 0x7F)
        if (x and 0x80 != 0) return value to pos
    }
    fail("Damaged index")
}

/** Reads the index that starts at record [first]: its INDX records, the tag table, and the strings (CNCX) that follow. */
internal fun readIndex(
    palm: PalmDatabase,
    first: Int,
): IndexData {
    val head = palm.record(first)
    if (String(head, 0, 4, Charsets.ISO_8859_1) != "INDX") fail("Damaged index")
    val headerLength = u32(head, 4)
    val records = u32(head, 24)
    val stringRecords = u32(head, 52)
    if (String(head, headerLength, 4, Charsets.ISO_8859_1) != "TAGX") fail("Damaged index")
    val tagxLength = u32(head, headerLength + 4)
    val controlBytes = u32(head, headerLength + 8)
    val tags = (0 until (tagxLength - 12) / 4).map { i -> IntArray(4) { head[headerLength + 12 + 4 * i + it].toInt() and 0xFF } }

    val strings = HashMap<Int, String>()
    for (i in 0 until stringRecords) readStrings(palm.record(first + records + 1 + i), i * STRING_PAGE, strings)

    val entries = ArrayList<IndexEntry>()
    for (i in 0 until records) {
        val r = palm.record(first + 1 + i)
        if (String(r, 0, 4, Charsets.ISO_8859_1) != "INDX") fail("Damaged index")
        val idxt = u32(r, 20)
        val count = u32(r, 24)
        val offsets = IntArray(count + 1) { if (it < count) u16(r, idxt + 4 + 2 * it) else idxt }
        for (j in 0 until count) entries += readEntry(r.copyOfRange(offsets[j], offsets[j + 1]), tags, controlBytes)
    }
    return IndexData(entries, strings)
}

/** The strings of one CNCX record, each by where it starts (counting from [base]), as the entries of an index point at them. */
private fun readStrings(
    record: ByteArray,
    base: Int,
    into: MutableMap<Int, String>,
) {
    var p = 0
    while (p < record.size) {
        val (length, next) = runCatching { readVarint(record, p) }.getOrNull() ?: return
        if (length == 0) return
        into[base + p] = String(record, next, minOf(length, record.size - next), Charsets.UTF_8)
        p = next + length
    }
}

private fun readEntry(
    e: ByteArray,
    tags: List<IntArray>,
    controlByteCount: Int,
): IndexEntry {
    val labelLength = e[0].toInt() and 0xFF
    val label = String(e, 1, labelLength, Charsets.ISO_8859_1)
    val control = IntArray(controlByteCount) { e[1 + labelLength + it].toInt() and 0xFF }
    var p = 1 + labelLength + controlByteCount
    var controlIndex = 0

    class Wanted(
        val tag: Int,
        val perEntry: Int,
        val totalBytes: Int?,
        val count: Int,
    )
    val wanted = ArrayList<Wanted>()
    for ((tag, perEntry, mask, end) in tags) {
        if (end and 1 != 0) {
            controlIndex++
        } else {
            val v = control[controlIndex] and mask
            if (v == mask && Integer.bitCount(mask) > 1) {
                val (total, next) = readVarint(e, p)
                p = next
                wanted += Wanted(tag, perEntry, total, 0)
            } else if (v != 0) {
                wanted += Wanted(tag, perEntry, null, if (v == mask) 1 else v shr Integer.numberOfTrailingZeros(mask))
            }
        }
    }
    val values = LinkedHashMap<Int, List<Int>>()
    for (w in wanted) {
        val list = ArrayList<Int>()
        if (w.totalBytes != null) {
            val stop = p + w.totalBytes
            while (p < stop) {
                val (v, next) = readVarint(e, p)
                list += v
                p = next
            }
        } else {
            repeat(w.count * w.perEntry) {
                val (v, next) = readVarint(e, p)
                list += v
                p = next
            }
        }
        values[w.tag] = list
    }
    return IndexEntry(label, values)
}

private const val STRING_PAGE = 0x10000
