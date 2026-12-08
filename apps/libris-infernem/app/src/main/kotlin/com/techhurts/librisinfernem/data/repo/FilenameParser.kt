package com.techhurts.librisinfernem.data.repo

import java.util.Locale

/**
 * What can be read out of a filename alone.
 *
 * Confidence is carried alongside because a guess and a certainty must not be
 * treated the same: a high-confidence author is worth showing in the library
 * immediately, while a low-confidence one is only worth using as a search term.
 */
data class ParsedFilename(
    val title: String,
    val author: String? = null,
    val series: String? = null,
    val seriesIndex: String? = null,
    val year: String? = null,
    val isbn: String? = null,
    val asin: String? = null,
    val confidence: Confidence = Confidence.LOW,
) {
    enum class Confidence {
        /** A recognised layout: an identifier, or an unambiguous author/title split. */
        HIGH,

        /** A plausible split that could be the wrong way round. */
        MEDIUM,

        /** Nothing but a cleaned-up name. */
        LOW,
    }

    /** The query to send to a metadata source when asking about this file. */
    val searchQuery: String
        get() = listOfNotNull(title, author).joinToString(" ").trim()
}

/**
 * Makes sense of ebook filenames, which are not standardised in any way.
 *
 * The audiobook library this was forked from had one consistent scheme —
 * `Author_Title_ASIN.m4b` — and a parser that assumed it. A shelf of PDFs has no
 * such luck: the same folder holds `Author - Title.epub`, `Title (Author).pdf`,
 * `Title.Author.2019.Retail.epub`, and names still carrying the site that
 * produced them.
 *
 * Two things follow from that. First, this recognises the layouts that actually
 * turn up and then stops guessing — a wrong author files a book under the wrong
 * letter in the A-Z index, which is worse than no author at all, so every result
 * says how sure it is. Second, [parseAll] exists: a single ambiguous name is
 * unknowable, but a *folder* of them usually isn't, because the part that
 * repeats across many files is the author.
 *
 * Pure and exhaustively tested. Nothing here throws; the worst outcome is a
 * tidied filename as the title, which is what the library showed before.
 */
object FilenameParser {

    // ---- entry points ------------------------------------------------------

    fun parse(name: String): ParsedFilename {
        val stem = name.substringBeforeLast('.', name)

        // Anna's Archive names are a delimited record rather than a title, and
        // guessing at them would throw away fields that are simply stated.
        annasArchive(stem)?.let { return it }

        val asin = BookIdentity.extractAsin(stem)
        val isbn = BookIdentity.extractIsbn(stem)

        var work = stem
        asin?.let { work = work.replace(it, " ") }
        isbn?.let { work = work.replace(it, " ") }

        // Whether the file follows the underscore scheme decides how far the
        // guessing is allowed to go later on.
        val underscored = '_' in work && " - " !in work

        // Separators first: everything downstream reads words, and it cannot do
        // that while they are still glued together by dots or underscores.
        work = normaliseSeparators(work)

        val year = YEAR.find(work)?.groupValues?.get(1)

        // Brackets are read before the noise pass, which strips the brackets
        // themselves off the groups it decides to keep.
        val bracketed = takeBracketedAuthor(work)
        work = stripNoise(bracketed.rest)
        year?.let { work = YEAR_STRIP.replace(work, " ") }
        work = WHITESPACE.replace(work, " ").trim(' ', '-', ',')

        var parts = work.split(" - ").map { it.trim() }.filter { it.isNotBlank() }
        val series = extractSeries(parts)
        parts = series.rest

        val split = splitAuthorAndTitle(
            parts,
            allowLeadingName = underscored,
            // `Author - Series 05 - Title` is a convention, not a coin flip:
            // once the series has been lifted out of the middle, the part before
            // it is the author by position. Without this, a title that happens
            // to look like a name — "Zero Hour" — leaves the split ambiguous and
            // the author is thrown away.
            authorIsFirst = series.name != null,
        )
        val author = bracketed.author ?: split.author
        val identified = asin != null || isbn != null

        return ParsedFilename(
            title = tidyCase(split.title).ifBlank { name },
            author = author?.let { tidyCase(unswapSurname(it)) },
            series = series.name?.let(::tidyCase),
            seriesIndex = series.index,
            year = year,
            isbn = isbn,
            asin = asin,
            confidence = when {
                // An identifier makes the name moot: the real record is about
                // to replace whatever was guessed here.
                identified -> ParsedFilename.Confidence.HIGH
                // A name in brackets is unambiguous by position.
                bracketed.author != null -> ParsedFilename.Confidence.HIGH
                else -> split.confidence
            },
        )
    }

    /**
     * The `Title -- Author -- Series -- Publisher -- isbn13 X -- md5 -- source`
     * layout that Anna's Archive writes.
     *
     * Worth a dedicated path rather than heuristics: the fields are positional
     * and explicit, so the title and author are *known* rather than guessed,
     * and the ISBN it states is the single most valuable thing in the name.
     */
    internal fun annasArchive(stem: String): ParsedFilename? {
        if (" -- " !in stem) return null
        val fields = stem.split(" -- ").map { it.trim() }.filter { it.isNotBlank() }
        if (fields.size < 3) return null

        val title = cleanField(fields[0])
        val author = cleanField(fields[1]).takeIf { it.isNotBlank() }
        if (title.isBlank()) return null

        var isbn: String? = null
        var series: String? = null
        var seriesIndex: String? = null
        var year: String? = null

        fields.drop(2).forEach { field ->
            when {
                BookIdentity.extractIsbn(field) != null ->
                    isbn = isbn ?: BookIdentity.extractIsbn(field)

                // The content hash, which is not part of anything readable.
                MD5_HEX.matches(field) -> Unit

                // A trailing number turns a publication field into a series.
                series == null -> {
                    SERIES_TRAILING_NUMBER.find(cleanField(field))?.let { m ->
                        series = m.groupValues[1].trim(' ', ',')
                        seriesIndex = m.groupValues[2].trimStart('0').ifBlank { "0" }
                    }
                }
            }
            year = year ?: YEAR.find(field)?.groupValues?.get(1)
        }

        return ParsedFilename(
            title = tidyCase(title),
            author = author?.let { tidyCase(unswapSurname(it)) },
            series = series?.let(::tidyCase),
            seriesIndex = seriesIndex,
            year = year,
            isbn = isbn,
            // The layout is explicit, so nothing here is a guess.
            confidence = ParsedFilename.Confidence.HIGH,
        )
    }

    /** Underscores stand in for the `:` and `.` a filename can't hold. */
    private fun cleanField(field: String): String =
        WHITESPACE.replace(field.replace('_', ' '), " ").trim(' ', ',', '-', ':')

    /**
     * Turns "Riordan, Rick" back into "Rick Riordan".
     *
     * Catalogue records file authors surname-first; every screen in the app
     * shows them the way a person would say them.
     */
    internal fun unswapSurname(author: String): String {
        val parts = author.split(',').map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size != 2) return author
        // Suffixes are not given names: "King, Jr." must not become "Jr. King".
        if (parts[1].lowercase(Locale.ROOT).trimEnd('.') in SUFFIXES) return author
        return "${parts[1]} ${parts[0]}"
    }

    private val SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv", "phd", "md")

    private val MD5_HEX = Regex("""^[a-f0-9]{32}$""", RegexOption.IGNORE_CASE)
    private val SERIES_TRAILING_NUMBER = Regex("""^(.*?[a-z].*?)\s+(\d{1,3})$""", RegexOption.IGNORE_CASE)

    /**
     * Parses a whole folder, letting the files disambiguate each other.
     *
     * `Ancillary Justice - Ann Leckie` and `Ann Leckie - Ancillary Justice` are
     * identical in shape; nothing in either name says which half is the author.
     * But across a folder the answer is obvious — the fragment that appears
     * beside many different titles is the author, and the one that appears once
     * is a title. That is the single most useful thing available for a shelf
     * that was never named to a scheme.
     *
     * Only ambiguous results are revised, and only ever to the side the folder
     * agrees on; a name that parsed cleanly on its own is left alone.
     */
    fun parseAll(names: List<String>): List<ParsedFilename> {
        val parsed = names.map { parse(it) }

        // Count every name-shaped fragment across the folder, from both halves
        // of every file. Counting only the halves already chosen as authors
        // would be circular — in a folder where every name is ambiguous, no
        // fragment would ever get a vote and nothing could be resolved.
        val votes = HashMap<String, Int>()
        fun vote(fragment: String?) {
            val key = fragment?.lowercase(Locale.ROOT) ?: return
            if (!looksLikeAuthor(fragment)) return
            votes[key] = (votes[key] ?: 0) + 1
        }
        parsed.forEach { p ->
            vote(p.author)
            // A title only counts as a candidate when it could pass for a name.
            vote(p.title)
        }

        return parsed.map { p ->
            if (p.confidence != ParsedFilename.Confidence.MEDIUM) return@map p

            val chosen = p.author?.lowercase(Locale.ROOT)
            val alternative = p.title.lowercase(Locale.ROOT).takeIf { looksLikeAuthor(p.title) }
            val chosenVotes = chosen?.let { votes[it] } ?: 0
            val alternativeVotes = alternative?.let { votes[it] } ?: 0

            when {
                // The folder says the other half is the fragment that recurs,
                // so that is the author and this file had them the wrong way up.
                alternativeVotes > chosenVotes ->
                    p.copy(
                        title = p.author.orEmpty(),
                        author = p.title,
                        confidence = ParsedFilename.Confidence.HIGH,
                    )

                // Corroborated by at least one other file in the folder.
                chosenVotes > 1 -> p.copy(confidence = ParsedFilename.Confidence.HIGH)

                else -> p
            }
        }
    }

    // ---- noise -------------------------------------------------------------

    /**
     * Tokens that cannot be part of a real title, so they can go anywhere in a
     * name and still be junk: site names, format markers, tool names.
     */
    private val ALWAYS_NOISE = listOf(
        "true pdf", "truepdf", "z-lib.org", "z-library", "z-lib", "zlib",
        "libgen", "annas-archive", "anna's archive", "bookzz.org", "bookzz",
        "calibre", "azw3", "epub", "mobi", "cbz", "cbr", "pdf", "v1.0", "v2.0",
    )

    /**
     * Words that are junk in brackets or trailing, but are perfectly ordinary
     * inside a title — "The Retail Revolution" is a real book.
     */
    private val CONTEXTUAL_NOISE = setOf(
        "retail", "ebook", "e-book", "unabridged", "abridged", "audiobook",
        "scan", "scanned", "ocr", "reprint", "converted", "kindle",
        "1st edition", "2nd edition",
    )

    private val BRACKETED = Regex("""[\[({]([^\[\]{}()]*)[\])}]""")
    private val TRAILING_TAG = Regex("""(?<=\s)[A-Z]{2,3}$""")
    private val YEAR = Regex("""(?:^|\D)((?:1[6-9]|20)\d{2})(?:\D|$)""")
    private val YEAR_STRIP = Regex("""[\[({]?\b(?:1[6-9]|20)\d{2}\b[\])}]?""")

    internal fun stripNoise(input: String): String {
        // Bracketed groups first: inside brackets, everything noisy goes.
        var out = BRACKETED.replace(input) { match ->
            val inner = match.groupValues[1].trim()
            if (isNoiseGroup(inner)) " " else " ${match.groupValues[1]} "
        }

        // Unbracketed: only the tokens that can never be part of a title.
        ALWAYS_NOISE.forEach { phrase ->
            out = out.replace(Regex("""(?i)(?<![\w-])${Regex.escape(phrase)}(?![\w-])"""), " ")
        }

        // A bare two- or three-letter all-caps token at the end is a release
        // group's initials, never part of a title.
        out = TRAILING_TAG.replace(out.trimEnd(' ', '-', '.', ','), " ")

        // Contextual noise is removed only where it trails the whole name,
        // which is where a release tag sits and a title word never does.
        var changed = true
        while (changed) {
            changed = false
            val trimmed = out.trim(' ', '-', '.', ',', '_')
            CONTEXTUAL_NOISE.forEach { word ->
                val suffix = Regex("""(?i)(?<![\w-])${Regex.escape(word)}$""")
                if (suffix.containsMatchIn(trimmed)) {
                    out = suffix.replace(trimmed, " ")
                    changed = true
                }
            }
        }
        return out
    }

    private fun isNoiseGroup(inner: String): Boolean {
        if (inner.isBlank()) return true
        // "(Springer, 1997)" is an imprint and a date — publication data, which
        // belongs in the fields rather than glued onto the title.
        if (YEAR.containsMatchIn(inner)) return true
        val lower = inner.lowercase(Locale.ROOT)
        val squashed = lower.replace(Regex("""[^a-z0-9]"""), "")
        if (ALWAYS_NOISE.any { it.replace(Regex("""[^a-z0-9]"""), "") == squashed }) return true
        if (lower in CONTEXTUAL_NOISE) return true
        // A group made only of noise words, such as "[retail epub]".
        val words = lower.split(Regex("""[\s,;_-]+""")).filter { it.isNotBlank() }
        return words.isNotEmpty() && words.all { it in CONTEXTUAL_NOISE || it in ALWAYS_NOISE }
    }

    // ---- brackets ----------------------------------------------------------

    internal data class BracketedAuthor(val author: String?, val rest: String)

    /**
     * A name in brackets is the author, by position rather than by guesswork.
     *
     * `Ancillary Justice (Ann Leckie).pdf` is unambiguous in a way that
     * `Ancillary Justice - Ann Leckie.pdf` is not, and taking it here saves the
     * later stages from having to guess at all.
     */
    internal fun takeBracketedAuthor(input: String): BracketedAuthor {
        BRACKETED.findAll(input).forEach { match ->
            val inner = match.groupValues[1].trim()
            if (looksLikeAuthor(inner)) {
                return BracketedAuthor(inner, input.removeRange(match.range))
            }
        }
        return BracketedAuthor(null, input)
    }

    // ---- separators --------------------------------------------------------

    /**
     * Turns whatever the file used as a word separator into spaces.
     *
     * Dots are the awkward case: they separate words in `Title.Author.2019` but
     * belong inside `J.R.R.`. Initials are protected first; every remaining dot
     * becomes a space.
     */
    internal fun normaliseSeparators(input: String): String {
        var s = input.replace('_', ' ')
        // A name with no spaces at all is using hyphens as its word separator:
        // "harry-potter-and-the-order-of-the-phoenix" is a sentence, not a
        // hyphenated word. Where spaces already exist, a hyphen is left alone.
        if (' ' !in s && s.count { it == '-' } >= 2) s = s.replace('-', ' ')
        s = INITIALS.replace(s) { "${it.groupValues[1]} ${it.groupValues[2]} " }
        s = s.replace('.', ' ')
        // Long dashes are always separators; a single hyphen inside a word
        // ("well-known") is part of the word and is left alone.
        s = LONG_DASH.replace(s, " - ")
        s = DOUBLE_HYPHEN.replace(s, " - ")
        return WHITESPACE.replace(s, " ").trim(' ', '-', '.', ',')
    }

    private val INITIALS = Regex("""\b([A-Z])\.\s*([A-Z])\.""")
    private val LONG_DASH = Regex("""\s*[–—]\s*""")
    private val DOUBLE_HYPHEN = Regex("""\s*-{2,}\s*""")
    private val WHITESPACE = Regex("""\s+""")

    // ---- series ------------------------------------------------------------

    private val SERIES_HASH = Regex("""(?i)^(.*?)\s*#\s*(\d{1,3})$""")
    private val SERIES_BOOK = Regex("""(?i)^(.*?)\s+book\s+(\d{1,3})$""")
    private val SERIES_REVERSED = Regex("""(?i)^book\s+(\d{1,3})\s+of\s+(.+)$""")

    /**
     * "Expeditionary Force 05", with nothing to mark it as a series but its
     * shape. Only trusted for a *middle* part, where a bare trailing number
     * can't be the title's own — "Fahrenheit 451" is a title, but nobody
     * writes `Author - Fahrenheit 451 - Something`.
     */
    private val SERIES_BARE_NUMBER = Regex("""^(.*?[A-Za-z].*?)\s+(\d{1,3})$""")

    internal data class Series(val name: String?, val index: String?, val rest: List<String>)

    /**
     * Finds the part of the name that is a series marker and lifts it out.
     *
     * Working on the dash-separated *parts* rather than the whole string is what
     * keeps `Terry Pratchett - Discworld #5 - Sourcery` from reading the author
     * as part of the series name.
     */
    internal fun extractSeries(parts: List<String>): Series {
        for ((i, part) in parts.withIndex()) {
            SERIES_REVERSED.find(part)?.let { m ->
                val rest = parts.withoutIndex(i)
                if (rest.isNotEmpty()) return Series(m.groupValues[2].trim(), m.groupValues[1], rest)
            }
            SERIES_HASH.find(part)?.let { m ->
                val rest = parts.withoutIndex(i)
                val name = m.groupValues[1].trim()
                if (rest.isNotEmpty() && name.isNotBlank()) return Series(name, m.groupValues[2], rest)
            }
            SERIES_BOOK.find(part)?.let { m ->
                val rest = parts.withoutIndex(i)
                val name = m.groupValues[1].trim()
                if (rest.isNotEmpty() && name.isNotBlank()) return Series(name, m.groupValues[2], rest)
            }
            // Unmarked, and so only believed between an author and a title.
            if (i in 1 until parts.size - 1) {
                SERIES_BARE_NUMBER.find(part)?.let { m ->
                    val rest = parts.withoutIndex(i)
                    return Series(
                        m.groupValues[1].trim(),
                        m.groupValues[2].trimStart('0').ifBlank { "0" },
                        rest,
                    )
                }
            }
        }
        return Series(null, null, parts)
    }

    private fun List<String>.withoutIndex(i: Int): List<String> =
        filterIndexed { index, _ -> index != i }

    // ---- author and title --------------------------------------------------

    internal data class Split(
        val title: String,
        val author: String?,
        val confidence: ParsedFilename.Confidence,
    )

    internal fun splitAuthorAndTitle(
        parts: List<String>,
        allowLeadingName: Boolean,
        authorIsFirst: Boolean = false,
    ): Split {
        if (parts.isEmpty()) return Split("", null, ParsedFilename.Confidence.LOW)

        if (parts.size >= 2) {
            val first = parts.first()
            val last = parts.last()

            if (authorIsFirst && looksLikeAuthor(first)) {
                return Split(
                    parts.drop(1).joinToString(" - "),
                    first,
                    ParsedFilename.Confidence.HIGH,
                )
            }

            return when {
                // "Ann Leckie - Ancillary Justice"
                looksLikeAuthor(first) && !looksLikeAuthor(last) ->
                    Split(parts.drop(1).joinToString(" - "), first, ParsedFilename.Confidence.HIGH)

                // "Ancillary Justice - Ann Leckie"
                looksLikeAuthor(last) && !looksLikeAuthor(first) ->
                    Split(parts.dropLast(1).joinToString(" - "), last, ParsedFilename.Confidence.HIGH)

                // One half carries an initial or a particle — "M de Berg" —
                // which a title essentially never does.
                nameSignal(last) > nameSignal(first) ->
                    Split(parts.dropLast(1).joinToString(" - "), last, ParsedFilename.Confidence.HIGH)

                nameSignal(first) > nameSignal(last) ->
                    Split(parts.drop(1).joinToString(" - "), first, ParsedFilename.Confidence.HIGH)

                // Both halves read like names with nothing to separate them.
                // Convention puts the author first, but this is a coin-flip
                // that only [parseAll] can settle — reported as a guess.
                looksLikeAuthor(first) ->
                    Split(parts.drop(1).joinToString(" - "), first, ParsedFilename.Confidence.MEDIUM)

                else -> Split(parts.joinToString(" - "), null, ParsedFilename.Confidence.LOW)
            }
        }

        val single = parts.single()

        // "Ancillary Justice by Ann Leckie"
        BY.find(single)?.let { match ->
            val author = match.groupValues[2].trim()
            if (looksLikeAuthor(author)) {
                return Split(match.groupValues[1].trim(), author, ParsedFilename.Confidence.HIGH)
            }
        }

        // The underscore scheme, with its separators now gone: the leading two
        // or three capitalised words are the author. Only attempted for files
        // that actually used that scheme — applied to a dot-separated name it
        // would confidently turn the first two words of a title into a person.
        if (allowLeadingName) {
            leadingName(single)?.let { (author, rest) ->
                if (rest.isNotBlank()) return Split(rest, author, ParsedFilename.Confidence.MEDIUM)
            }
        }

        return Split(single, null, ParsedFilename.Confidence.LOW)
    }

    private val BY = Regex("""(?i)^(.+?)\s+by\s+(.+)$""")

    /** Words that never start a person's name, but often start a title. */
    private val ARTICLES = setOf("the", "a", "an", "of", "and", "in", "on", "for", "to")

    /**
     * Words that no personal name begins with, so a fragment starting with one
     * is a title however name-shaped it otherwise looks. "How To" is two
     * capitalised words with no article, and it is a Randall Munroe book.
     */
    private val TITLE_OPENERS = setOf(
        "how", "why", "what", "when", "where", "who", "which",
        "my", "our", "your", "their", "his", "her", "its",
        "no", "not", "all", "every", "some", "one", "two", "three",
        "into", "under", "over", "before", "after", "against", "beyond",
    )

    /**
     * Whether a fragment reads like a person's name.
     *
     * Two to four capitalised words, no digits, no leading article. Deliberately
     * strict, for the reason given at the top of the file.
     */
    internal fun looksLikeAuthor(text: String): Boolean {
        val words = text.trim().split(WHITESPACE).filter { it.isNotBlank() }
        if (words.size !in 2..4) return false
        val first = words.first().lowercase(Locale.ROOT)
        if (first in ARTICLES || first in TITLE_OPENERS) return false
        if (words.any { word -> word.any(Char::isDigit) }) return false
        return words.all { word ->
            word.first().isUpperCase() || word.lowercase(Locale.ROOT) in NAME_PARTICLES
        }
    }

    private val NAME_PARTICLES = setOf("van", "von", "de", "del", "della", "di", "da", "le", "la")

    /**
     * Evidence that a fragment is a person rather than a title.
     *
     * A single-letter word is an initial, and a lowercase particle is part of a
     * surname. Titles contain neither, so either one settles a split that word
     * shape alone leaves ambiguous.
     */
    internal fun nameSignal(text: String): Int {
        if (!looksLikeAuthor(text)) return 0
        val words = text.trim().split(WHITESPACE).filter { it.isNotBlank() }
        var score = 0
        if (words.any { it.length == 1 && it.first().isLetter() }) score++
        if (words.any { it.lowercase(Locale.ROOT) in NAME_PARTICLES }) score++
        return score
    }

    /**
     * Splits `First Last Rest Of Title` into name and remainder.
     *
     * Shortest first: most authors have two names, and taking the longest
     * plausible run turns "Andy Weir Project Hail Mary" into a book by
     * "Andy Weir Project".
     */
    private fun leadingName(input: String): Pair<String, String>? {
        val words = input.split(" ").filter { it.isNotBlank() }
        for (size in 2..4) {
            if (words.size <= size) break
            val candidate = words.take(size).joinToString(" ")
            if (looksLikeAuthor(candidate)) {
                return candidate to words.drop(size).joinToString(" ")
            }
        }
        return null
    }

    // ---- presentation ------------------------------------------------------

    /**
     * Fixes capitalisation only when the whole string is clearly wrong.
     *
     * A name already in mixed case is left exactly as it is: re-casing would
     * turn "iRobot" into "Irobot" and "The DUNE Encyclopedia" into something
     * nobody wrote.
     */
    internal fun tidyCase(input: String): String {
        val cleaned = WHITESPACE.replace(input, " ").trim(' ', '-', ',', '.', '_')
        val letters = cleaned.filter(Char::isLetter)
        if (letters.isEmpty()) return cleaned
        val allOneCase = letters.all(Char::isUpperCase) || letters.all(Char::isLowerCase)
        if (!allOneCase) return cleaned.capitaliseFirst()

        return cleaned.split(" ").mapIndexed { i, word ->
            val lower = word.lowercase(Locale.ROOT)
            if (i > 0 && lower in ARTICLES) lower
            else lower.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }.joinToString(" ")
    }

    /**
     * Capitalises the opening word when it is plainly a lowercase word.
     *
     * Only when the first word has no capitals of its own: "the Cartoon
     * History" is a fragment left behind after an author was lifted off the
     * front and wants fixing, but "iRobot" and "eBay for Dummies" are spelled
     * the way their publishers spell them and must not be touched.
     */
    private fun String.capitaliseFirst(): String {
        val firstWord = substringBefore(' ')
        if (firstWord.any(Char::isUpperCase)) return this
        return replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }
}
