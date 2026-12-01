package com.iquintero.kavern.data.kindle

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.TreeSet
import java.util.zip.Inflater

/** A file of a book: what it is called inside the book, what it holds and what kind of file it is. */
internal class KindleFile(
    val bytes: ByteArray,
    val mime: String,
)

/** An entry of a book's table of contents, pointing at a part and, where it can, at a place inside it. */
internal class KindleTocEntry(
    val title: String,
    val file: String,
    val anchor: String?,
    val depth: Int,
)

/**
 * A Kindle KF8 book (AZW3), taken apart into what an EPUB would hold: its parts as XHTML, a style sheet or two, images and
 * fonts, and a table of contents. The files are named `p0000.xhtml`, `r12.jpg` and `f3.css`, and the links between them are
 * written to those names, so that the reader can treat the book like any EPUB.
 */
internal class KindleBook private constructor(
    private val palm: PalmDatabase,
    private val parts: List<ByteArray>,
    private val flows: List<ByteArray?>,
    private val resourceStart: Int,
    private val text: Charset,
    val toc: List<KindleTocEntry>,
) {
    /** The parts, in reading order. */
    val spine: List<String> = parts.indices.map { partName(it) }

    /** How big each part is, for weighing how far into the book a place is. */
    val sizes: List<Long> = parts.map { it.size.toLong() }

    private val fontCache = HashMap<Int, KindleFile?>()

    fun file(name: String): KindleFile? {
        PART.matchEntire(name)?.let { return parts.getOrNull(it.groupValues[1].toInt())?.let { bytes -> KindleFile(bytes, XHTML) } }
        FLOW.matchEntire(name)?.let { match ->
            val bytes = flows.getOrNull(match.groupValues[1].toInt()) ?: return null
            return KindleFile(rewrite(bytes, text), if (match.groupValues[2] == "svg") SVG else CSS)
        }
        RESOURCE.matchEntire(name)?.let { match -> return resource(match.groupValues[1].toInt()) }
        return null
    }

    private fun resource(index: Int): KindleFile? {
        if (index < 1) return null
        val record = resourceStart + index - 1
        if (record >= palm.recordCount) return null
        val head = palm.head(record, SNIFF)
        return when {
            head.startsWith(JPEG) -> KindleFile(palm.record(record), "image/jpeg")
            head.startsWith(PNG) -> KindleFile(palm.record(record), "image/png")
            head.startsWith(GIF) -> KindleFile(palm.record(record), "image/gif")
            head.startsWith("<svg".toByteArray()) || head.startsWith("<?xml".toByteArray()) -> KindleFile(palm.record(record), SVG)
            head.startsWith("FONT".toByteArray()) -> synchronized(fontCache) { fontCache.getOrPut(index) { decodeFont(palm.record(record)) } }
            else -> null
        }
    }

    /** Rewrites the `kindle:` links inside a style sheet (the fonts and images it uses) to the names the book's files have. */
    private fun rewrite(
        bytes: ByteArray,
        charset: Charset,
    ): ByteArray {
        val plain = String(bytes, charset)
        val changed =
            LINK.replace(plain) { match ->
                match.groupValues[3].takeIf { it.isNotEmpty() }?.let { resourceName(it.fromBase32()) }
                    ?: match.groupValues[4].takeIf { it.isNotEmpty() }?.let { flowName(it.fromBase32()) }
                    ?: match.value
            }
        return changed.toByteArray(Charsets.UTF_8)
    }

    private fun resourceName(index: Int): String = "r$index.${extensionOf(resourceOrNull(index)?.mime)}"

    private fun flowName(index: Int): String = "f$index.${if (flows.getOrNull(index)?.isSvg() == true) "svg" else "css"}"

    private fun resourceOrNull(index: Int): KindleFile? = runCatching { resource(index) }.getOrNull()

    companion object {
        private val PART = Regex("""p(\d{4})\.xhtml""")
        private val FLOW = Regex("""f(\d+)\.(css|svg)""")
        private val RESOURCE = Regex("""r(\d+)\.\w+""")
        private val LINK =
            Regex("""kindle:(?:pos:fid:([0-9A-V]+):off:([0-9A-V]+)|embed:([0-9A-V]+)(?:\?mime=[^"'\s<>)]*)?|flow:([0-9A-V]+)(?:\?mime=[^"'\s<>)]*)?)""")
        private val POSITION = Regex("""kindle:pos:fid:([0-9A-V]+):off:([0-9A-V]+)""")
        private val ID_ATTRIBUTE = Regex("""\sid\s*=\s*(["'])(.*?)\1""")
        private const val XHTML = "application/xhtml+xml"
        private const val CSS = "text/css"
        private const val SVG = "image/svg+xml"
        private const val SNIFF = 16
        private const val NONE = -1
        private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        private val GIF = "GIF8".toByteArray()

        private fun partName(index: Int) = "p%04d.xhtml".format(index)

        private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

        private fun ByteArray.isSvg(): Boolean {
            val start = String(this, 0, minOf(size, 200), Charsets.ISO_8859_1).trimStart()
            return start.startsWith("<svg") || (start.startsWith("<?xml") && start.contains("<svg"))
        }

        private fun String.fromBase32(): Int = fold(0) { acc, c -> acc * 32 + Character.digit(c, 32) }

        private fun extensionOf(mime: String?) =
            when (mime) {
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "image/gif" -> "gif"
                SVG -> "svg"
                "font/ttf" -> "ttf"
                "font/otf" -> "otf"
                else -> "bin"
            }

        /** Reads a KF8 book from the bytes of an AZW3 file. */
        fun open(data: ByteBuffer): KindleBook {
            val palm = PalmDatabase(data)
            val r0 = palm.record(0)
            if (r0.size < MIN_HEADER || String(r0, MOBI_AT, 4, Charsets.ISO_8859_1) != "MOBI") fail("Not a Kindle book")
            if (u32(r0, VERSION_AT) < KF8) fail("This Kindle file is an older format (MOBI 6), which is not supported")
            if (u16(r0, ENCRYPTION_AT) != 0) fail("This Kindle book is protected by DRM and cannot be opened")
            val charset = if (u32(r0, ENCODING_AT) == UTF8) Charsets.UTF_8 else charset("windows-1252")
            val raw = readText(palm, r0)

            val flowRanges = readFlows(palm, u32(r0, FDST_AT))
            val flow0 = String(raw, flowRanges.first().first, flowRanges.first().second - flowRanges.first().first, Charsets.ISO_8859_1)

            val skeletons = readIndex(palm, u32(r0, SKEL_AT)).entries
            val fragmentIndex = readIndex(palm, u32(r0, FRAG_AT))
            val toc = u32(r0, NCX_AT).takeIf { it != NONE }?.let { runCatching { readIndex(palm, it) }.getOrNull() }
            val tocTargets = toc?.entries?.map { entry -> entry.tags[POSITION_TAG]?.takeIf { it.size >= 2 }?.let { it[0] to it[1] } }.orEmpty()

            val fragments = fragmentIndex.entries.map { Fragment(it.label.toInt(), it.tags[FILE_TAG]?.first() ?: 0, it.tags[GEOMETRY_TAG]?.get(1) ?: 0) }

            // Every place that a link or the contents point at, so that the element there can be given an id to go to.
            val targets = HashMap<Int, TreeSet<Int>>()
            POSITION.findAll(flow0).forEach { targets.getOrPut(it.groupValues[1].fromBase32()) { TreeSet() } += it.groupValues[2].fromBase32() }
            tocTargets.filterNotNull().forEach { (fid, off) -> targets.getOrPut(fid) { TreeSet() } += off }

            val anchors = HashMap<Pair<Int, Int>, String>()
            val merged = ArrayList<String>()
            var fragment = 0
            for (skeleton in skeletons) {
                val start = skeleton.tags[GEOMETRY_TAG]?.get(0) ?: fail("Damaged book")
                val length = skeleton.tags[GEOMETRY_TAG]?.get(1) ?: fail("Damaged book")
                var html = flow0.substring(start, start + length)
                var pointer = start + length
                val pieces = ArrayList<Piece>()
                repeat(skeleton.tags[COUNT_TAG]?.first() ?: 0) {
                    val f = fragments.getOrNull(fragment) ?: fail("Damaged book")
                    val slice = flow0.substring(pointer, pointer + f.length)
                    pointer += f.length
                    val at = f.insert - start
                    if (at !in 0..html.length) fail("Damaged book")
                    // The places that later fragments are put are counted in the part as it grows, so the part is put together first
                    // and nothing is added to it until it is whole.
                    pieces.forEach { it.makeRoomAt(at, slice.length) }
                    html = html.substring(0, at) + slice + html.substring(at)
                    pieces += Piece(fragment, at, slice.length)
                    fragment++
                }
                val places = pieces.flatMap { piece -> targets[piece.fragment].orEmpty().map { off -> Triple(piece.fragment, off, piece.positionOf(off)) } }
                merged += injectIds(html, places.sortedByDescending { it.third }, anchors)
            }
            val fileOf = fragments.map { it.file }

            val flows =
                flowRanges.mapIndexed { i, (from, to) ->
                    if (i == 0) null else raw.copyOfRange(from, to)
                }
            val book = BookParts(palm, u32(r0, RESOURCE_AT), flows, charset)
            val rewritten =
                merged.map { part ->
                    LINK
                        .replace(part) { match ->
                            when {
                                match.groupValues[1].isNotEmpty() -> {
                                    val fid = match.groupValues[1].fromBase32()
                                    val off = match.groupValues[2].fromBase32()
                                    val file = fileOf.getOrNull(fid) ?: 0
                                    partName(file) + (anchors[fid to off]?.let { "#$it" } ?: "")
                                }
                                match.groupValues[3].isNotEmpty() -> book.resourceName(match.groupValues[3].fromBase32())
                                else -> book.flowName(match.groupValues[4].fromBase32())
                            }
                        }.toByteArray(Charsets.ISO_8859_1)
                }
            val parts = rewritten.map { if (charset == Charsets.UTF_8) it else String(it, charset).toByteArray(Charsets.UTF_8) }

            val entries = ArrayList<KindleTocEntry>()
            toc?.let { index ->
                val depthOf = index.entries.map { it.tags[PARENT_TAG]?.firstOrNull() }
                index.entries.forEachIndexed { i, entry ->
                    val title =
                        entry.tags[TITLE_TAG]
                            ?.firstOrNull()
                            ?.let { index.strings[it] }
                            ?.trim()
                            .orEmpty()
                    val target = tocTargets.getOrNull(i)
                    if (title.isEmpty() || target == null) return@forEachIndexed
                    var depth = 0
                    var parent = depthOf.getOrNull(i)
                    while (parent != null && depth < MAX_DEPTH) {
                        depth++
                        parent = depthOf.getOrNull(parent)
                    }
                    entries += KindleTocEntry(title, partName(fileOf.getOrNull(target.first) ?: 0), anchors[target], depth)
                }
            }
            return KindleBook(palm, parts, flows, u32(r0, RESOURCE_AT), charset, entries)
        }

        /** The names a book's links are rewritten to, which need the resources and flows to say what they are. */
        private class BookParts(
            val palm: PalmDatabase,
            val resourceStart: Int,
            val flows: List<ByteArray?>,
            val charset: Charset,
        ) {
            fun resourceName(index: Int): String {
                val record = resourceStart + index - 1
                val head = runCatching { palm.head(record, SNIFF) }.getOrNull() ?: return "r$index.bin"
                val mime =
                    when {
                        head.startsWith(JPEG) -> "image/jpeg"
                        head.startsWith(PNG) -> "image/png"
                        head.startsWith(GIF) -> "image/gif"
                        head.startsWith("<svg".toByteArray()) || head.startsWith("<?xml".toByteArray()) -> SVG
                        head.startsWith("FONT".toByteArray()) -> runCatching { decodeFont(palm.record(record))?.mime }.getOrNull()
                        else -> null
                    }
                return "r$index.${extensionOf(mime)}"
            }

            fun flowName(index: Int): String = "f$index.${if (flows.getOrNull(index)?.isSvg() == true) "svg" else "css"}"
        }

        private class Fragment(
            val insert: Int,
            val file: Int,
            val length: Int,
        )

        /** Where a fragment ended up in its part, and the fragments put inside it, which push what comes after them along. */
        private class Piece(
            val fragment: Int,
            var start: Int,
            var length: Int,
        ) {
            private val inside = ArrayList<Pair<Int, Int>>()

            fun makeRoomAt(
                at: Int,
                size: Int,
            ) {
                if (at <= start) {
                    start += size
                } else if (at < start + length) {
                    inside += (at - start) to size
                    length += size
                }
            }

            fun positionOf(offset: Int): Int = start + offset + inside.filter { it.first <= offset }.sumOf { it.second }
        }

        /**
         * Puts an id on the element at each of [places] (fragment, offset in it, position in [html]) that has none, and notes the id
         * each one has. The places are given last first, so that adding an id does not move the ones still to come.
         */
        private fun injectIds(
            html: String,
            places: List<Triple<Int, Int, Int>>,
            anchors: MutableMap<Pair<Int, Int>, String>,
        ): String {
            var text = html
            for ((fragment, offset, position) in places) {
                val tag = elementAt(text, position)
                val existing = tag?.let { ID_ATTRIBUTE.find(text.substring(it.first, it.second))?.groupValues?.get(2) }
                if (existing != null) {
                    anchors[fragment to offset] = existing
                } else if (tag != null) {
                    val id = "kp-$fragment-$offset"
                    val nameEnd = (tag.first + 1 until tag.second).firstOrNull { text[it].isWhitespace() || text[it] == '/' } ?: tag.second
                    text = text.substring(0, nameEnd) + " id=\"$id\"" + text.substring(nameEnd)
                    anchors[fragment to offset] = id
                }
            }
            return text
        }

        /** The start tag at [position], or the nearest one before it, as where it opens and where it closes; null when there is none. */
        private fun elementAt(
            text: String,
            position: Int,
        ): Pair<Int, Int>? {
            var open = if (position in text.indices && text[position] == '<') position else text.lastIndexOf('<', minOf(position, text.length - 1))
            while (open in text.indices && text.length > open + 1 && !text[open + 1].isLetter()) open = text.indexOf('<', open + 1)
            val close = if (open in text.indices) text.indexOf('>', open) else -1
            return if (close < 0) null else open to close
        }

        private fun readFlows(
            palm: PalmDatabase,
            record: Int,
        ): List<Pair<Int, Int>> {
            val fdst = palm.record(record)
            if (String(fdst, 0, 4, Charsets.ISO_8859_1) != "FDST") fail("Damaged book")
            val start = u32(fdst, 4)
            return (0 until u32(fdst, 8)).map { u32(fdst, start + 8 * it) to u32(fdst, start + 8 * it + 4) }
        }

        private fun readText(
            palm: PalmDatabase,
            r0: ByteArray,
        ): ByteArray {
            val compression = u16(r0, 0)
            val records = u16(r0, TEXT_RECORDS_AT)
            val flags = if (u32(r0, HEADER_LENGTH_AT) >= EXTRA_FLAGS_MIN_HEADER) u32(r0, EXTRA_FLAGS_AT) else 0
            val huff =
                if (compression == HUFF_CDIC) {
                    val first = u32(r0, HUFF_AT)
                    HuffCdic(palm.record(first), (1 until u32(r0, HUFF_COUNT_AT)).map { palm.record(first + it) })
                } else {
                    null
                }
            val out = ByteSink(u32(r0, TEXT_LENGTH_AT).coerceIn(0, MAX_TEXT))
            for (i in 1..records) {
                val record = palm.record(i)
                val body = record.copyOf(contentEnd(record, flags))
                when (compression) {
                    1 -> out.write(body)
                    2 -> out.write(palmDocDecompress(body))
                    HUFF_CDIC -> out.write(huff!!.unpack(body))
                    else -> fail("Unknown compression $compression")
                }
            }
            return out.toByteArray()
        }

        /** Where the text of a record ends: the extra data a record carries after it is described by flags, each ending in its own size. */
        private fun contentEnd(
            record: ByteArray,
            flags: Int,
        ): Int {
            var end = record.size
            for (bit in 1..FLAG_BITS) {
                if (flags and (1 shl bit) == 0) continue
                var size = 0
                var shift = 0
                var p = end - 1
                while (p >= 0) {
                    val x = record[p--].toInt() and 0xFF
                    size = size or ((x and 0x7F) shl shift)
                    shift += 7
                    if (x and 0x80 != 0) break
                }
                end -= size
            }
            if (flags and 1 != 0 && end > 0) end -= (record[end - 1].toInt() and 3) + 1
            return end.coerceAtLeast(0)
        }

        /** A font record: the font, maybe compressed and maybe with its start scrambled with a key. */
        private fun decodeFont(record: ByteArray): KindleFile? {
            if (record.size < FONT_HEADER) return null
            val flags = u32(record, 8)
            val start = u32(record, 12)
            val keyLength = u32(record, 16)
            val keyStart = u32(record, 20)
            if (start !in 0..record.size) return null
            var data = record.copyOfRange(start, record.size)
            if (flags and 2 != 0 && keyLength > 0 && keyStart + keyLength <= record.size) {
                val key = record.copyOfRange(keyStart, keyStart + keyLength)
                for (i in 0 until minOf(data.size, SCRAMBLED)) data[i] = (data[i].toInt() xor key[i % keyLength].toInt()).toByte()
            }
            if (flags and 1 != 0) {
                val inflater = Inflater()
                inflater.setInput(data)
                val out = ByteSink(u32(record, 4).coerceIn(1024, MAX_TEXT))
                val chunk = ByteArray(8192)
                while (!inflater.finished()) {
                    val n = inflater.inflate(chunk)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    out.write(chunk, 0, n)
                }
                inflater.end()
                data = out.toByteArray()
            }
            val mime = if (data.size > 4 && String(data, 0, 4, Charsets.ISO_8859_1) == "OTTO") "font/otf" else "font/ttf"
            return KindleFile(data, mime)
        }

        private const val MOBI_AT = 16
        private const val MIN_HEADER = 264
        private const val VERSION_AT = 36
        private const val KF8 = 8
        private const val ENCRYPTION_AT = 12
        private const val ENCODING_AT = 28
        private const val UTF8 = 65001
        private const val TEXT_LENGTH_AT = 4
        private const val TEXT_RECORDS_AT = 8
        private const val HEADER_LENGTH_AT = 20
        private const val EXTRA_FLAGS_MIN_HEADER = 228
        private const val EXTRA_FLAGS_AT = 240
        private const val FLAG_BITS = 15
        private const val RESOURCE_AT = 108
        private const val HUFF_AT = 112
        private const val HUFF_COUNT_AT = 116
        private const val HUFF_CDIC = 17480
        private const val FDST_AT = 192
        private const val NCX_AT = 244
        private const val FRAG_AT = 248
        private const val SKEL_AT = 252
        private const val COUNT_TAG = 1
        private const val FILE_TAG = 3
        private const val GEOMETRY_TAG = 6
        private const val TITLE_TAG = 3
        private const val POSITION_TAG = 6
        private const val PARENT_TAG = 21
        private const val MAX_DEPTH = 16
        private const val MAX_TEXT = 64 * 1024 * 1024
        private const val FONT_HEADER = 24
        private const val SCRAMBLED = 1040
    }
}
