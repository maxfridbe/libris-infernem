package com.techhurts.librisinfernem.ui.library

import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.LibraryRow
import java.text.Collator
import java.util.Locale

enum class LibraryFilter(val label: String) {
    ALL("All"),
    IN_PROGRESS("In progress"),
    NOT_STARTED("Not started"),
    FINISHED("Finished"),
    DOWNLOADED("Downloaded"),
}

enum class LibrarySort(val label: String) {
    RECENT("Recently read"),
    TITLE("Title"),
    AUTHOR("Author"),
    RELEASE("Release date"),
    ADDED("Date added"),
    LENGTH("Length"),
    ;

    /**
     * Whether the resulting order runs A-Z, and so can carry a letter index.
     * The rest sort by number or date, where letters would mean nothing.
     */
    val isAlphabetical: Boolean
        get() = this == TITLE || this == AUTHOR
}

/**
 * Search, filter and sort for the library, as pure functions over rows.
 *
 * Separated from the state holder so the behaviour a 400-book library depends
 * on can be tested without a database, a coroutine scope or an Android runtime.
 */
object LibraryFiltering {

    /**
     * Below this a book counts as "not started" rather than in progress.
     *
     * A fraction rather than a duration now: half a percent of a book is a page
     * or two, which is the same "opened it and put it down" the ten-second
     * audiobook threshold described.
     */
    const val MEANINGFUL_PROGRESS = 0.005f

    fun apply(
        rows: List<LibraryRow>,
        query: String,
        filter: LibraryFilter,
        sort: LibrarySort,
        stripArticles: Boolean = false,
    ): List<LibraryRow> = rows.asSequence()
        .filter { matchesQuery(it, query) }
        .filter { matchesFilter(it, filter) }
        .sortedWith(comparatorFor(sort, stripArticles))
        .toList()

    fun matchesQuery(row: LibraryRow, query: String): Boolean {
        if (query.isBlank()) return true
        val q = query.trim().lowercase(Locale.ROOT)
        // The format is searchable too: "pdf" is a real thing to filter a
        // mixed library by, and it costs nothing to include.
        return sequenceOf(row.title, row.author, row.series, row.format)
            .filterNotNull()
            .any { it.lowercase(Locale.ROOT).contains(q) }
    }

    fun matchesFilter(row: LibraryRow, filter: LibraryFilter): Boolean {
        val progress = row.progress ?: 0f
        return when (filter) {
            LibraryFilter.ALL -> true
            // A finished book is no longer "in progress" even though its
            // position is well past the threshold.
            LibraryFilter.IN_PROGRESS ->
                row.finishedAt == null && progress > MEANINGFUL_PROGRESS

            LibraryFilter.NOT_STARTED -> progress <= MEANINGFUL_PROGRESS
            LibraryFilter.FINISHED -> row.finishedAt != null
            LibraryFilter.DOWNLOADED -> row.downloadState == DownloadState.DONE
        }
    }

    /**
     * The string an alphabetical sort orders by, and the string the letter
     * index buckets on.
     *
     * Both read this one function on purpose. If the index derived its letter
     * separately, agreement with the sort would be a coincidence that breaks on
     * punctuation or collation quirks — and a rail that disagrees with the list
     * sends you to the wrong place. Returns null for a row that belongs in the
     * trailing "unknown" bucket, which today means an author-sorted book with
     * no author.
     */
    fun sortKey(row: LibraryRow, sort: LibrarySort, stripArticles: Boolean): String? =
        when (sort) {
            LibrarySort.TITLE -> titleSortKey(row.title, stripArticles)
            LibrarySort.AUTHOR -> row.author
            else -> null
        }

    /**
     * A title with its leading article removed, when asked.
     *
     * Worth the trouble: a quarter of a typical audiobook library starts with
     * "The", which piles a third of it under one letter and makes an index
     * useless. English only — article lists for other languages produce false
     * positives ("La Belle Sauvage" is fine, but "Der" collides with ordinary
     * German nouns) for very little gain here.
     */
    fun titleSortKey(title: String, stripArticles: Boolean): String {
        if (!stripArticles) return title
        val trimmed = title.trimStart().trimStart { !it.isLetterOrDigit() }
        ARTICLES.forEach { article ->
            if (trimmed.length > article.length &&
                trimmed.regionMatches(0, article, 0, article.length, ignoreCase = true)
            ) {
                // The trailing space in each article is the word boundary, so
                // "Theodore" and "Anansi" keep their own letters.
                val rest = trimmed.substring(article.length).trimStart { !it.isLetterOrDigit() }
                // A title that is nothing but an article keeps itself.
                return rest.ifBlank { title }
            }
        }
        return trimmed.ifBlank { title }
    }

    fun comparatorFor(
        sort: LibrarySort,
        stripArticles: Boolean = false,
    ): Comparator<LibraryRow> {
        // Locale-aware, so accented author names sort where a reader expects.
        val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
        return when (sort) {
            // The 0L matters: an Int literal here makes Kotlin infer a mixed
            // Comparable and the sort throws ClassCastException the moment a
            // never-played book appears.
            LibrarySort.RECENT -> compareByDescending<LibraryRow> { it.lastPlayedAt ?: 0L }
                .thenBy(collator) { it.title }

            LibrarySort.TITLE -> Comparator { a, b ->
                collator.compare(
                    sortKey(a, sort, stripArticles).orEmpty(),
                    sortKey(b, sort, stripArticles).orEmpty(),
                )
            }

            // Books with no author yet sort last rather than first.
            LibrarySort.AUTHOR -> compareBy<LibraryRow> { it.author == null }
                .thenBy(collator) { sortKey(it, sort, stripArticles).orEmpty() }
                .thenBy(collator) { titleSortKey(it.title, stripArticles) }

            // Newest first, and books with no known date sort to the end
            // rather than pretending to be from year zero.
            LibrarySort.RELEASE -> compareBy<LibraryRow> { releaseSortKey(it.releaseDate) == null }
                .thenByDescending { releaseSortKey(it.releaseDate) ?: 0L }
                .thenBy(collator) { it.title }

            LibrarySort.ADDED -> compareByDescending { it.addedAt }
            LibrarySort.LENGTH -> compareByDescending<LibraryRow> { it.pageCount }
        }
    }

    /**
     * Turns the assorted date shapes into one comparable number.
     *
     * Embedded tags give anything from `2022` to `2022-05-04` to a full
     * timestamp, so they are reduced to `yyyymmdd` with missing parts zeroed —
     * which keeps a bare year sorting just before that year's dated releases.
     */
    fun releaseSortKey(releaseDate: String?): Long? {
        val text = releaseDate?.trim().orEmpty()
        val year = YEAR.find(text)?.value?.toLongOrNull() ?: return null
        if (year < 1000 || year > 3000) return null

        val rest = text.substringAfter(year.toString(), "")
        val parts = MONTH_DAY.findAll(rest).take(2).map { it.value.toLong() }.toList()
        val month = parts.getOrNull(0)?.takeIf { it in 1..12 } ?: 0
        val day = parts.getOrNull(1)?.takeIf { it in 1..31 } ?: 0
        return year * 10_000 + month * 100 + day
    }

    /** The year alone, which is all a library row has room for. */
    fun releaseYear(releaseDate: String?): String? =
        releaseSortKey(releaseDate)?.let { (it / 10_000).toString() }

    /** Trailing space included: it is what makes the word boundary work. */
    private val ARTICLES = listOf("the ", "an ", "a ")

    private val YEAR = Regex("""\d{4}""")
    private val MONTH_DAY = Regex("""\d{1,2}""")
}
