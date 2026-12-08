package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * What a file actually is.
 *
 * Decided by magic bytes rather than by extension, because extensions lie:
 * `.mobi` covers two unrelated container generations, and EPUB and CBZ are both
 * ZIPs that a filename can't distinguish. The extension is only a fallback when
 * the bytes are inconclusive.
 */
enum class BookFormat(val label: String, val extensions: Set<String>) {
    EPUB("EPUB", setOf("epub")),
    PDF("PDF", setOf("pdf")),
    MOBI("MOBI", setOf("mobi", "azw", "azw3", "prc")),
    HTML("HTML", setOf("html", "htm", "xhtml")),
    CBZ("CBZ", setOf("cbz")),
    CBR("CBR", setOf("cbr")),
    UNKNOWN("Unknown", emptySet());

    /** Rendered as flowing text, so themes and font scaling apply. */
    val isReflowable: Boolean get() = this == EPUB || this == HTML || this == MOBI

    /** Rendered as fixed images, so only zoom applies. */
    val isPaged: Boolean get() = this == PDF || this == CBZ || this == CBR

    companion object {
        /** Enough bytes to cover every signature below. */
        const val SNIFF_BYTES = 68

        val readable: Set<BookFormat> = values().toSet() - UNKNOWN

        fun fromExtension(name: String): BookFormat {
            val ext = name.substringAfterLast('.', "").lowercase()
            return values().firstOrNull { ext in it.extensions } ?: UNKNOWN
        }

        /**
         * Identifies a file from its opening bytes, falling back to the name.
         *
         * The ZIP family needs a second look: EPUB, CBZ and a plain zip all
         * start `PK`, and only the archive's contents tell them apart.
         */
        suspend fun sniff(reader: RangeReader, name: String = ""): BookFormat {
            val size = reader.size()
            if (size <= 0) return fromExtension(name)
            val head = reader.read(0, minOf(SNIFF_BYTES.toLong(), size) - 1)
            return sniff(head, name) { runCatching { ZipArchive.open(reader) }.getOrNull() }
        }

        /** Split out so the byte logic is testable without any I/O. */
        internal suspend fun sniff(
            head: ByteArray,
            name: String,
            openZip: suspend () -> ZipArchive?,
        ): BookFormat {
            if (head.startsWith("%PDF")) return PDF
            if (head.startsWith("Rar!")) return CBR
            // MOBI/PRC keep their type at offset 60 of the PalmDB header.
            if (head.size >= 68 && (head.ascii(60, 8) == "BOOKMOBI" || head.ascii(60, 8) == "TEXtREAd")) {
                return MOBI
            }
            if (head.startsWith("PK")) {
                val zip = openZip()
                    ?: return fromExtension(name).takeIf { it == CBZ || it == EPUB } ?: UNKNOWN
                return when {
                    // The one entry every EPUB must contain.
                    zip.contains("META-INF/container.xml") -> EPUB
                    zip.names { it.isImage() }.isNotEmpty() -> CBZ
                    else -> fromExtension(name)
                }
            }
            // HTML has no signature worth trusting; look for a root element.
            val text = String(head, Charsets.ISO_8859_1).trimStart().lowercase()
            if (text.startsWith("<!doctype html") || text.startsWith("<html") || text.startsWith("<?xml")) {
                return HTML
            }
            return fromExtension(name)
        }

        internal fun String.isImage(): Boolean {
            val ext = substringAfterLast('.', "").lowercase()
            return ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
        }

        private fun ByteArray.startsWith(prefix: String): Boolean {
            if (size < prefix.length) return false
            return prefix.indices.all { this[it].toInt().toChar() == prefix[it] }
        }

        private fun ByteArray.ascii(at: Int, len: Int): String =
            if (at + len > size) "" else String(this, at, len, Charsets.ISO_8859_1)
    }
}
