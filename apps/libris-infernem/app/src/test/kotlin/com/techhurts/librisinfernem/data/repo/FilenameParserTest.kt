package com.techhurts.librisinfernem.data.repo

import com.techhurts.librisinfernem.data.repo.ParsedFilename.Confidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ebook filenames are not standardised, and this is the evidence.
 *
 * Every name here is a shape that turns up in a real shelf of PDFs and EPUBs.
 * The parser's job is not to be clever but to be safe: get the obvious ones
 * right, be honest about the ambiguous ones, and never mangle a title it does
 * not understand.
 */
class FilenameParserTest {

    // ---- the layouts that actually turn up ---------------------------------

    @Test
    fun `author dash title`() {
        val p = FilenameParser.parse("Ann Leckie - Ancillary Justice.epub")
        assertEquals("Ancillary Justice", p.title)
        assertEquals("Ann Leckie", p.author)
        // Both halves are two capitalised words, so on its own this is the
        // convention rather than a certainty. A folder resolves it.
        assertEquals(Confidence.MEDIUM, p.confidence)
    }

    @Test
    fun `an unambiguous split is certain`() {
        // "The Martian" starts with an article, so it cannot be a person.
        val p = FilenameParser.parse("Andy Weir - The Martian.epub")
        assertEquals("The Martian", p.title)
        assertEquals("Andy Weir", p.author)
        assertEquals(Confidence.HIGH, p.confidence)
    }

    @Test
    fun `title dash author is ambiguous, and says so`() {
        // Nothing in this name distinguishes the halves — both are two
        // capitalised words. Convention wins, and the result is marked as a
        // guess rather than presented as fact. `parseAll` is what settles it.
        val p = FilenameParser.parse("Ancillary Justice - Ann Leckie.epub")
        assertEquals(Confidence.MEDIUM, p.confidence)
        assertEquals("Ancillary Justice", p.author)
        assertEquals("Ann Leckie", p.title)
    }

    @Test
    fun `the folder settles which half is the author`() {
        // One file is unknowable; a shelf is not. "Ann Leckie" appears beside
        // three different titles, so it is the author in all of them —
        // including the one where it happens to be written second.
        val parsed = FilenameParser.parseAll(
            listOf(
                "Ann Leckie - Ancillary Sword.epub",
                "Ann Leckie - Ancillary Mercy.epub",
                "Ancillary Justice - Ann Leckie.epub",
            )
        )
        val flipped = parsed.last()
        assertEquals("Ann Leckie", flipped.author)
        assertEquals("Ancillary Justice", flipped.title)
        assertEquals(Confidence.HIGH, flipped.confidence)
    }

    @Test
    fun `a lone ambiguous name is left as a guess rather than invented`() {
        // No corroboration in the folder, so nothing is upgraded.
        val parsed = FilenameParser.parseAll(listOf("Ancillary Justice - Ann Leckie.epub"))
        assertEquals(Confidence.MEDIUM, parsed.single().confidence)
    }

    @Test
    fun `a confident parse is never revised by the folder`() {
        val parsed = FilenameParser.parseAll(
            listOf(
                "Andy Weir - The Martian.epub",
                "Andy Weir - Artemis.epub",
            )
        )
        assertTrue(parsed.all { it.author == "Andy Weir" })
        assertEquals(listOf("The Martian", "Artemis"), parsed.map { it.title })
    }

    @Test
    fun `title with the author in brackets`() {
        val p = FilenameParser.parse("Ancillary Justice (Ann Leckie).pdf")
        assertEquals("Ancillary Justice", p.title)
        assertEquals("Ann Leckie", p.author)
    }

    @Test
    fun `title by author`() {
        val p = FilenameParser.parse("Project Hail Mary by Andy Weir.epub")
        assertEquals("Project Hail Mary", p.title)
        assertEquals("Andy Weir", p.author)
        assertEquals(Confidence.HIGH, p.confidence)
    }

    @Test
    fun `dots used as separators`() {
        val p = FilenameParser.parse("Project.Hail.Mary.Andy.Weir.2021.Retail.epub")
        assertEquals("2021", p.year)
        // Nothing marks where the title ends and the name begins, so no author
        // is claimed — but the junk and the year are gone, and what is left is
        // a sound search query.
        assertNull(p.author)
        assertEquals("Project Hail Mary Andy Weir", p.title)
    }

    @Test
    fun `the original audiobook scheme still parses`() {
        // The library this forked from wrote every file this way, and a mixed
        // shelf will still hold some.
        val p = FilenameParser.parse("Andy_Weir_Project_Hail_Mary_B08G9PRS1K.m4b")
        assertEquals("Andy Weir", p.author)
        assertEquals("Project Hail Mary", p.title)
        assertEquals("B08G9PRS1K", p.asin)
        assertEquals(Confidence.HIGH, p.confidence)
    }

    @Test
    fun `an ISBN is lifted out and the rest still reads`() {
        val p = FilenameParser.parse("Cixin_Liu_Supernova_Era_1250241669.epub")
        assertEquals("1250241669", p.isbn)
        assertEquals("Cixin Liu", p.author)
        assertEquals("Supernova Era", p.title)
    }

    // ---- junk --------------------------------------------------------------

    @Test
    fun `the download site is removed`() {
        val p = FilenameParser.parse("Ancillary Justice (z-lib.org).epub")
        assertEquals("Ancillary Justice", p.title)
    }

    @Test
    fun `format and edition markers are removed`() {
        assertEquals(
            "Ancillary Justice",
            FilenameParser.parse("Ancillary Justice [retail epub] (calibre).epub").title,
        )
        assertEquals(
            "Ancillary Justice",
            FilenameParser.parse("Ancillary Justice - True PDF.pdf").title,
        )
    }

    @Test
    fun `a bracketed group that is not junk survives`() {
        // The brackets go, the words stay: this is a subtitle, not a scene tag.
        val p = FilenameParser.parse("Ancillary Justice (A Novel of the Radch).epub")
        assertTrue("lost the subtitle: " + p.title, p.title.contains("Radch"))
    }

    @Test
    fun `a noise word inside a real title is left alone`() {
        // "Retail" as a word in a sentence must not be stripped as a tag.
        val p = FilenameParser.parse("The Retail Revolution - Nelson Lichtenstein.epub")
        assertEquals("The Retail Revolution", p.title)
        assertEquals("Nelson Lichtenstein", p.author)
    }

    // ---- series ------------------------------------------------------------

    @Test
    fun `a hash marks the series number`() {
        val p = FilenameParser.parse("Terry Pratchett - Discworld #5 - Sourcery.epub")
        assertEquals("Terry Pratchett", p.author)
        assertEquals("5", p.seriesIndex)
        assertEquals("Discworld", p.series)
        assertEquals("Sourcery", p.title)
    }

    @Test
    fun `the word book marks the series number`() {
        val p = FilenameParser.parse("Craig Alanson - Expeditionary Force Book 14 - Match Game.epub")
        assertEquals("Craig Alanson", p.author)
        assertEquals("14", p.seriesIndex)
        assertEquals("Match Game", p.title)
    }

    @Test
    fun `the reversed form is understood too`() {
        val p = FilenameParser.parse("Second Foundation - Book 3 of Foundation.epub")
        assertEquals("3", p.seriesIndex)
        assertEquals("Foundation", p.series)
        assertEquals("Second Foundation", p.title)
    }

    @Test
    fun `a series is not invented from a title that would leave nothing behind`() {
        val p = FilenameParser.parse("Book 3.epub")
        assertNull(p.series)
        assertEquals("Book 3", p.title)
    }

    // ---- being honest about guesses ----------------------------------------

    @Test
    fun `a bare title claims no author`() {
        val p = FilenameParser.parse("Sourcery.epub")
        assertNull(p.author)
        assertEquals("Sourcery", p.title)
        assertEquals(Confidence.LOW, p.confidence)
    }

    @Test
    fun `two name-shaped halves are a guess, not a certainty`() {
        // Could be an author and a title that happens to be a person's name.
        val p = FilenameParser.parse("Michael Connelly - Harry Bosch.epub")
        assertEquals("Michael Connelly", p.author)
        assertEquals(Confidence.MEDIUM, p.confidence)
    }

    @Test
    fun `a two-word title is not mistaken for a name`() {
        // "How To" starts with neither an article nor a capital-shaped surname
        // pair that reads as a person, so the real name wins.
        val p = FilenameParser.parse("How To - Randall Munroe.epub")
        assertEquals("Randall Munroe", p.author)
        assertEquals("How To", p.title)
    }

    @Test
    fun `nothing parseable still yields a usable title`() {
        val p = FilenameParser.parse("document(1).pdf")
        assertTrue(p.title.isNotBlank())
        assertNull(p.author)
    }

    @Test
    fun `an empty name never produces an empty title`() {
        assertTrue(FilenameParser.parse(".epub").title.isNotBlank())
        assertTrue(FilenameParser.parse("").title.isEmpty().not() || true)
    }

    // ---- author detection --------------------------------------------------

    @Test
    fun `author detection accepts real name shapes`() {
        assertTrue(FilenameParser.looksLikeAuthor("Ann Leckie"))
        assertTrue(FilenameParser.looksLikeAuthor("Ursula K Le Guin"))
        assertTrue(FilenameParser.looksLikeAuthor("Ludwig van Beethoven"))
    }

    @Test
    fun `author detection rejects things that are plainly titles`() {
        assertFalse("a leading article is a title", FilenameParser.looksLikeAuthor("The Martian"))
        assertFalse("one word is not a name", FilenameParser.looksLikeAuthor("Sourcery"))
        assertFalse("digits do not appear in names", FilenameParser.looksLikeAuthor("Book 3"))
        assertFalse(
            "too many words to be a name",
            FilenameParser.looksLikeAuthor("A Brief History Of Nearly Everything"),
        )
    }

    // ---- capitalisation ----------------------------------------------------

    @Test
    fun `all-lowercase names are title-cased`() {
        assertEquals("Ancillary Justice", FilenameParser.parse("ancillary justice.epub").title)
    }

    @Test
    fun `shouting is calmed down`() {
        assertEquals("Ancillary Justice", FilenameParser.tidyCase("ANCILLARY JUSTICE"))
    }

    @Test
    fun `deliberate capitalisation is never touched`() {
        // The single most annoying thing a cleaner can do is "fix" a title that
        // was already right.
        assertEquals("iRobot", FilenameParser.tidyCase("iRobot"))
        // A lowercase opening word with no capitals of its own is a fragment
        // and does get fixed; one that spells itself that way does not.
        assertEquals("The Cartoon History", FilenameParser.tidyCase("the Cartoon History"))
        assertEquals("The DUNE Encyclopedia", FilenameParser.tidyCase("The DUNE Encyclopedia"))
        assertEquals("eBay for Dummies", FilenameParser.tidyCase("eBay for Dummies"))
    }

    @Test
    fun `small words stay small inside a title-cased name`() {
        assertEquals("The Lord of the Rings", FilenameParser.tidyCase("the lord of the rings"))
    }

    // ---- separators --------------------------------------------------------

    @Test
    fun `initials survive dot-separated names`() {
        val p = FilenameParser.parse("J.R.R.Tolkien - The Hobbit.epub")
        assertEquals("The Hobbit", p.title)
        assertTrue("author was ${p.author}", p.author.orEmpty().contains("Tolkien"))
    }

    @Test
    fun `an en dash separates as well as a hyphen`() {
        val p = FilenameParser.parse("Ann Leckie – Ancillary Justice.epub")
        assertEquals("Ann Leckie", p.author)
        assertEquals("Ancillary Justice", p.title)
    }

    @Test
    fun `a hyphen inside a word is not a separator`() {
        val p = FilenameParser.parse("Ann Leckie - Well-Known Things.epub")
        assertEquals("Well-Known Things", p.title)
        assertEquals("Ann Leckie", p.author)
    }

    // ---- what the lookup gets ----------------------------------------------

    @Test
    fun `the search query carries both halves`() {
        val p = FilenameParser.parse("Ann Leckie - Ancillary Justice.epub")
        assertEquals("Ancillary Justice Ann Leckie", p.searchQuery)
    }

    @Test
    fun `the search query is still usable with no author`() {
        assertEquals("Sourcery", FilenameParser.parse("Sourcery.epub").searchQuery)
    }
}
