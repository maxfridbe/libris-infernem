package com.techhurts.librisinfernem.ui.library

import com.techhurts.librisinfernem.data.db.LibraryRow
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The letter index behind the fast-scroll rail.
 *
 * The bucket boundaries have to agree with the sort order exactly — a rail that
 * disagrees sends you to the wrong book, which is worse than no rail. The
 * invariant tests below are the ones that make that guarantee real rather than
 * asserted.
 */
class LibraryIndexTest {

    private var originalLocale: Locale? = null

    @Before
    fun pinLocale() {
        // Collation is locale-sensitive: on a Nordic default, Å/Ä/Ö sort after
        // Z and these expectations would flip. Pin it so the suite means the
        // same thing on CI and on a developer's machine.
        originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreLocale() {
        originalLocale?.let { Locale.setDefault(it) }
    }

    private var nextKey = 0

    private fun row(
        title: String = "A Book",
        author: String? = "An Author",
        key: String = "md5:${nextKey++}",
    ) = LibraryRow(
        bookKey = key,
        title = title,
        author = author,
        series = null,
        releaseDate = null,
        coverPath = null,
        coverColor = null,
        pageCount = 400,
        format = "EPUB",
        drmProtected = false,
        metadataState = 1,
        addedAt = 0,
        lastPlayedAt = null,
        finishedAt = null,
        progress = null,
        downloadState = null,
        sizeBytes = null,
        sourceCount = 1,
    )

    private fun titleBuckets(titles: List<String>, stripArticles: Boolean = false) =
        LibraryIndex.buckets(
            LibraryFiltering.apply(
                titles.map { row(title = it) },
                query = "",
                filter = LibraryFilter.ALL,
                sort = LibrarySort.TITLE,
                stripArticles = stripArticles,
            ),
            LibrarySort.TITLE,
            stripArticles,
        )

    // ---- labelling ---------------------------------------------------------

    @Test
    fun `a title files under its first letter`() {
        assertEquals("A", LibraryIndex.labelFor("Apple"))
        assertEquals("Z", LibraryIndex.labelFor("zebra"))
    }

    @Test
    fun `accented letters file with their base letter`() {
        // Élan sorts among the Es, so it has to be labelled E.
        assertEquals("E", LibraryIndex.labelFor("Élan"))
        assertEquals("A", LibraryIndex.labelFor("Ångström"))
        assertEquals("O", LibraryIndex.labelFor("Ötzi"))
    }

    @Test
    fun `digits and symbols share one bucket`() {
        assertEquals("#", LibraryIndex.labelFor("1984"))
        assertEquals("#", LibraryIndex.labelFor("14"))
    }

    @Test
    fun `leading punctuation is skipped rather than bucketed`() {
        // The collator ignores a leading apostrophe when ordering, so taking
        // the raw first character would drop a # entry into the middle of S.
        assertEquals("S", LibraryIndex.labelFor("'Salem's Lot"))
        assertEquals("H", LibraryIndex.labelFor("\"The Hobbit\"".removePrefix("\"The ")))
        assertEquals("M", LibraryIndex.labelFor("...Martian"))
    }

    @Test
    fun `non-latin scripts fall into the other bucket`() {
        assertEquals("#", LibraryIndex.labelFor("日本語"))
        assertEquals("#", LibraryIndex.labelFor("Привет"))
    }

    @Test
    fun `a missing sort key is the tail bucket`() {
        assertEquals("?", LibraryIndex.labelFor(null))
        assertEquals("?", LibraryIndex.labelFor("   "))
    }

    // ---- article stripping -------------------------------------------------

    @Test
    fun `leading articles are stripped when asked`() {
        assertEquals("M", LibraryIndex.labelFor(LibraryFiltering.titleSortKey("The Martian", true)))
        assertEquals(
            "D",
            LibraryIndex.labelFor(LibraryFiltering.titleSortKey("A Deepness in the Sky", true)),
        )
        assertEquals(
            "E",
            LibraryIndex.labelFor(LibraryFiltering.titleSortKey("An Ember in the Ashes", true)),
        )
    }

    @Test
    fun `stripping needs a word boundary`() {
        // Theodore and Anansi are not articles.
        assertEquals("Theodore Boone", LibraryFiltering.titleSortKey("Theodore Boone", true))
        assertEquals("Anansi Boys", LibraryFiltering.titleSortKey("Anansi Boys", true))
        assertEquals("Android", LibraryFiltering.titleSortKey("Android", true))
    }

    @Test
    fun `a title that is only an article keeps itself`() {
        assertEquals("The", LibraryFiltering.titleSortKey("The", true))
    }

    @Test
    fun `nothing is stripped when the setting is off`() {
        assertEquals("The Martian", LibraryFiltering.titleSortKey("The Martian", false))
        assertEquals("T", LibraryIndex.labelFor(LibraryFiltering.titleSortKey("The Martian", false)))
    }

    @Test
    fun `stripping rebalances a library full of The`() {
        // The real library this was built against had 27% of titles under T.
        val titles = listOf(
            "The Martian", "The Hobbit", "The Stand", "The Shining",
            "Dune", "Neuromancer",
        )
        val literal = titleBuckets(titles, stripArticles = false)
        val stripped = titleBuckets(titles, stripArticles = true)

        assertEquals(4, literal.first { it.label == "T" }.count)
        assertTrue("T should no longer dominate", stripped.none { it.label == "T" && it.count > 1 })
        assertEquals(setOf("D", "H", "M", "N", "S"), stripped.map { it.label }.toSet())
    }

    // ---- bucket invariants -------------------------------------------------

    @Test
    fun `buckets are contiguous and cover every row`() {
        val buckets = titleBuckets(listOf("Apple", "Avocado", "Banana", "Cherry", "Cranberry"))
        assertEquals(listOf("A", "B", "C"), buckets.map { it.label })
        assertEquals(listOf(0, 2, 3), buckets.map { it.firstIndex })
        assertEquals(5, buckets.sumOf { it.count })
    }

    @Test
    fun `first indices strictly increase`() {
        val titles = (1..200).map { "Book ${('A' + it % 26)}$it" }
        val buckets = titleBuckets(titles)
        buckets.zipWithNext { a, b ->
            assertTrue("indices must increase: $a then $b", b.firstIndex > a.firstIndex)
        }
    }

    @Test
    fun `no empty buckets are emitted`() {
        // K is absent from this set and must simply not appear.
        val buckets = titleBuckets(listOf("Apple", "Banana", "Lemon"))
        assertTrue(buckets.all { it.count > 0 })
        assertFalse(buckets.any { it.label == "K" })
    }

    @Test
    fun `every row in a bucket really carries that bucket's letter`() {
        // The guarantee the whole rail rests on, checked against the real
        // sorted output rather than a hand-built list.
        val titles = listOf(
            "'Salem's Lot", "1984", "Élan Vital", "The Martian", "Dune",
            "apple pie", "Zebra", "An Ember", "A Deepness", "Ångström",
            "Neuromancer", "14", "Ötzi", "The Stand", "Cryptonomicon",
        )
        val stripArticles = true
        val sorted = LibraryFiltering.apply(
            titles.map { row(title = it) },
            query = "",
            filter = LibraryFilter.ALL,
            sort = LibrarySort.TITLE,
            stripArticles = stripArticles,
        )
        val buckets = LibraryIndex.buckets(sorted, LibrarySort.TITLE, stripArticles)

        buckets.forEachIndexed { i, bucket ->
            val end = buckets.getOrNull(i + 1)?.firstIndex ?: sorted.size
            for (r in bucket.firstIndex until end) {
                val label = LibraryIndex.labelFor(
                    LibraryFiltering.sortKey(sorted[r], LibrarySort.TITLE, stripArticles),
                )
                assertEquals(
                    "row ${sorted[r].title} sits in ${bucket.label} but labels as $label",
                    bucket.label,
                    label,
                )
            }
        }
    }

    @Test
    fun `author sort sends unknown authors to the tail`() {
        val rows = LibraryFiltering.apply(
            listOf(
                row(title = "Known", author = "Becky Chambers"),
                row(title = "Unknown", author = null),
                row(title = "Also known", author = "Andy Weir"),
            ),
            query = "", filter = LibraryFilter.ALL, sort = LibrarySort.AUTHOR,
        )
        val buckets = LibraryIndex.buckets(rows, LibrarySort.AUTHOR, stripArticles = false)

        assertEquals(listOf("A", "B", "?"), buckets.map { it.label })
        assertEquals("?", buckets.last().label)
        assertEquals(1, buckets.last().count)
    }

    @Test
    fun `no tail bucket when every book has an author`() {
        val rows = LibraryFiltering.apply(
            listOf(row(author = "Andy Weir"), row(author = "Becky Chambers")),
            query = "", filter = LibraryFilter.ALL, sort = LibrarySort.AUTHOR,
        )
        val buckets = LibraryIndex.buckets(rows, LibrarySort.AUTHOR, stripArticles = false)
        assertFalse(buckets.any { it.label == "?" })
    }

    @Test
    fun `an empty library has no buckets`() {
        assertTrue(LibraryIndex.buckets(emptyList(), LibrarySort.TITLE, false).isEmpty())
    }

    @Test
    fun `non-alphabetical sorts produce no buckets at all`() {
        val rows = listOf(row(title = "Apple"), row(title = "Banana"))
        listOf(
            LibrarySort.RECENT, LibrarySort.RELEASE,
            LibrarySort.ADDED, LibrarySort.LENGTH,
        ).forEach {
            assertTrue("$it should not bucket", LibraryIndex.buckets(rows, it, false).isEmpty())
        }
    }

    // ---- bucketAt ----------------------------------------------------------

    @Test
    fun `bucketAt finds the bucket holding a row`() {
        val buckets = titleBuckets(listOf("Apple", "Avocado", "Banana", "Cherry", "Cranberry"))
        assertEquals(0, LibraryIndex.bucketAt(buckets, 0))
        assertEquals(0, LibraryIndex.bucketAt(buckets, 1))
        assertEquals(1, LibraryIndex.bucketAt(buckets, 2))
        assertEquals(2, LibraryIndex.bucketAt(buckets, 3))
        assertEquals(2, LibraryIndex.bucketAt(buckets, 4))
    }

    @Test
    fun `bucketAt copes with an empty index and out of range rows`() {
        assertEquals(-1, LibraryIndex.bucketAt(emptyList(), 3))
        val buckets = titleBuckets(listOf("Apple", "Banana"))
        assertEquals(0, LibraryIndex.bucketAt(buckets, -5))
        assertEquals(buckets.lastIndex, LibraryIndex.bucketAt(buckets, 9999))
    }

    // ---- gating ------------------------------------------------------------

    @Test
    fun `the rail needs an alphabetical sort`() {
        assertTrue(LibraryIndex.shouldShowRail(400, 20, LibrarySort.TITLE, searching = false))
        assertTrue(LibraryIndex.shouldShowRail(400, 20, LibrarySort.AUTHOR, searching = false))
        listOf(
            LibrarySort.RECENT, LibrarySort.RELEASE,
            LibrarySort.ADDED, LibrarySort.LENGTH,
        ).forEach {
            assertFalse("$it is not alphabetical", LibraryIndex.shouldShowRail(400, 20, it, false))
        }
    }

    @Test
    fun `the rail needs enough books to be worth it`() {
        assertFalse(LibraryIndex.shouldShowRail(99, 20, LibrarySort.TITLE, false))
        assertTrue(LibraryIndex.shouldShowRail(100, 20, LibrarySort.TITLE, false))
    }

    @Test
    fun `the rail needs more than a couple of letters`() {
        assertFalse(LibraryIndex.shouldShowRail(400, 2, LibrarySort.TITLE, false))
        assertTrue(LibraryIndex.shouldShowRail(400, 3, LibrarySort.TITLE, false))
    }

    @Test
    fun `the rail stays out of the way while searching`() {
        assertFalse(LibraryIndex.shouldShowRail(400, 20, LibrarySort.TITLE, searching = true))
    }

    // ---- elision -----------------------------------------------------------

    private val alphabet = ('A'..'Z').map { it.toString() }

    @Test
    fun `elision does nothing when everything fits`() {
        assertEquals(alphabet, LibraryIndex.elide(alphabet, 26))
        assertEquals(alphabet, LibraryIndex.elide(alphabet, 40))
    }

    @Test
    fun `elision returns exactly the slots available`() {
        assertEquals(10, LibraryIndex.elide(alphabet, 10).size)
        assertEquals(5, LibraryIndex.elide(alphabet, 5).size)
    }

    @Test
    fun `elision keeps both ends of the alphabet anchored`() {
        val thinned = LibraryIndex.elide(alphabet, 8)
        assertEquals("A", thinned.first())
        assertEquals("Z", thinned.last())
    }

    @Test
    fun `elision keeps the labels in order`() {
        val thinned = LibraryIndex.elide(alphabet, 9)
        assertEquals(thinned.sorted(), thinned)
    }

    @Test
    fun `elision copes with degenerate slot counts`() {
        assertTrue(LibraryIndex.elide(alphabet, 0).isEmpty())
        assertEquals(listOf("A"), LibraryIndex.elide(alphabet, 1))
        assertTrue(LibraryIndex.elide(emptyList(), 5).isEmpty())
    }
}
