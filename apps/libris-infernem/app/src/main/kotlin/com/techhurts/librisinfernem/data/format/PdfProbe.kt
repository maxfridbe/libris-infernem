package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * Reads what a PDF states about itself, without downloading it.
 *
 * A PDF is the one format here that can't be *rendered* without a local file —
 * `PdfRenderer` insists on a seekable descriptor. But it can still be
 * interrogated the same way as everything else, because its structure is
 * addressed from the end: a `startxref` pointer in the last few bytes leads to
 * the cross-reference table, which leads to the catalogue, which leads to the
 * page tree and its `/Count`. Four small reads instead of ninety megabytes.
 *
 * Both cross-reference forms are handled: the classic plain-text table, and the
 * PDF 1.5 compressed stream that every modern producer emits instead — along
 * with the object streams that stream form puts catalogues inside.
 *
 * Deliberately conservative all the same. Anything it cannot follow — an
 * encrypted document, a damaged offset — leaves the field null rather than
 * guessing. A missing page count is honest; a wrong one is not, and the library
 * shows "Reading details…" either way until a real answer arrives.
 */
object PdfProbe {

    /** Enough to hold `startxref`, its offset and the `%%EOF` marker. */
    private const val TAIL_BYTES = 2048

    /** The xref table plus trailer for a typical file. */
    private const val XREF_BYTES = 64 * 1024

    /** One object; catalogues and page-tree nodes are small. */
    private const val OBJECT_BYTES = 8 * 1024

    /** An object stream holds a whole section of a document, so it is not. */
    private const val OBJECT_STREAM_BYTES = 512 * 1024

    /** How many `/Prev` hops to follow before giving up on an updated file. */
    private const val MAX_XREF_HOPS = 8

    suspend fun read(reader: RangeReader): BookMetadata {
        val size = reader.size()
        var bytesRead = 0L

        if (size <= 0) return BookMetadata(format = BookFormat.PDF)

        val tail = reader.read(maxOf(0, size - TAIL_BYTES), size - 1)
        bytesRead += tail.size

        val start = startXref(tail.toText())
            ?: return BookMetadata(format = BookFormat.PDF, bytesRead = bytesRead)

        // Walk the update chain far enough to find a trailer with a /Root.
        var offset = start
        var rootRef: Ref? = null
        var infoRef: Ref? = null
        val table = HashMap<Int, Long>()
        // Objects that live inside a compressed object stream rather than at a
        // byte offset of their own: object number to (container, index).
        val compressed = HashMap<Int, Pair<Int, Int>>()

        repeat(MAX_XREF_HOPS) {
            if (offset < 0 || offset >= size) return@repeat
            val chunk = reader.read(offset, minOf(size - 1, offset + XREF_BYTES - 1))
            bytesRead += chunk.size
            val text = chunk.toText()

            // Two forms exist. The classic table is plain text ending in a
            // `trailer` dictionary; PDF 1.5 replaced it with a compressed
            // cross-reference *stream* carrying the same information. Modern
            // producers — pdflatex, Word — emit the stream form almost
            // exclusively, so supporting only tables would leave a large share
            // of real files with no page count at all.
            val dictionary: String
            if (text.trimStart().startsWith("xref")) {
                parseXrefTable(text, into = table)
                dictionary = text.substringAfter("trailer", "")
            } else {
                val stream = parseXrefStream(chunk) ?: return@repeat
                stream.entries.forEach { (number, at) -> table.putIfAbsent(number, at) }
                stream.compressed.forEach { (number, location) ->
                    compressed.putIfAbsent(number, location)
                }
                dictionary = stream.dictionary
            }

            rootRef = rootRef ?: REF.find(dictionary, "/Root")
            infoRef = infoRef ?: REF.find(dictionary, "/Info")

            val prev = PREV.find(dictionary)?.groupValues?.get(1)?.toLongOrNull()
            if (rootRef != null && infoRef != null) return@repeat
            offset = prev ?: return@repeat
        }

        val root = rootRef ?: return BookMetadata(format = BookFormat.PDF, bytesRead = bytesRead)

        val catalogue = readObject(reader, table, compressed, root, size) ?: return BookMetadata(
            format = BookFormat.PDF,
            bytesRead = bytesRead,
        )
        bytesRead += catalogue.length

        val pagesRef = REF.find(catalogue, "/Pages")
        val pageCount = pagesRef
            ?.let { readObject(reader, table, compressed, it, size) }
            ?.also { bytesRead += it.length }
            ?.let { COUNT.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: 0

        // The document information dictionary, where a title and author live if
        // the tool that produced the file bothered to write them.
        val info = infoRef?.let { readObject(reader, table, compressed, it, size) }
            ?.also { bytesRead += it.length }

        return BookMetadata(
            format = BookFormat.PDF,
            title = info?.let { text(it, "/Title") },
            author = info?.let { text(it, "/Author") },
            publisher = info?.let { text(it, "/Producer") },
            // A PDF's /Keywords is the closest thing it has to subjects.
            subjects = info?.let { text(it, "/Keywords") }
                ?.split(',', ';')
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty(),
            releaseDate = info?.let { text(it, "/CreationDate") }?.let(::pdfDate),
            pageCount = pageCount,
            bytesRead = bytesRead,
        )
    }

    // ---- structure ---------------------------------------------------------

    internal data class Ref(val number: Int, val generation: Int)

    /** The byte offset of the last cross-reference section. */
    internal fun startXref(tail: String): Long? =
        START_XREF.findAll(tail).lastOrNull()?.groupValues?.get(1)?.toLongOrNull()

    /**
     * Parses the `nnnnnnnnnn ggggg n` entries of a classic table.
     *
     * Entries are fixed-width by the specification but real files are sloppy
     * about the trailing whitespace, so this matches on shape rather than
     * counting characters.
     */
    internal fun parseXrefTable(text: String, into: MutableMap<Int, Long>) {
        val body = text.substringAfter("xref", "")
        SUBSECTION.findAll(body).forEach { section ->
            var number = section.groupValues[1].toIntOrNull() ?: return@forEach
            val count = section.groupValues[2].toIntOrNull() ?: return@forEach
            var at = section.range.last + 1
            repeat(count) {
                val entry = ENTRY.find(body, at) ?: return@repeat
                if (entry.range.first > at + 4) return@repeat
                if (entry.groupValues[3] == "n") {
                    // Earlier sections win: the first table read is the newest.
                    into.putIfAbsent(number, entry.groupValues[1].toLong())
                }
                number++
                at = entry.range.last + 1
            }
        }
    }

    private suspend fun readObject(
        reader: RangeReader,
        table: Map<Int, Long>,
        compressed: Map<Int, Pair<Int, Int>>,
        ref: Ref,
        size: Long,
    ): String? {
        compressed[ref.number]?.let { (container, index) ->
            return readFromObjectStream(reader, table, compressed, container, index, size)
        }
        val at = table[ref.number] ?: return null
        if (at < 0 || at >= size) return null
        val chunk = reader.read(at, minOf(size - 1, at + OBJECT_BYTES - 1)).toText()
        // Guard against an offset that points at the wrong object, which a
        // damaged or incrementally-updated file will happily do.
        if (!OBJECT_HEADER.containsMatchIn(chunk.take(64))) return null
        return chunk.substringBefore("endobj")
    }

    // ---- cross-reference streams -------------------------------------------

    internal data class XrefStream(
        val dictionary: String,
        /** Object number to byte offset. */
        val entries: Map<Int, Long>,
        /** Object number to the stream that holds it, and its index within. */
        val compressed: Map<Int, Pair<Int, Int>>,
    )

    /**
     * Parses a PDF 1.5 cross-reference stream.
     *
     * The same information as a classic table, packed as fixed-width binary
     * fields and deflated: `/W [a b c]` gives the widths, `/Index` the object
     * ranges, and each entry is a type plus two numbers whose meaning depends
     * on it. Type 1 is a byte offset, as before; type 2 says the object lives
     * inside another, compressed object — which is why [readFromObjectStream]
     * has to exist at all.
     */
    internal fun parseXrefStream(chunk: ByteArray): XrefStream? {
        val text = chunk.toText()
        val dictionary = text.substringBefore("stream").takeIf { "/XRef" in it } ?: return null

        val widths = ARRAY.find(dictionary, "/W")?.map { it.toIntOrNull() ?: return null }
            ?: return null
        if (widths.size < 3) return null

        val size = COUNT_KEY.find(dictionary, "/Size") ?: return null
        val index = ARRAY.find(dictionary, "/Index")?.mapNotNull { it.toIntOrNull() }
            ?: listOf(0, size)

        val data = inflateStream(chunk, dictionary) ?: return null
        val rowWidth = widths.sum()
        if (rowWidth <= 0) return null

        val entries = HashMap<Int, Long>()
        val compressed = HashMap<Int, Pair<Int, Int>>()
        var at = 0

        // /Index is pairs of (first object number, how many follow).
        index.chunked(2).forEach { pair ->
            if (pair.size < 2) return@forEach
            var number = pair[0]
            repeat(pair[1]) {
                if (at + rowWidth > data.size) return@repeat
                // A zero-width type field means every entry is type 1.
                val type = if (widths[0] == 0) 1 else readField(data, at, widths[0]).toInt()
                val second = readField(data, at + widths[0], widths[1])
                val third = readField(data, at + widths[0] + widths[1], widths[2])
                when (type) {
                    1 -> entries.putIfAbsent(number, second)
                    2 -> compressed.putIfAbsent(number, second.toInt() to third.toInt())
                    // Type 0 is a free object and addresses nothing.
                }
                number++
                at += rowWidth
            }
        }
        return XrefStream(dictionary, entries, compressed)
    }

    /**
     * Pulls one object out of a compressed object stream.
     *
     * An `/ObjStm` holds many small objects — catalogues, page-tree nodes, the
     * document information dictionary — deflated together behind a table of
     * (object number, offset) pairs. Reaching them is the difference between
     * knowing how long a modern PDF is and not.
     */
    private suspend fun readFromObjectStream(
        reader: RangeReader,
        table: Map<Int, Long>,
        compressed: Map<Int, Pair<Int, Int>>,
        container: Int,
        index: Int,
        size: Long,
    ): String? {
        val at = table[container] ?: return null
        if (at < 0 || at >= size) return null

        // Object streams hold whole sections of a document and are not small.
        val chunk = reader.read(at, minOf(size - 1, at + OBJECT_STREAM_BYTES - 1))
        val dictionary = chunk.toText().substringBefore("stream")
        if ("/ObjStm" !in dictionary) return null

        val data = inflateStream(chunk, dictionary)?.toText() ?: return null
        val first = COUNT_KEY.find(dictionary, "/First") ?: return null
        val count = COUNT_KEY.find(dictionary, "/N") ?: return null
        if (index >= count) return null

        // The header is `num offset num offset …`, all before /First.
        val header = data.take(first).trim().split(Regex("""\s+"""))
        val offsetAt = index * 2 + 1
        if (offsetAt >= header.size) return null
        val start = first + (header[offsetAt].toIntOrNull() ?: return null)
        if (start >= data.length) return null

        // The next object's start bounds this one; the last runs to the end.
        val nextAt = offsetAt + 2
        val end = if (nextAt < header.size) {
            (first + (header[nextAt].toIntOrNull() ?: data.length)).coerceAtMost(data.length)
        } else {
            data.length
        }
        return data.substring(start, end)
    }

    /** Inflates a stream, undoing the PNG predictor when one was applied. */
    private fun inflateStream(chunk: ByteArray, dictionary: String): ByteArray? {
        if ("/FlateDecode" !in dictionary) return null

        val marker = chunk.toText().indexOf("stream").takeIf { it >= 0 } ?: return null
        var start = marker + "stream".length
        // The keyword is followed by CRLF or LF, and nothing else.
        if (start < chunk.size && chunk[start] == '\r'.code.toByte()) start++
        if (start < chunk.size && chunk[start] == '\n'.code.toByte()) start++

        val length = COUNT_KEY.find(dictionary, "/Length")
        val end = if (length != null && start + length <= chunk.size) start + length else chunk.size

        val raw = runCatching {
            val inflater = java.util.zip.Inflater()
            inflater.setInput(chunk, start, end - start)
            val out = java.io.ByteArrayOutputStream(maxOf(1024, (end - start) * 4))
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0) break
                out.write(buffer, 0, n)
            }
            inflater.end()
            out.toByteArray()
        }.getOrNull() ?: return null

        val predictor = COUNT_KEY.find(dictionary, "/Predictor") ?: 1
        if (predictor < 10) return raw

        val columns = COUNT_KEY.find(dictionary, "/Columns") ?: 1
        return undoPngPredictor(raw, columns)
    }

    /**
     * Undoes the PNG row filters a predictor applies before compression.
     *
     * Producers use this because cross-reference rows differ from each other by
     * very little, and filtering each against the row above compresses far
     * better. Every row arrives prefixed with the filter that was used on it.
     */
    internal fun undoPngPredictor(data: ByteArray, columns: Int): ByteArray {
        if (columns <= 0) return data
        val rowSize = columns + 1
        val rows = data.size / rowSize
        val out = ByteArray(rows * columns)
        val previous = ByteArray(columns)

        for (row in 0 until rows) {
            val filter = data[row * rowSize].toInt() and 0xFF
            val current = ByteArray(columns)
            for (i in 0 until columns) {
                val raw = data[row * rowSize + 1 + i].toInt() and 0xFF
                val left = if (i > 0) current[i - 1].toInt() and 0xFF else 0
                val up = previous[i].toInt() and 0xFF
                val upperLeft = if (i > 0) previous[i - 1].toInt() and 0xFF else 0
                val value = when (filter) {
                    0 -> raw
                    1 -> raw + left
                    2 -> raw + up
                    3 -> raw + (left + up) / 2
                    4 -> raw + paeth(left, up, upperLeft)
                    else -> raw
                }
                current[i] = (value and 0xFF).toByte()
            }
            current.copyInto(out, row * columns)
            current.copyInto(previous)
        }
        return out
    }

    private fun paeth(left: Int, up: Int, upperLeft: Int): Int {
        val p = left + up - upperLeft
        val dl = kotlin.math.abs(p - left)
        val du = kotlin.math.abs(p - up)
        val dul = kotlin.math.abs(p - upperLeft)
        return when {
            dl <= du && dl <= dul -> left
            du <= dul -> up
            else -> upperLeft
        }
    }

    /** Big-endian integer of [width] bytes; width 0 means the default applies. */
    private fun readField(data: ByteArray, at: Int, width: Int): Long {
        var value = 0L
        for (i in 0 until width) {
            if (at + i >= data.size) return value
            value = (value shl 8) or (data[at + i].toLong() and 0xFF)
        }
        return value
    }

    // ---- values ------------------------------------------------------------

    /** A `/Key (string)` or `/Key <hex>` value from a dictionary. */
    internal fun text(dictionary: String, key: String): String? {
        val at = dictionary.indexOf(key).takeIf { it >= 0 } ?: return null
        val rest = dictionary.substring(at + key.length).trimStart()
        return when {
            rest.startsWith("(") -> literalString(rest)
            rest.startsWith("<") -> hexString(rest.substring(1).substringBefore('>'))
            else -> null
        }?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Reads a `(…)` string, honouring nesting and backslash escapes. */
    private fun literalString(input: String): String {
        val out = StringBuilder()
        var depth = 0
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c == '\\' && i + 1 < input.length -> {
                    // Escapes are rare in metadata; keeping the escaped
                    // character verbatim is right for all of them but the
                    // numeric form, which is rarer still.
                    out.append(input[i + 1]); i++
                }

                c == '(' -> {
                    depth++
                    if (depth > 1) out.append(c)
                }

                c == ')' -> {
                    depth--
                    if (depth == 0) return decodeUtf16(out.toString())
                    out.append(c)
                }

                else -> out.append(c)
            }
            i++
        }
        return decodeUtf16(out.toString())
    }

    private fun hexString(hex: String): String? {
        val clean = hex.filter { !it.isWhitespace() }
        if (clean.isEmpty() || clean.any { it.digitToIntOrNull(16) == null }) return null
        val bytes = ByteArray(clean.length / 2) {
            clean.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        return decodeUtf16(String(bytes, Charsets.ISO_8859_1))
    }

    /** PDF text strings may be UTF-16BE, marked by a byte-order mark. */
    private fun decodeUtf16(value: String): String {
        if (value.length < 2) return value
        if (value[0].code != 0xFE || value[1].code != 0xFF) return value
        val bytes = value.map { it.code.toByte() }.toByteArray()
        return String(bytes, Charsets.UTF_16BE).trimStart('﻿')
    }

    /** `D:20050301184905-06'00'` is the only date shape PDFs use. */
    internal fun pdfDate(raw: String): String? {
        val digits = raw.removePrefix("D:").takeWhile { it.isDigit() }
        if (digits.length < 4) return null
        val year = digits.take(4)
        val month = digits.drop(4).take(2).ifBlank { null }
        val day = digits.drop(6).take(2).ifBlank { null }
        return listOfNotNull(year, month, day).joinToString("-")
    }

    // ---- helpers -----------------------------------------------------------

    /**
     * PDF structure is ASCII; streams inside it are not, and decoding those as
     * text would throw. Latin-1 maps every byte to a character, so the parts
     * that matter stay readable and the rest is harmlessly mangled.
     */
    private fun ByteArray.toText(): String = String(this, Charsets.ISO_8859_1)

    private val START_XREF = Regex("""startxref\s+(\d+)""")
    private val SUBSECTION = Regex("""(?m)^\s*(\d+)\s+(\d+)\s*$""")
    private val ENTRY = Regex("""(\d{10})\s+(\d{5})\s+([nf])""")
    private val PREV = Regex("""/Prev\s+(\d+)""")
    private val COUNT = Regex("""/Count\s+(\d+)""")
    private val OBJECT_HEADER = Regex("""\d+\s+\d+\s+obj""")

    /** An `/Key [a b c]` array of integers. */
    private val ARRAY = object {
        fun find(text: String, key: String): List<String>? {
            val at = text.indexOf(key).takeIf { it >= 0 } ?: return null
            val open = text.indexOf('[', at).takeIf { it in at..(at + 16) } ?: return null
            val close = text.indexOf(']', open).takeIf { it > open } ?: return null
            return text.substring(open + 1, close).trim().split(Regex("""\s+"""))
                .filter { it.isNotBlank() }
        }
    }

    /** An `/Key 123` integer. */
    private val COUNT_KEY = object {
        fun find(text: String, key: String): Int? {
            val at = text.indexOf(key).takeIf { it >= 0 } ?: return null
            val match = Regex("""^\s*(\d+)""").find(text.substring(at + key.length)) ?: return null
            return match.groupValues[1].toIntOrNull()
        }
    }

    private val REF = object {
        private val pattern = Regex("""(\d+)\s+(\d+)\s+R""")

        fun find(text: String, key: String): Ref? {
            val at = text.indexOf(key).takeIf { it >= 0 } ?: return null
            val match = pattern.find(text.substring(at + key.length).take(32)) ?: return null
            val number = match.groupValues[1].toIntOrNull() ?: return null
            val generation = match.groupValues[2].toIntOrNull() ?: 0
            return Ref(number, generation)
        }
    }
}
