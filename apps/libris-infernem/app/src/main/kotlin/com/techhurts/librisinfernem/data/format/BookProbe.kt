package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * Learns what a book is without downloading it.
 *
 * The single entry point the scanner calls, standing exactly where
 * `M4bParser.parse` stood for audiobooks. Dispatch is on sniffed bytes, and
 * each format reads only the few kilobytes it needs.
 *
 * A probe never throws for a file it simply cannot understand: an unreadable or
 * DRM-locked book should appear in the library looking like a book, with the
 * reason visible, rather than vanishing into a scan failure.
 */
object BookProbe {

    suspend fun probe(
        reader: RangeReader,
        fileName: String = "",
        includeCover: Boolean = true,
    ): BookMetadata {
        val format = BookFormat.sniff(reader, fileName)
        return when (format) {
            BookFormat.EPUB -> EpubReader.read(reader, includeCover)
            BookFormat.CBZ -> ComicArchive.readZip(reader, includeCover)
            BookFormat.MOBI -> MobiReader.read(reader, includeCover)
            // A PDF can't be *rendered* without a local file — PdfRenderer
            // wants a seekable descriptor — but it can still be read about,
            // because its structure is addressed from the end like everything
            // else here.
            BookFormat.PDF -> runCatching { PdfProbe.read(reader) }
                .getOrElse { BookMetadata(format = format) }

            // RAR keeps no directory that can be read from the tail, and a lone
            // HTML file has nothing to state. Both are identified here and
            // detailed once there is a file to look at.
            BookFormat.CBR, BookFormat.HTML -> BookMetadata(
                format = format,
                bytesRead = BookFormat.SNIFF_BYTES.toLong(),
            )

            BookFormat.UNKNOWN -> BookMetadata(format = format)
        }
    }
}
