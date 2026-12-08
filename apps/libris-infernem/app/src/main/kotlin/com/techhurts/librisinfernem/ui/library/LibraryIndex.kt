package com.techhurts.librisinfernem.ui.library

import com.techhurts.librisinfernem.data.db.LibraryRow
import java.text.Normalizer
import java.util.Locale

/**
 * The A–Z buckets behind the library's fast-scroll rail.
 *
 * Pure and Android-free so the arithmetic the rail depends on can be tested
 * directly: a rail that disagrees with the list order sends you to the wrong
 * book, which is worse than having no rail at all.
 *
 * Every bucket is derived from [LibraryFiltering.sortKey] — the same function
 * the comparator sorts by — so the two cannot drift apart. As a second
 * safeguard [buckets] walks the already-sorted list and never lets a bucket go
 * backwards, so even an unforeseen collation quirk degrades to "that book was
 * absorbed into the previous letter" rather than a wrong jump.
 */
object LibraryIndex {

    /**
     * Below this the list is short enough to flick through, and a rail is just
     * clutter. Roughly 25 screens of scrolling in list mode.
     */
    const val MIN_ROWS_FOR_RAIL = 100

    /** Two letters is not an index. */
    const val MIN_BUCKETS_FOR_RAIL = 3

    /** Author sort, for books whose author is still unknown. */
    const val TAIL_LABEL = "?"

    /** Digits, symbols and non-Latin scripts. */
    const val OTHER_LABEL = "#"

    data class Bucket(
        val label: String,
        /** Index into the sorted row list of this bucket's first book. */
        val firstIndex: Int,
        val count: Int,
    )

    /**
     * The letter a sort key files under.
     *
     * Leading punctuation is skipped so `'Salem's Lot` files under S — the
     * collator treats a leading apostrophe as ignorable when ordering, so
     * taking the raw first character would drop a `#` entry into the middle of
     * the S run. Accents are folded to their base letter for the same reason:
     * `Élan` sorts among the Es, so it must be labelled E.
     */
    fun labelFor(sortKey: String?): String {
        if (sortKey.isNullOrBlank()) return TAIL_LABEL

        val meaningful = sortKey.trimStart { !it.isLetterOrDigit() }
        if (meaningful.isEmpty()) return OTHER_LABEL

        val folded = Normalizer.normalize(meaningful.substring(0, 1), Normalizer.Form.NFD)
            .firstOrNull { !it.isCombiningMark() }
            ?: return OTHER_LABEL

        val upper = folded.uppercaseChar()
        return when {
            upper in 'A'..'Z' -> upper.toString()
            else -> OTHER_LABEL
        }
    }

    /**
     * Groups an already-sorted list into contiguous letter runs.
     *
     * Returns nothing for a sort that isn't alphabetical, and never emits an
     * empty bucket: a letter that jumps nowhere is worse than a letter that
     * isn't drawn.
     */
    fun buckets(
        sortedRows: List<LibraryRow>,
        sort: LibrarySort,
        stripArticles: Boolean,
    ): List<Bucket> {
        if (!sort.isAlphabetical || sortedRows.isEmpty()) return emptyList()

        val out = ArrayList<Bucket>(28)
        var currentLabel: String? = null
        var currentStart = 0
        var lastOrdinal = Int.MIN_VALUE

        sortedRows.forEachIndexed { index, row ->
            var label = labelFor(LibraryFiltering.sortKey(row, sort, stripArticles))
            var ordinal = ordinalOf(label)

            // Never go backwards. If collation and labelling ever disagree,
            // absorb the row into the run it physically sits in.
            if (ordinal < lastOrdinal && currentLabel != null) {
                label = currentLabel!!
                ordinal = lastOrdinal
            }

            if (label != currentLabel) {
                currentLabel?.let { out += Bucket(it, currentStart, index - currentStart) }
                currentLabel = label
                currentStart = index
                lastOrdinal = ordinal
            }
        }
        currentLabel?.let { out += Bucket(it, currentStart, sortedRows.size - currentStart) }
        return out
    }

    /** `#` first, then A–Z, then the unknown tail — the order they sort in. */
    private fun ordinalOf(label: String): Int = when (label) {
        OTHER_LABEL -> 0
        TAIL_LABEL -> 27
        else -> label[0] - 'A' + 1
    }

    /**
     * Whether the rail is worth showing at all.
     *
     * Hidden while searching: a result set is short, and letters churning on
     * every keystroke is noise.
     */
    fun shouldShowRail(
        rowCount: Int,
        bucketCount: Int,
        sort: LibrarySort,
        searching: Boolean,
    ): Boolean = sort.isAlphabetical &&
        !searching &&
        rowCount >= MIN_ROWS_FOR_RAIL &&
        bucketCount >= MIN_BUCKETS_FOR_RAIL

    /**
     * Which bucket a row index falls in, for highlighting the letter you are
     * currently looking at. Binary search over the run starts.
     */
    fun bucketAt(buckets: List<Bucket>, itemIndex: Int): Int {
        if (buckets.isEmpty()) return -1
        var low = 0
        var high = buckets.lastIndex
        var answer = 0
        while (low <= high) {
            val mid = (low + high) / 2
            if (buckets[mid].firstIndex <= itemIndex) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }

    /**
     * Thins the drawn labels to fit the space available.
     *
     * Only the *drawing* is thinned. The rail maps a finger position across the
     * full bucket list, so a letter that isn't drawn is still reachable — and
     * the bubble names whichever letter you actually landed on. Sampling keeps
     * the first and last labels so the ends of the alphabet stay anchored.
     */
    fun elide(labels: List<String>, slots: Int): List<String> {
        if (slots <= 0) return emptyList()
        if (labels.size <= slots) return labels
        if (slots == 1) return listOf(labels.first())

        val last = labels.lastIndex
        return (0 until slots).map { slot ->
            labels[(slot.toLong() * last / (slots - 1)).toInt()]
        }
    }

    private fun Char.isCombiningMark(): Boolean =
        Character.getType(this).let {
            it == Character.NON_SPACING_MARK.toInt() ||
                it == Character.COMBINING_SPACING_MARK.toInt() ||
                it == Character.ENCLOSING_MARK.toInt()
        }

    /** Only used to keep the locale-sensitive uppercase honest. */
    private fun Char.uppercaseChar(): Char = toString().uppercase(Locale.ROOT).first()
}
