package com.techhurts.librisinfernem.ui.library

import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.LibraryRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilteringTest {

    private var nextKey = 0

    private fun row(
        key: String = "md5:${nextKey++}",
        title: String = "A Book",
        author: String? = "An Author",
        series: String? = null,
        releaseDate: String? = null,
        progress: Float? = null,
        pageCount: Int = 400,
        format: String = "EPUB",
        finishedAt: Long? = null,
        downloadState: Int? = DownloadState.NONE,
        addedAt: Long = 0,
        lastPlayedAt: Long? = null,
    ) = LibraryRow(
        bookKey = key,
        title = title,
        author = author,
        series = series,
        releaseDate = releaseDate,
        coverPath = null,
        coverColor = null,
        pageCount = pageCount,
        format = format,
        drmProtected = false,
        metadataState = 1,
        addedAt = addedAt,
        lastPlayedAt = lastPlayedAt,
        finishedAt = finishedAt,
        progress = progress,
        downloadState = downloadState,
        sizeBytes = 1000,
        sourceCount = 1,
    )

    // ---- search ------------------------------------------------------------

    @Test
    fun `a blank query matches everything`() {
        assertTrue(LibraryFiltering.matchesQuery(row(), ""))
        assertTrue(LibraryFiltering.matchesQuery(row(), "   "))
    }

    @Test
    fun `search is case-insensitive across the fields that matter`() {
        val r = row(
            title = "Project Hail Mary",
            author = "Andy Weir",
            series = "Standalone",
            format = "PDF",
        )
        assertTrue(LibraryFiltering.matchesQuery(r, "hail"))
        assertTrue(LibraryFiltering.matchesQuery(r, "ANDY"))
        assertTrue(LibraryFiltering.matchesQuery(r, "standalone"))
        // The format is searchable: "pdf" is a real way to narrow a mixed shelf.
        assertTrue(LibraryFiltering.matchesQuery(r, "pdf"))
        assertFalse(LibraryFiltering.matchesQuery(r, "martian"))
    }

    @Test
    fun `search ignores surrounding whitespace`() {
        assertTrue(LibraryFiltering.matchesQuery(row(title = "The Martian"), "  martian "))
    }

    @Test
    fun `search tolerates missing fields`() {
        val r = row(author = null, series = null)
        assertFalse(LibraryFiltering.matchesQuery(r, "anything"))
    }

    // ---- filters -----------------------------------------------------------

    @Test
    fun `in progress excludes barely-started books`() {
        assertFalse(
            LibraryFiltering.matchesFilter(row(progress = 0.001f), LibraryFilter.IN_PROGRESS),
        )
        assertTrue(
            LibraryFiltering.matchesFilter(row(progress = 0.30f), LibraryFilter.IN_PROGRESS),
        )
    }

    @Test
    fun `a finished book is not in progress`() {
        val r = row(progress = 0.97f, finishedAt = 12345)
        assertFalse(LibraryFiltering.matchesFilter(r, LibraryFilter.IN_PROGRESS))
        assertTrue(LibraryFiltering.matchesFilter(r, LibraryFilter.FINISHED))
    }

    @Test
    fun `not started covers both null and negligible positions`() {
        assertTrue(LibraryFiltering.matchesFilter(row(progress = null), LibraryFilter.NOT_STARTED))
        assertTrue(LibraryFiltering.matchesFilter(row(progress = 0.001f), LibraryFilter.NOT_STARTED))
        assertFalse(
            LibraryFiltering.matchesFilter(row(progress = 0.10f), LibraryFilter.NOT_STARTED),
        )
    }

    @Test
    fun `downloaded matches only completed downloads`() {
        assertTrue(
            LibraryFiltering.matchesFilter(
                row(downloadState = DownloadState.DONE), LibraryFilter.DOWNLOADED,
            ),
        )
        assertFalse(
            LibraryFiltering.matchesFilter(
                row(downloadState = DownloadState.RUNNING), LibraryFilter.DOWNLOADED,
            ),
        )
        assertFalse(
            LibraryFiltering.matchesFilter(
                row(downloadState = DownloadState.MISSING), LibraryFilter.DOWNLOADED,
            ),
        )
    }

    @Test
    fun `all matches everything`() {
        assertTrue(LibraryFiltering.matchesFilter(row(), LibraryFilter.ALL))
        assertTrue(LibraryFiltering.matchesFilter(row(finishedAt = 1), LibraryFilter.ALL))
    }

    // ---- sorting -----------------------------------------------------------

    @Test
    fun `title sort is alphabetical`() {
        val rows = listOf(
            row(key = "c", title = "Zebra"),
            row(key = "a", title = "Apple"),
            row(key = "b", title = "Mango"),
        )
        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.TITLE)
        assertEquals(listOf("Apple", "Mango", "Zebra"), sorted.map { it.title })
    }

    @Test
    fun `title sort ignores accents and case`() {
        val rows = listOf(
            row(key = "1", title = "Zoo"),
            row(key = "2", title = "Élan"),
            row(key = "3", title = "apple"),
        )
        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.TITLE)
        assertEquals(listOf("apple", "Élan", "Zoo"), sorted.map { it.title })
    }

    @Test
    fun `recent sort puts the most recently played first`() {
        val rows = listOf(
            row(key = "a", title = "Old", lastPlayedAt = 100),
            row(key = "b", title = "Newest", lastPlayedAt = 900),
            row(key = "c", title = "Never", lastPlayedAt = null),
        )
        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.RECENT)
        assertEquals(listOf("Newest", "Old", "Never"), sorted.map { it.title })
    }

    @Test
    fun `author sort puts books with no author last`() {
        val rows = listOf(
            row(key = "a", title = "Unknown", author = null),
            row(key = "b", title = "Weir", author = "Andy Weir"),
            row(key = "c", title = "Chambers", author = "Becky Chambers"),
        )
        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.AUTHOR)
        assertEquals(listOf("Weir", "Chambers", "Unknown"), sorted.map { it.title })
    }

    @Test
    fun `length sort puts the longest first`() {
        val rows = listOf(
            row(key = "a", title = "Short", pageCount = 120),
            row(key = "b", title = "Long", pageCount = 900),
        )
        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.LENGTH)
        assertEquals(listOf("Long", "Short"), sorted.map { it.title })
    }

    @Test
    fun `added sort puts the newest addition first`() {
        val rows = listOf(
            row(key = "a", title = "First", addedAt = 100),
            row(key = "b", title = "Latest", addedAt = 500),
        )
        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.ADDED)
        assertEquals(listOf("Latest", "First"), sorted.map { it.title })
    }

    // ---- release dates -----------------------------------------------------

    @Test
    fun `release dates of every shape become comparable`() {
        // Embedded tags give a bare year; Audnexus gives a full date.
        assertEquals(20210504L, LibraryFiltering.releaseSortKey("2021-05-04"))
        assertEquals(20210000L, LibraryFiltering.releaseSortKey("2021"))
        assertEquals(20210504L, LibraryFiltering.releaseSortKey("2021-05-04T00:00:00.000Z"))
        assertEquals(19950101L, LibraryFiltering.releaseSortKey("1995-01-01"))
    }

    @Test
    fun `a bare year sorts before that year's dated releases`() {
        val bare = LibraryFiltering.releaseSortKey("2021")!!
        val dated = LibraryFiltering.releaseSortKey("2021-05-04")!!
        assertTrue(bare < dated)
    }

    @Test
    fun `unusable dates have no sort key`() {
        assertEquals(null, LibraryFiltering.releaseSortKey(null))
        assertEquals(null, LibraryFiltering.releaseSortKey(""))
        assertEquals(null, LibraryFiltering.releaseSortKey("unknown"))
        // A plausible-looking number that isn't a year.
        assertEquals(null, LibraryFiltering.releaseSortKey("12"))
    }

    @Test
    fun `the year is extracted for display`() {
        assertEquals("2021", LibraryFiltering.releaseYear("2021-05-04"))
        assertEquals("1995", LibraryFiltering.releaseYear("1995"))
        assertEquals(null, LibraryFiltering.releaseYear("no idea"))
    }

    @Test
    fun `release sort is newest first with unknown dates last`() {
        val rows = listOf(
            row(key = "a", title = "Old", releaseDate = "1995"),
            row(key = "b", title = "Unknown", releaseDate = null),
            row(key = "c", title = "Newest", releaseDate = "2021-05-04"),
            row(key = "d", title = "Middle", releaseDate = "2013-10-01"),
        )

        val sorted = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.RELEASE)

        assertEquals(listOf("Newest", "Middle", "Old", "Unknown"), sorted.map { it.title })
    }

    // ---- combined ----------------------------------------------------------

    @Test
    fun `search filter and sort compose`() {
        val rows = listOf(
            row(key = "1", title = "Hail Mary", author = "Andy Weir", progress = 0.30f),
            row(key = "2", title = "The Martian", author = "Andy Weir", progress = 0f),
            row(key = "3", title = "Artemis", author = "Andy Weir", progress = 0.50f),
            row(key = "4", title = "Hyperion", author = "Dan Simmons", progress = 0.40f),
        )

        val result = LibraryFiltering.apply(
            rows, "weir", LibraryFilter.IN_PROGRESS, LibrarySort.TITLE,
        )

        assertEquals(listOf("Artemis", "Hail Mary"), result.map { it.title })
    }

    @Test
    fun `an empty library stays empty`() {
        assertTrue(
            LibraryFiltering.apply(emptyList(), "x", LibraryFilter.ALL, LibrarySort.TITLE).isEmpty(),
        )
    }

    @Test
    fun `filtering does not lose or duplicate rows`() {
        val rows = (1..50).map { row(key = "k$it", title = "Book $it") }
        val result = LibraryFiltering.apply(rows, "", LibraryFilter.ALL, LibrarySort.TITLE)
        assertEquals(50, result.size)
        assertEquals(50, result.map { it.bookKey }.distinct().size)
    }
}
