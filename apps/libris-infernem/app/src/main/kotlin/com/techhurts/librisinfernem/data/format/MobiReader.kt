package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * Reads MOBI/AZW metadata, and converts the text when the file allows it.
 *
 * A MOBI is a PalmDB: a 78-byte header, a table of record offsets, then the
 * records. Record 0 holds the PalmDOC header, the MOBI header and an EXTH block
 * of metadata — so title, author and cover come from the first few kilobytes,
 * the same cheap probe as every other format here.
 *
 * **DRM is checked first and honoured.** The PalmDOC header carries an
 * encryption flag; anything other than zero means the text is Amazon-locked.
 * Those books are reported as `drmProtected` so the library can say so plainly,
 * rather than showing an empty reader or a decode error. No attempt is made to
 * circumvent it.
 *
 * For unlocked books the text is PalmDOC-compressed HTML, which decompresses
 * with a short LZ77 variant and hands straight to the same WebView that renders
 * EPUB and HTML.
 */
object MobiReader {

    private const val PALMDB_HEADER = 78
    private const val RECORD_ENTRY = 8

    /** PalmDOC compression schemes. */
    private const val COMPRESSION_NONE = 1
    private const val COMPRESSION_PALMDOC = 2
    private const val COMPRESSION_HUFF_CDIC = 17480

    /** EXTH record types worth reading. */
    private const val EXTH_AUTHOR = 100
    private const val EXTH_PUBLISHER = 101
    private const val EXTH_DESCRIPTION = 103
    private const val EXTH_ISBN = 104
    private const val EXTH_SUBJECT = 105
    private const val EXTH_PUBLISHED = 106
    private const val EXTH_COVER_OFFSET = 201

    private const val CHARS_PER_PAGE = 1800

    data class Header(
        val recordOffsets: List<Long>,
        val compression: Int,
        val textLength: Long,
        val encryption: Int,
        val firstImageRecord: Int,
        val fullNameOffset: Int,
        val fullNameLength: Int,
        val exth: Map<Int, List<ByteArray>>,
    ) {
        /** Anything but zero means the text is locked. */
        val drmProtected: Boolean get() = encryption != 0

        /** HUFF/CDIC is used by newer files and is not implemented. */
        val convertible: Boolean
            get() = !drmProtected &&
                (compression == COMPRESSION_NONE || compression == COMPRESSION_PALMDOC)
    }

    suspend fun read(reader: RangeReader, includeCover: Boolean = true): BookMetadata {
        val size = reader.size()
        // Record 0 holds everything wanted here; 64 KB covers it comfortably.
        val head = reader.read(0, minOf(64 * 1024L, size) - 1)
        var bytes = head.size.toLong()

        val header = parseHeader(head) ?: return BookMetadata(
            format = BookFormat.MOBI,
            bytesRead = bytes,
        )

        var cover: ByteArray? = null
        if (includeCover && !header.drmProtected) {
            coverRecord(header)?.let { index ->
                val from = header.recordOffsets.getOrNull(index)
                val to = header.recordOffsets.getOrNull(index + 1) ?: size
                if (from != null && to > from) {
                    cover = runCatching { reader.read(from, to - 1) }.getOrNull()
                    bytes += cover?.size ?: 0
                }
            }
        }

        return BookMetadata(
            format = BookFormat.MOBI,
            title = fullName(head, header),
            author = header.exthString(EXTH_AUTHOR),
            publisher = header.exthString(EXTH_PUBLISHER),
            description = header.exthString(EXTH_DESCRIPTION)?.stripTags(),
            releaseDate = header.exthString(EXTH_PUBLISHED)?.take(10),
            isbn = header.exthString(EXTH_ISBN)?.filter { it.isDigit() || it == 'X' },
            subjects = header.exth[EXTH_SUBJECT].orEmpty().map { String(it, Charsets.UTF_8) },
            pageCount = (header.textLength / CHARS_PER_PAGE).toInt().coerceAtLeast(0),
            cover = cover,
            coverMime = cover?.let { if (it.size > 4 && it[1] == 'P'.code.toByte()) "image/png" else "image/jpeg" },
            drmProtected = header.drmProtected,
            bytesRead = bytes,
        )
    }

    /** Parses the PalmDB record table plus the PalmDOC/MOBI/EXTH headers. */
    internal fun parseHeader(b: ByteArray): Header? {
        if (b.size < PALMDB_HEADER + RECORD_ENTRY) return null
        val recordCount = be16(b, 76)
        if (recordCount <= 0) return null

        val offsets = ArrayList<Long>(recordCount)
        for (i in 0 until recordCount) {
            val p = PALMDB_HEADER + i * RECORD_ENTRY
            if (p + 4 > b.size) break
            offsets += be32(b, p)
        }
        if (offsets.isEmpty()) return null

        val rec0 = offsets[0].toInt()
        if (rec0 + 16 > b.size) return null

        val compression = be16(b, rec0)
        val textLength = be32(b, rec0 + 4)
        // The encryption flag: 0 none, 1 legacy, 2 Mobipocket DRM.
        val encryption = be16(b, rec0 + 12)

        var firstImage = -1
        var fullNameOffset = 0
        var fullNameLength = 0
        var exth = emptyMap<Int, List<ByteArray>>()

        val hasMobi = rec0 + 20 <= b.size && String(b, rec0 + 16, 4, Charsets.ISO_8859_1) == "MOBI"
        if (hasMobi) {
            val mobiLen = be32(b, rec0 + 20).toInt()
            if (rec0 + 116 <= b.size) firstImage = be32(b, rec0 + 108).toInt()
            if (rec0 + 92 <= b.size) {
                fullNameOffset = be32(b, rec0 + 84).toInt()
                fullNameLength = be32(b, rec0 + 88).toInt()
            }
            val exthFlags = if (rec0 + 132 <= b.size) be32(b, rec0 + 128) else 0
            if (exthFlags and 0x40L != 0L) {
                exth = parseExth(b, rec0 + 16 + mobiLen)
            }
        }

        return Header(offsets, compression, textLength, encryption, firstImage, fullNameOffset, fullNameLength, exth)
    }

    internal fun parseExth(b: ByteArray, at: Int): Map<Int, List<ByteArray>> {
        if (at + 12 > b.size || String(b, at, 4, Charsets.ISO_8859_1) != "EXTH") return emptyMap()
        val count = be32(b, at + 8).toInt()
        val out = HashMap<Int, MutableList<ByteArray>>()
        var p = at + 12
        repeat(count) {
            if (p + 8 > b.size) return@repeat
            val type = be32(b, p).toInt()
            val len = be32(b, p + 4).toInt()
            if (len < 8 || p + len > b.size) return@repeat
            out.getOrPut(type) { mutableListOf() } += b.copyOfRange(p + 8, p + len)
            p += len
        }
        return out
    }

    private fun Header.exthString(type: Int): String? =
        exth[type]?.firstOrNull()?.let { String(it, Charsets.UTF_8).trim() }?.takeIf { it.isNotBlank() }

    private fun fullName(b: ByteArray, header: Header): String? {
        val rec0 = header.recordOffsets.firstOrNull()?.toInt() ?: return null
        val at = rec0 + header.fullNameOffset
        if (header.fullNameLength <= 0 || at + header.fullNameLength > b.size) {
            // Fall back to the PalmDB name, which is truncated but always there.
            return String(b, 0, 32, Charsets.ISO_8859_1).trimEnd('\u0000', ' ').trim().takeIf { it.isNotBlank() }
        }
        return String(b, at, header.fullNameLength, Charsets.UTF_8).trim().takeIf { it.isNotBlank() }
    }

    private fun coverRecord(header: Header): Int? {
        val offset = header.exth[EXTH_COVER_OFFSET]?.firstOrNull() ?: return null
        if (offset.size < 4 || header.firstImageRecord < 0) return null
        val index = header.firstImageRecord + be32(offset, 0).toInt()
        return index.takeIf { it in header.recordOffsets.indices }
    }

    /**
     * Extracts the whole text of an unlocked MOBI as HTML.
     *
     * Unlike [read], this pulls the entire text — there is no way to render a
     * book without it. Returns null when the file is locked or uses HUFF/CDIC,
     * so the caller can say which of the two it was rather than showing a blank
     * page.
     */
    suspend fun extractHtml(reader: RangeReader): String? {
        val size = reader.size()
        val head = reader.read(0, minOf(64 * 1024L, size) - 1)
        val header = parseHeader(head) ?: return null
        if (!header.convertible) return null

        val recordCount = be16(head, 76)
        // Text records run from 1 to the count in the PalmDOC header; images and
        // indices follow them and must not be fed to the decompressor.
        val textRecords = be16(head, header.recordOffsets[0].toInt() + 8)
        val last = minOf(textRecords, recordCount - 1)
        if (last < 1) return null

        val from = header.recordOffsets[1]
        val to = header.recordOffsets.getOrNull(last + 1) ?: size
        val raw = reader.read(from, to - 1)

        val out = java.io.ByteArrayOutputStream(header.textLength.toInt().coerceAtLeast(1024))
        for (i in 1..last) {
            val start = (header.recordOffsets[i] - from).toInt()
            val end = ((header.recordOffsets.getOrNull(i + 1) ?: to) - from).toInt()
            if (start < 0 || end > raw.size || end <= start) continue
            val record = raw.copyOfRange(start, end)
            out.write(
                if (header.compression == COMPRESSION_PALMDOC) decompressPalmDoc(record) else record
            )
        }

        val text = String(out.toByteArray(), Charsets.UTF_8)
        return if (text.isBlank()) null else wrapAsHtml(text)
    }

    /** MOBI text is a bare HTML body; give it a document so the WebView styles it. */
    internal fun wrapAsHtml(text: String): String =
        if (text.contains("<html", ignoreCase = true)) text
        else "<html><head><meta charset=\"utf-8\"></head><body>$text</body></html>"

    /**
     * Splits one long converted document into readable sections.
     *
     * A whole novel in a single WebView document paginates badly and scrolls
     * slowly. MOBI marks its chapter breaks with `<mbp:pagebreak>`, which is
     * exactly where to cut; failing that, the text is cut on a size budget so
     * even an unmarked book stays responsive.
     */
    fun splitSections(html: String, targetChars: Int = 120_000): List<String> {
        val marker = Regex("<mbp:pagebreak[^>]*/?>", RegexOption.IGNORE_CASE)
        val parts = marker.split(html).filter { it.isNotBlank() }
        val pieces = if (parts.size > 1) parts else splitOnSize(html, targetChars)

        // Re-merge runs that are too small: some books emit a page break between
        // every paragraph, which would otherwise make thousands of sections.
        val merged = mutableListOf<StringBuilder>()
        pieces.forEach { piece ->
            val tail = merged.lastOrNull()
            if (tail != null && tail.length + piece.length < targetChars) tail.append(piece)
            else merged += StringBuilder(piece)
        }
        return merged.map { wrapAsHtml(it.toString()) }.ifEmpty { listOf(wrapAsHtml(html)) }
    }

    private fun splitOnSize(html: String, targetChars: Int): List<String> {
        if (html.length <= targetChars) return listOf(html)
        val out = mutableListOf<String>()
        var at = 0
        while (at < html.length) {
            val end = minOf(at + targetChars, html.length)
            // Never cut inside a tag, which would corrupt both halves.
            val cut = if (end >= html.length) end
            else html.indexOf('<', end).takeIf { it in 0..(end + 4_000) } ?: end
            out += html.substring(at, cut)
            at = cut
        }
        return out
    }

    /**
     * PalmDOC's LZ77 variant: literals, back-references, and a compact form for
     * a space followed by an ASCII letter.
     *
     * Writes into a growable byte array rather than a stream, because
     * back-references read from what has already been written — and doing that
     * through `ByteArrayOutputStream.toByteArray()` would copy the entire
     * output once per reference, which is quadratic over a whole book.
     */
    fun decompressPalmDoc(input: ByteArray): ByteArray {
        var out = ByteArray(input.size * 4 + 16)
        var size = 0
        fun put(b: Int) {
            if (size == out.size) out = out.copyOf(out.size * 2)
            out[size++] = b.toByte()
        }

        var i = 0
        while (i < input.size) {
            val c = input[i].toInt() and 0xFF
            i++
            when {
                c == 0 -> put(c)
                c in 1..8 -> {
                    // Literal run: copy the next c bytes verbatim.
                    repeat(c) { if (i < input.size) put(input[i++].toInt()) }
                }

                c in 0x09..0x7F -> put(c)
                c in 0x80..0xBF -> {
                    // Back-reference packed into two bytes.
                    if (i >= input.size) break
                    val pair = (c shl 8) or (input[i].toInt() and 0xFF)
                    i++
                    val distance = (pair shr 3) and 0x07FF
                    val length = (pair and 0x07) + 3
                    var from = size - distance
                    if (from < 0) break
                    // Overlapping copies are legal and common: reading one byte
                    // at a time is what makes a run repeat correctly.
                    repeat(length) { put(out[from++].toInt() and 0xFF) }
                }

                else -> {
                    // 0xC0..0xFF: a space plus the low seven bits as ASCII.
                    put(' '.code)
                    put(c xor 0x80)
                }
            }
        }
        return out.copyOf(size)
    }

    private fun String.stripTags(): String =
        replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").trim()

    internal fun be16(b: ByteArray, p: Int): Int =
        ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)

    internal fun be32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xFF) shl 24) or
            ((b[p + 1].toLong() and 0xFF) shl 16) or
            ((b[p + 2].toLong() and 0xFF) shl 8) or
            (b[p + 3].toLong() and 0xFF)
}
