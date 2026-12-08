package com.techhurts.librisinfernem.data.format

import kotlinx.serialization.Serializable

/**
 * One entry in a book's table of contents.
 *
 * The audiobook original addressed chapters by milliseconds; a book addresses
 * them by locator, whose meaning depends on the format — see [BookLocator].
 */
@Serializable
data class TocEntry(
    val title: String,
    val locator: String,
    /** Nesting level, so a contents sheet can indent sub-sections. */
    val depth: Int = 0,
)

/**
 * Where you are in a book.
 *
 * Opaque by design: only the reader for a given format interprets it, and every
 * layer between here and the database just carries the string. `progress` is
 * carried alongside so the library can draw a progress bar without any format
 * knowledge at all.
 */
object BookLocator {

    /** Reflowable formats: which spine document, and how far into it. */
    fun reflowable(spineIndex: Int, charOffset: Int): String = "$spineIndex:$charOffset"

    /** Paged formats: simply the page. */
    fun page(index: Int): String = index.toString()

    fun spineIndexOf(locator: String?): Int =
        locator?.substringBefore(':')?.toIntOrNull() ?: 0

    fun charOffsetOf(locator: String?): Int =
        locator?.substringAfter(':', "")?.toIntOrNull() ?: 0

    fun pageOf(locator: String?): Int = locator?.toIntOrNull() ?: 0
}

/**
 * Everything a probe can learn about a book without rendering it.
 *
 * Mirrors what `M4bMetadata` carried for audiobooks, minus the time-shaped
 * fields: `pageCount` stands in for duration, and the table of contents
 * replaces the chapter list.
 */
data class BookMetadata(
    val format: BookFormat,
    val title: String? = null,
    val author: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val language: String? = null,
    val releaseDate: String? = null,
    val isbn: String? = null,
    val series: String? = null,
    val seriesIndex: String? = null,
    val subjects: List<String> = emptyList(),
    /** Pages for fixed formats; an estimate from character count otherwise. */
    val pageCount: Int = 0,
    val toc: List<TocEntry> = emptyList(),
    val cover: ByteArray? = null,
    val coverMime: String? = null,
    /**
     * True when the file is readable but locked by DRM. The library still shows
     * it, so a locked book looks like a book rather than a scanning failure.
     */
    val drmProtected: Boolean = false,
    /** Bytes pulled over the wire, for the scanning diagnostics. */
    val bytesRead: Long = 0,
) {
    // ByteArray in a data class: identity comparison is the honest default, and
    // equality is never used on this type.
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}
