package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * Comic archives: a bag of images in reading order.
 *
 * CBZ is a ZIP, so it costs the same tail read as an EPUB — the page count is
 * just the number of image entries, and the cover is the first one, both known
 * from the directory alone without fetching a single image.
 *
 * CBR is a RAR, which keeps no directory that can be read from the tail, so it
 * has to be downloaded before it can be opened at all.
 */
object ComicArchive {

    /**
     * Pages sort by name, because that is the only ordering a comic archive
     * carries — but plain string sorting puts "page10" before "page2", so
     * digit runs are compared numerically.
     */
    val PAGE_ORDER: Comparator<String> = Comparator { a, b -> naturalCompare(a, b) }

    suspend fun readZip(reader: RangeReader, includeCover: Boolean = true): BookMetadata {
        val zip = ZipArchive.open(reader)
        val pages = pagesOf(zip.names())
        var bytes = zip.bytesRead

        var cover: ByteArray? = null
        if (includeCover && pages.isNotEmpty()) {
            cover = runCatching { zip.read(pages.first()) }.getOrNull()
            bytes += cover?.size ?: 0
        }

        return BookMetadata(
            format = BookFormat.CBZ,
            // Archives carry no metadata worth the name; the filename is all
            // there is, and the library falls back to it anyway.
            pageCount = pages.size,
            cover = cover,
            coverMime = pages.firstOrNull()?.let(::mimeOf),
            bytesRead = bytes,
        )
    }

    /** Image entries in reading order, ignoring junk the archiver left behind. */
    fun pagesOf(names: List<String>): List<String> = names
        .filter { it.isImageEntry() }
        .sortedWith(PAGE_ORDER)

    private fun String.isImageEntry(): Boolean {
        val leaf = substringAfterLast('/')
        // macOS resource forks and Thumbs.db are not pages.
        if (leaf.startsWith("._") || leaf.equals("Thumbs.db", ignoreCase = true)) return false
        if (contains("__MACOSX/")) return false
        val ext = leaf.substringAfterLast('.', "").lowercase()
        return ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
    }

    internal fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    /** Compares digit runs as numbers so page2 precedes page10. */
    internal fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var x = i
                var y = j
                while (x < a.length && a[x].isDigit()) x++
                while (y < b.length && b[y].isDigit()) y++
                val na = a.substring(i, x).trimStart('0')
                val nb = b.substring(j, y).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val cmp = na.compareTo(nb)
                if (cmp != 0) return cmp
                i = x
                j = y
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
