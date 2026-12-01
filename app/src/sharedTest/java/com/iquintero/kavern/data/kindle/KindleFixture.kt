package com.iquintero.kavern.data.kindle

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.Deflater

/** Builds small KF8 files (AZW3) by hand, so that the reader is tested without a real, copyrighted book. */
internal object KindleFixture {
    fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())

    fun u32(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    /** A number as an index writes it: groups of 7 bits, the last one with the high bit set. */
    fun varint(v: Int): ByteArray {
        val groups = mutableListOf(v and 0x7F)
        var rest = v shr 7
        while (rest > 0) {
            groups += rest and 0x7F
            rest = rest shr 7
        }
        val bytes = groups.reversed().map { it.toByte() }.toByteArray()
        bytes[bytes.size - 1] = (bytes.last().toInt() or 0x80).toByte()
        return bytes
    }

    private fun concat(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> parts.forEach { out.write(it) } }.toByteArray()

    class Entry(
        val label: String,
        val tags: Map<Int, List<Int>>,
    )

    /** The records of an index: the header with its tag table, one data record, and one record of strings. */
    fun index(
        tagMasks: Map<Int, Int>,
        entries: List<Entry>,
        strings: List<String> = emptyList(),
    ): Pair<List<ByteArray>, Map<String, Int>> {
        val tagOrder = tagMasks.keys.sorted()
        val tagx =
            concat(
                "TAGX".toByteArray(),
                u32(12 + 4 * (tagOrder.size + 1)),
                u32(1),
            ) + tagOrder.flatMap { listOf(it, if (it == TAG_GEOMETRY) 2 else 1, tagMasks.getValue(it), 0) }.map { it.toByte() }.toByteArray() +
                byteArrayOf(0, 0, 0, 1)
        val header = ByteArray(HEADER_LENGTH)
        "INDX".toByteArray().copyInto(header)
        u32(HEADER_LENGTH).copyInto(header, 4)
        u32(1).copyInto(header, 24)
        u32(if (strings.isEmpty()) 0 else 1).copyInto(header, 52)
        val headerRecord = header + tagx

        val body = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        for (entry in entries) {
            offsets += HEADER_LENGTH + body.size()
            body.write(entry.label.length)
            body.write(entry.label.toByteArray())
            var control = 0
            for (tag in tagOrder) if (entry.tags.containsKey(tag)) control = control or tagMasks.getValue(tag)
            body.write(control)
            for (tag in tagOrder) entry.tags[tag]?.forEach { body.write(varint(it)) }
        }
        val data = ByteArray(HEADER_LENGTH)
        "INDX".toByteArray().copyInto(data)
        u32(HEADER_LENGTH).copyInto(data, 4)
        u32(HEADER_LENGTH + body.size()).copyInto(data, 20)
        u32(entries.size).copyInto(data, 24)
        val idxt = concat("IDXT".toByteArray(), *offsets.map { u16(it) }.toTypedArray())
        val dataRecord = data + body.toByteArray() + idxt

        val keys = mutableMapOf<String, Int>()
        val cncx = ByteArrayOutputStream()
        for (s in strings) {
            keys[s] = cncx.size()
            cncx.write(varint(s.toByteArray().size))
            cncx.write(s.toByteArray())
        }
        val records = mutableListOf(headerRecord, dataRecord)
        if (strings.isNotEmpty()) records += cncx.toByteArray()
        return records to keys
    }

    /** A FONT record holding [font], compressed and with its start scrambled with a key. */
    fun fontRecord(font: ByteArray): ByteArray {
        val key = byteArrayOf(0x5A, 0x3C, 0x11)
        val deflater = Deflater()
        deflater.setInput(font)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val chunk = ByteArray(1024)
        while (!deflater.finished()) compressed.write(chunk, 0, deflater.deflate(chunk))
        val data = compressed.toByteArray()
        for (i in data.indices.take(1040)) data[i] = (data[i].toInt() xor key[i % key.size].toInt()).toByte()
        val keyAt = 24
        val dataAt = keyAt + key.size
        return concat("FONT".toByteArray(), u32(font.size), u32(3), u32(dataAt), u32(key.size), u32(keyAt), key, data)
    }

    val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4, 5, 6)
    val FONT = "OTTO-pretend-font-bytes".toByteArray()

    private const val TAG_COUNT = 1
    private const val TAG_SELECTOR = 2
    private const val TAG_FILE = 3
    private const val TAG_GEOMETRY = 6

    /**
     * A book of two parts. The first is a skeleton with two fragments that split a word in two ("wor" and "ld"), the second a
     * skeleton with one; a link in the second part points at the start of the first fragment. It has a style sheet that uses the
     * image, a JPEG and a font, and a table of contents of three entries, the second inside the first.
     */
    fun book(
        encryption: Int = 0,
        version: Int = 8,
        compression: Int = 1,
    ): ByteBuffer {
        val css = "body { background: url(kindle:embed:0001?mime=image/jpeg) } @font-face { src: url(kindle:embed:0002) }"
        val skeleton0 = """<html><head><title>One</title><link rel="stylesheet" href="kindle:flow:0001?mime=text/css"/></head><body></body></html>"""
        val fragment0 = """<h1 aid="0A">One</h1><p>Hello wor"""
        val fragment1 = """ld</p><img src="kindle:embed:0001?mime=image/jpeg"/>"""
        val skeleton1 = """<html><head><title>Two</title><link rel="stylesheet" href="kindle:flow:0001?mime=text/css"/></head><body></body></html>"""
        val fragment2 = """<p>Back to <a href="kindle:pos:fid:0000:off:0000000000">the start</a>, or to <a href="kindle:pos:fid:0001:off:0000000000">half a word</a></p>"""

        val bodyAt0 = skeleton0.indexOf("</body>")
        val flow0 = StringBuilder()
        val skeletons = mutableListOf<Triple<Int, Int, Int>>()
        val fragments = mutableListOf<Triple<Int, Int, Int>>()
        var at = 0

        fun add(
            skeleton: String,
            parts: List<String>,
            insertAt: Int,
        ) {
            skeletons += Triple(at, skeleton.length, parts.size)
            flow0.append(skeleton)
            var insert = at + insertAt
            for (p in parts) {
                fragments += Triple(insert, p.length, skeletons.size - 1)
                flow0.append(p)
                insert += p.length
            }
            at = flow0.length
        }
        add(skeleton0, listOf(fragment0, fragment1), bodyAt0)
        add(skeleton1, listOf(fragment2), skeleton1.indexOf("</body>"))
        val flow0Length = flow0.length
        val text = flow0.toString().toByteArray() + css.toByteArray()

        val (skelRecords, _) =
            index(
                mapOf(TAG_COUNT to 1, TAG_GEOMETRY to 2),
                skeletons.mapIndexed { i, (start, length, count) -> Entry("SKEL%010d".format(i), mapOf(TAG_COUNT to listOf(count), TAG_GEOMETRY to listOf(start, length))) },
            )
        val (fragRecords, _) =
            index(
                mapOf(TAG_SELECTOR to 1, TAG_FILE to 2, TAG_GEOMETRY to 4),
                fragments.mapIndexed { i, (insert, length, file) ->
                    Entry(
                        "%010d".format(insert),
                        mapOf(
                            TAG_SELECTOR to listOf(0),
                            TAG_FILE to listOf(file),
                            TAG_GEOMETRY to listOf(0, length),
                        ),
                    )
                },
                listOf("selector"),
            )
        val (ncxRecords, keys) =
            index(
                mapOf(3 to 1, 6 to 2, 21 to 4),
                listOf(
                    Entry("00", mapOf(3 to listOf(0), 6 to listOf(0, 0))),
                    Entry("01", mapOf(3 to listOf(9), 6 to listOf(1, 0), 21 to listOf(0))),
                    Entry("02", mapOf(3 to listOf(21), 6 to listOf(2, 0))),
                ),
                listOf("Part One", "Half a word", "Part Two"),
            )

        val textRecords = text.toList().chunked(RECORD_SIZE).map { it.toByteArray() }
        val fdst = concat("FDST".toByteArray(), u32(12), u32(2), u32(0), u32(flow0Length), u32(flow0Length), u32(text.size))

        val r0 = ByteArray(16 + 264 + 16)
        u16(compression).copyInto(r0, 0)
        u32(text.size).copyInto(r0, 4)
        u16(textRecords.size).copyInto(r0, 8)
        u16(RECORD_SIZE).copyInto(r0, 10)
        u16(encryption).copyInto(r0, 12)
        "MOBI".toByteArray().copyInto(r0, 16)
        u32(264).copyInto(r0, 20)
        u32(65001).copyInto(r0, 28)
        u32(version).copyInto(r0, 36)

        // Record numbers: 0 header, text records, then the rest in the order below.
        var next = 1 + textRecords.size
        val fdstAt = next++
        val skelAt = next.also { next += skelRecords.size }
        val fragAt = next.also { next += fragRecords.size }
        val ncxAt = next.also { next += ncxRecords.size }
        val resourceAt = next
        u32(resourceAt).copyInto(r0, 108)
        u32(fdstAt).copyInto(r0, 192)
        u32(2).copyInto(r0, 196)
        u32(ncxAt).copyInto(r0, 244)
        u32(fragAt).copyInto(r0, 248)
        u32(skelAt).copyInto(r0, 252)

        val records = listOf(r0) + textRecords + listOf(fdst) + skelRecords + fragRecords + ncxRecords + listOf(JPEG, fontRecord(FONT))
        check(keys.isNotEmpty())
        return palm(records)
    }

    fun palm(records: List<ByteArray>): ByteBuffer {
        val header = ByteArray(78 + 8 * records.size + 2)
        u16(records.size).copyInto(header, 76)
        var offset = header.size
        records.forEachIndexed { i, r ->
            u32(offset).copyInto(header, 78 + 8 * i)
            offset += r.size
        }
        return ByteBuffer.wrap(concat(header, *records.toTypedArray()))
    }

    private const val HEADER_LENGTH = 192
    private const val RECORD_SIZE = 4096
}
