package com.techhurts.librisinfernem.testing

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Builds real container bytes in memory.
 *
 * The same approach the audiobook original used for MP4: assemble the actual
 * on-disk layout rather than mocking a parser, so the tests exercise the byte
 * handling that real files will hit. Hermetic and instant, which is what makes
 * a continuously-running suite bearable.
 */
object ZipBuilder {

    data class Entry(val name: String, val data: ByteArray, val deflate: Boolean = true)

    /** Writes a ZIP with a real local header, central directory and EOCD. */
    fun build(entries: List<Entry>, comment: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        var offset = 0

        entries.forEach { entry ->
            val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
            val stored = if (entry.deflate) deflate(entry.data) else entry.data
            val method = if (entry.deflate) 8 else 0
            val crc = CRC32().apply { update(entry.data) }.value

            val local = ByteArrayOutputStream()
            local.le32(0x04034b50)          // local header signature
            local.le16(20); local.le16(0); local.le16(method)
            local.le16(0); local.le16(0)     // time, date
            local.le32(crc)
            local.le32(stored.size.toLong())
            local.le32(entry.data.size.toLong())
            local.le16(nameBytes.size); local.le16(0)
            local.write(nameBytes)
            local.write(stored)
            val localBytes = local.toByteArray()

            central.le32(0x02014b50)         // central directory signature
            central.le16(20); central.le16(20); central.le16(0); central.le16(method)
            central.le16(0); central.le16(0)
            central.le32(crc)
            central.le32(stored.size.toLong())
            central.le32(entry.data.size.toLong())
            central.le16(nameBytes.size); central.le16(0); central.le16(0)
            central.le16(0); central.le16(0); central.le32(0)
            central.le32(offset.toLong())
            central.write(nameBytes)

            out.write(localBytes)
            offset += localBytes.size
        }

        val centralBytes = central.toByteArray()
        out.write(centralBytes)
        val commentBytes = comment.toByteArray(Charsets.UTF_8)
        out.le32(0x06054b50)                 // end of central directory
        out.le16(0); out.le16(0)
        out.le16(entries.size); out.le16(entries.size)
        out.le32(centralBytes.size.toLong())
        out.le32(offset.toLong())
        out.le16(commentBytes.size)
        out.write(commentBytes)
        return out.toByteArray()
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(data)
        deflater.finish()
        val buffer = ByteArray(data.size + 64)
        val n = deflater.deflate(buffer)
        deflater.end()
        return buffer.copyOf(n)
    }

    private fun ByteArrayOutputStream.le16(v: Int) {
        write(v and 0xFF); write((v shr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.le32(v: Long) {
        write((v and 0xFF).toInt()); write(((v shr 8) and 0xFF).toInt())
        write(((v shr 16) and 0xFF).toInt()); write(((v shr 24) and 0xFF).toInt())
    }
}

/** Assembles EPUBs with the pieces a reader actually looks for. */
object EpubBuilder {

    private const val CONTAINER = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

    /**
     * @param epub3Cover use the EPUB 3 `properties="cover-image"` form rather
     *   than the EPUB 2 `<meta name="cover">` form — both exist in the wild.
     */
    fun build(
        title: String = "A Test Book",
        author: String = "A Test Author",
        publisher: String? = null,
        language: String = "en",
        date: String? = null,
        identifier: String? = null,
        chapters: List<Pair<String, String>> = listOf("Chapter 1" to "<p>One.</p>"),
        cover: ByteArray? = null,
        epub3Cover: Boolean = false,
        includeNcx: Boolean = true,
        includeNav: Boolean = false,
        series: String? = null,
        padding: Int = 0,
        /**
         * Random-ish bytes added to each chapter, for byte-budget tests. Spaces
         * would deflate away; this survives compression, so the file really is
         * as big as it looks.
         */
        incompressiblePadding: Int = 0,
    ): ByteArray {
        val entries = mutableListOf<ZipBuilder.Entry>()
        // The mimetype entry must be stored, not deflated, per the spec.
        entries += ZipBuilder.Entry("mimetype", "application/epub+zip".toByteArray(), deflate = false)
        entries += ZipBuilder.Entry("META-INF/container.xml", CONTAINER.toByteArray())

        val manifest = StringBuilder()
        val spine = StringBuilder()
        chapters.forEachIndexed { i, (_, html) ->
            val href = "chapter$i.xhtml"
            val filler = if (incompressiblePadding > 0) {
                val random = java.util.Random(i.toLong())
                buildString {
                    append("<!--")
                    repeat(incompressiblePadding) { append(('a' + random.nextInt(26))) }
                    append("-->")
                }
            } else ""
            entries += ZipBuilder.Entry(
                "OEBPS/$href",
                ("<html><body>$html${" ".repeat(padding)}$filler</body></html>").toByteArray(),
            )
            manifest.append("""<item id="c$i" href="$href" media-type="application/xhtml+xml"/>""")
            spine.append("""<itemref idref="c$i"/>""")
        }

        if (cover != null) {
            entries += ZipBuilder.Entry("OEBPS/cover.jpg", cover)
            manifest.append(
                if (epub3Cover) {
                    """<item id="cover-img" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/>"""
                } else {
                    """<item id="cover-img" href="cover.jpg" media-type="image/jpeg"/>"""
                }
            )
        }

        if (includeNcx) {
            val points = chapters.mapIndexed { i, (name, _) ->
                """<navPoint id="n$i"><navLabel><text>$name</text></navLabel><content src="chapter$i.xhtml"/></navPoint>"""
            }.joinToString("")
            entries += ZipBuilder.Entry(
                "OEBPS/toc.ncx",
                """<?xml version="1.0"?><ncx><navMap>$points</navMap></ncx>""".toByteArray(),
            )
            manifest.append("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""")
        }
        if (includeNav) {
            val links = chapters.mapIndexed { i, (name, _) ->
                """<li><a href="chapter$i.xhtml">$name</a></li>"""
            }.joinToString("")
            entries += ZipBuilder.Entry(
                "OEBPS/nav.xhtml",
                """<html><body><nav epub:type="toc"><ol>$links</ol></nav></body></html>""".toByteArray(),
            )
            manifest.append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
        }

        val opf = buildString {
            append("""<?xml version="1.0"?><package version="3.0"><metadata>""")
            append("<dc:title>$title</dc:title>")
            append("<dc:creator>$author</dc:creator>")
            append("<dc:language>$language</dc:language>")
            publisher?.let { append("<dc:publisher>$it</dc:publisher>") }
            date?.let { append("<dc:date>$it</dc:date>") }
            identifier?.let { append("<dc:identifier>$it</dc:identifier>") }
            series?.let { append("""<meta name="calibre:series" content="$it"/>""") }
            if (cover != null && !epub3Cover) append("""<meta name="cover" content="cover-img"/>""")
            append("</metadata><manifest>").append(manifest).append("</manifest>")
            append("<spine toc=\"ncx\">").append(spine).append("</spine></package>")
        }
        entries += ZipBuilder.Entry("OEBPS/content.opf", opf.toByteArray())
        return ZipBuilder.build(entries)
    }
}

/** Assembles CBZ comic archives. */
object CbzBuilder {
    fun build(pageNames: List<String>, bytesPerPage: Int = 64): ByteArray =
        ZipBuilder.build(
            pageNames.map { ZipBuilder.Entry(it, ByteArray(bytesPerPage) { i -> (i % 251).toByte() }) }
        )
}

/** Assembles MOBI files, including locked ones for the DRM path. */
object MobiBuilder {

    fun build(
        title: String = "A Mobi Book",
        author: String? = "A Mobi Author",
        publisher: String? = null,
        encryption: Int = 0,
        compression: Int = 1,
        textLength: Long = 180_000,
    ): ByteArray {
        val exth = ByteArrayOutputStream()
        val records = mutableListOf<Pair<Int, ByteArray>>()
        author?.let { records += 100 to it.toByteArray(Charsets.UTF_8) }
        publisher?.let { records += 101 to it.toByteArray(Charsets.UTF_8) }
        exth.write("EXTH".toByteArray())
        val body = ByteArrayOutputStream()
        records.forEach { (type, data) ->
            body.be32(type.toLong()); body.be32((data.size + 8).toLong()); body.write(data)
        }
        val bodyBytes = body.toByteArray()
        exth.be32((12 + bodyBytes.size).toLong())
        exth.be32(records.size.toLong())
        exth.write(bodyBytes)
        val exthBytes = exth.toByteArray()

        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val mobiHeaderLen = 232
        val record0 = ByteArrayOutputStream()
        record0.be16(compression)            // 0  compression
        record0.be16(0)                      // 2  unused
        record0.be32(textLength)             // 4  uncompressed text length
        record0.be16(1)                      // 8  record count
        record0.be16(4096)                   // 10 record size
        record0.be16(encryption)             // 12 encryption type  <-- the DRM flag
        record0.be16(0)                      // 14 unused
        record0.write("MOBI".toByteArray())  // 16
        record0.be32(mobiHeaderLen.toLong()) // 20 header length
        while (record0.size() < 84) record0.write(0)
        // Relative to the start of record 0, and *after* the EXTH block — the
        // title bytes are written last of all.
        record0.be32((16 + mobiHeaderLen + exthBytes.size).toLong())  // 84 full name offset
        record0.be32(titleBytes.size.toLong())         // 88 full name length
        while (record0.size() < 108) record0.write(0)
        record0.be32(20)                                // 108 first image record
        while (record0.size() < 128) record0.write(0)
        record0.be32(0x40)                              // 128 EXTH present
        while (record0.size() < 16 + mobiHeaderLen) record0.write(0)
        record0.write(exthBytes)
        record0.write(titleBytes)
        val record0Bytes = record0.toByteArray()

        val palm = ByteArrayOutputStream()
        val name = title.take(31).toByteArray(Charsets.ISO_8859_1)
        // The PalmDB header is fixed-width and the offsets matter: type and
        // creator sit at 60 and 64, and the record count at 76. Getting the
        // padding wrong here makes a file nothing can identify.
        palm.write(name); repeat(32 - name.size) { palm.write(0) }
        repeat(28) { palm.write(0) }                     // 32 attributes … sortInfoID
        palm.write("BOOK".toByteArray())                 // 60 type
        palm.write("MOBI".toByteArray())                 // 64 creator
        repeat(8) { palm.write(0) }                      // 68 uniqueIDseed, nextRecordListID
        palm.be16(1)                                     // 76 record count
        val headerSize = 78 + 8
        palm.be32(headerSize.toLong()); palm.be16(0); palm.be16(0)
        val header = palm.toByteArray()
        return header + record0Bytes
    }

    private fun ByteArrayOutputStream.be16(v: Int) { write((v shr 8) and 0xFF); write(v and 0xFF) }
    private fun ByteArrayOutputStream.be32(v: Long) {
        write(((v shr 24) and 0xFF).toInt()); write(((v shr 16) and 0xFF).toInt())
        write(((v shr 8) and 0xFF).toInt()); write((v and 0xFF).toInt())
    }
}
