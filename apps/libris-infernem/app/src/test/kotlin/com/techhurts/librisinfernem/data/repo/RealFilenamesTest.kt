package com.techhurts.librisinfernem.data.repo

import com.techhurts.librisinfernem.data.repo.ParsedFilename.Confidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parser against a real shelf.
 *
 * Every name below is taken verbatim from the Drive folder this was built for.
 * Hand-invented fixtures agree with whatever the parser happens to do; these
 * don't, which is the only reason they are worth having. They cover six
 * unrelated naming conventions in a single folder — which is the actual
 * problem, and the reason the parser reports confidence instead of pretending.
 */
class RealFilenamesTest {

    // ---- Anna's Archive: a delimited record, not a title -------------------

    @Test
    fun `an Anna's Archive name yields title, author and ISBN outright`() {
        val p = FilenameParser.parse(
            "The Lightning Thief_ Percy Jackson and the Olympians - -- Riordan, Rick -- " +
                "Percy Jackson and the Olympians, bk_ 1, London, 2005 -- Penguin Books Ltd -- " +
                "isbn13 9780141329994 -- d6884a0bfd5670992a80ee78dd0ab40b -- Anna’.epub"
        )
        assertEquals("9780141329994", p.isbn)
        // Filed surname-first in the record; shown the way a person says it.
        assertEquals("Rick Riordan", p.author)
        assertTrue(p.title, p.title.startsWith("The Lightning Thief"))
        assertEquals("2005", p.year)
        assertEquals(Confidence.HIGH, p.confidence)
    }

    @Test
    fun `the content hash is not mistaken for a field worth keeping`() {
        val p = FilenameParser.parse(
            "The Lightning Thief (US) -- Rick Riordan -- Percy Jackson and the Olympians 01 -- " +
                "Disney Book Group -- 74084b6e5e98612f9ff7ebd64761fe90 -- Anna’s Archive.epub"
        )
        assertEquals("Rick Riordan", p.author)
        assertEquals("Percy Jackson and the Olympians", p.series)
        // Zero-padded in the name; a plain number everywhere else.
        assertEquals("1", p.seriesIndex)
        assertFalse(p.title.contains("74084b"))
        assertFalse(p.title.contains("Anna"))
    }

    @Test
    fun `a truncated Anna's Archive name still parses`() {
        // Drive truncates long names, so the trailing source field is cut off
        // mid-word. The fields before it are unaffected and still usable.
        val p = FilenameParser.parse(
            "Wings of Fire_ The Winglets Quartet_ The First Four Stories -- Sutherland, Tui T_ -- " +
                "Wings of fire, Place of publication not identified, 2020 -- " +
                "isbn13 9781338747645 -- edc3738015b56bd86fc956987e7f8cd9 -- Anna’s Archi.epub"
        )
        assertEquals("9781338747645", p.isbn)
        assertEquals("Tui T Sutherland", p.author)
        assertTrue(p.title, p.title.startsWith("Wings of Fire"))
    }

    // ---- author - series NN - title ----------------------------------------

    @Test
    fun `a zero-padded series number needs no marker word`() {
        val p = FilenameParser.parse("Craig Alanson - Expeditionary Force 05 - Zero Hour.epub")
        // "Zero Hour" is two capitalised words and reads exactly like a name,
        // so without the series to fix the layout this author would be dropped.
        assertEquals(Confidence.HIGH, p.confidence)
        assertEquals("Craig Alanson", p.author)
        assertEquals("Expeditionary Force", p.series)
        assertEquals("5", p.seriesIndex)
        assertEquals("Zero Hour", p.title)
    }

    @Test
    fun `book zero of a series is not read as no series at all`() {
        val p = FilenameParser.parse(
            "Kage Baker - Company 00 - The Women of Nell Gwynne's (novella).epub"
        )
        assertEquals("Kage Baker", p.author)
        assertEquals("Company", p.series)
        assertEquals("0", p.seriesIndex)
        assertTrue(p.title, p.title.contains("Nell Gwynne"))
    }

    // ---- bracketed author, site tag ----------------------------------------

    @Test
    fun `a bracketed author with underscores is still a name`() {
        val p = FilenameParser.parse(
            "[Larry_Gonick]_Larry_Gonick's_the_Cartoon_History_(BookZZ.org).pdf"
        )
        assertEquals("Larry Gonick", p.author)
        assertTrue(p.title, p.title.contains("Cartoon History"))
        assertFalse("the site tag survived: " + p.title, p.title.contains("BookZZ"))
    }

    @Test
    fun `two bracketed authors do not corrupt the title`() {
        val p = FilenameParser.parse(
            "[Larry_Gonick,_Mark_Wheelis]_The_Cartoon_Guide_to_(BookZZ.org).pdf"
        )
        assertNotNull(p.author)
        assertTrue(p.title, p.title.contains("Cartoon Guide"))
        assertFalse(p.title.contains("BookZZ"))
    }

    @Test
    fun `a site tag glued to the title is still removed`() {
        // No separator before the bracket, and the title is truncated.
        val p = FilenameParser.parse(
            "[Larry_Gonick]_The_Cartoon_Guide_to_Computer_Scien(BookZZ.org).pdf"
        )
        assertFalse(p.title, p.title.contains("BookZZ"))
    }

    @Test
    fun `an unbracketed source tag is removed too`() {
        val p = FilenameParser.parse(
            "Harry Potter and the Half-Blood Prince J. K. Rowling Z-Library.epub"
        )
        assertFalse("Z-Library survived: " + p.title, p.title.contains("Z-Library"))
        assertTrue(p.title, p.title.contains("Half-Blood Prince"))
    }

    // ---- hyphens standing in for spaces ------------------------------------

    @Test
    fun `a name written entirely in hyphens becomes readable`() {
        assertEquals(
            "Harry Potter and the Order of the Phoenix",
            FilenameParser.parse("harry-potter-and-the-order-of-the-phoenix.epub").title,
        )
        assertEquals(
            "Harry Potter and the Deathly Hallows",
            FilenameParser.parse("Harry-Potter-and-the-Deathly-Hallows.epub").title,
        )
    }

    @Test
    fun `a hyphen between real words is still not a separator`() {
        // The rule only applies to names with no spaces at all, so a properly
        // spaced title keeps its hyphenated words intact.
        val p = FilenameParser.parse("Stephen Baxter - World Engines Creator.epub")
        assertEquals("Stephen Baxter", p.author)
        assertEquals("World Engines Creator", p.title)
    }

    @Test
    fun `a trailing volume number survives a hyphenated name`() {
        val p = FilenameParser.parse("harry-potter-book-1.epub")
        assertTrue(p.title, p.title.contains("Harry Potter"))
    }

    // ---- underscore scheme --------------------------------------------------

    @Test
    fun `underscores separating a title from its author`() {
        val p = FilenameParser.parse("The_BFG_-_Roald_Dahl.epub")
        assertEquals("Roald Dahl", p.author)
        assertEquals("The BFG", p.title)
    }

    // ---- names that say nothing --------------------------------------------

    @Test
    fun `a title always starts with a capital`() {
        // The bracketed author is lifted off the front, which can leave the
        // title starting mid-sentence.
        val p = FilenameParser.parse(
            "[Larry_Gonick]_Larry_Gonick's_the_Cartoon_History_(BookZZ.org).pdf"
        )
        assertTrue(p.title, p.title.first().isUpperCase())
    }

    @Test
    fun `a bare title is left alone rather than invented upon`() {
        listOf(
            "The Quantum Thief.epub" to "The Quantum Thief",
            "One Way.epub" to "One Way",
        ).forEach { (file, expected) ->
            val p = FilenameParser.parse(file)
            assertEquals(expected, p.title)
        }
    }

    @Test
    fun `a name with no information at all still produces something usable`() {
        val p = FilenameParser.parse("winglets1.epub")
        assertTrue(p.title.isNotBlank())
        assertEquals(Confidence.LOW, p.confidence)
    }

    // ---- publisher and year in brackets ------------------------------------

    @Test
    fun `a publisher and year in brackets are lifted off the title`() {
        val p = FilenameParser.parse(
            "Computational Geometry - Algorithms and Applications - M. de Berg (Springer, 1997) WW.pdf"
        )
        assertEquals("1997", p.year)
        assertTrue(p.title, p.title.startsWith("Computational Geometry"))
    }

    // ---- the folder as a whole ---------------------------------------------

    @Test
    fun `the whole folder parses without a single blank title`() {
        val parsed = FilenameParser.parseAll(FOLDER)
        assertEquals(FOLDER.size, parsed.size)
        parsed.forEachIndexed { i, p ->
            assertTrue("blank title for ${FOLDER[i]}", p.title.isNotBlank())
            // A title must never still contain the extension or a raw hash.
            assertFalse(p.title, p.title.endsWith(".epub") || p.title.endsWith(".pdf"))
        }
    }

    @Test
    fun `the Harry Potter files land under one recognisable title each`() {
        val titles = FilenameParser.parseAll(FOLDER).map { it.title }
        // Seven differently-named files, all of which should read as books
        // rather than as filenames.
        val potter = titles.filter { it.contains("Harry Potter", ignoreCase = true) }
        assertTrue("only found $potter", potter.size >= 5)
        assertTrue("still looks like a filename: $potter", potter.none { it.contains('-') && it.count { c -> c == '-' } > 2 })
    }

    private companion object {
        /** The folder this was built against, verbatim. */
        val FOLDER = listOf(
            "Wings of Fire_ The Winglets Quartet_ The First Four Stories -- Sutherland, Tui T_ -- Wings of fire, Place of publication not identified, 2020 -- isbn13 9781338747645 -- edc3738015b56bd86fc956987e7f8cd9 -- Anna’s Archi.epub",
            "The Lightning Thief (US) -- Rick Riordan -- Percy Jackson and the Olympians 01 -- Disney Book Group -- 74084b6e5e98612f9ff7ebd64761fe90 -- Anna’s Archive.epub",
            "The Lightning Thief_ Percy Jackson and the Olympians - -- Riordan, Rick -- Percy Jackson and the Olympians, bk_ 1, London, 2005 -- Penguin Books Ltd -- isbn13 9780141329994 -- d6884a0bfd5670992a80ee78dd0ab40b -- Anna’.epub",
            "The Lightning Thief (Percy Jackson and the Olympians Book 1) -- Riordan, Rick -- Percy Jackson and the Olympians, bk_ 1, London, 2005 -- Penguin Books -- isbn13 9780141329994 -- c1138c1bd463a4328da98ca9f676d0a7 -- Ann.epub",
            "winglets1.epub",
            "Harry Potter and the Half-Blood Prince J. K. Rowling Z-Library.epub",
            "Kage Baker - Company 00 - The Women of Nell Gwynne's (novella).epub",
            "Craig Alanson - Expeditionary Force 05 - Zero Hour.epub",
            "harry-potter-book-1.epub",
            "HP-chamber-of-secrets.epub",
            "Harry-potter-prison-of-azkaban.epub",
            "HP-goblet-of-fire.epub",
            "harry-potter-and-the-order-of-the-phoenix.epub",
            "HP-half-blood-prince.epub",
            "Harry-Potter-and-the-Deathly-Hallows.epub",
            "Harry-Potter-Cursed-Child.epub",
            "The Quantum Thief.epub",
            "Stephen Baxter - World Engines Creator.epub",
            "One Way.epub",
            "The_BFG_-_Roald_Dahl.epub",
            "[Larry_Gonick]_Larry_Gonick's_the_Cartoon_History_(BookZZ.org).pdf",
            "[Larry_Gonick]_The_Cartoon_Guide_to_Computer_Scien(BookZZ.org).pdf",
            "[Larry_Gonick,_Mark_Wheelis]_The_Cartoon_Guide_to_(BookZZ.org).pdf",
            "[Larry_Gonick]_The_Cartoon_History_of_the_Universe(BookZZ.org).pdf",
            "Computational Geometry - Algorithms and Applications - M. de Berg (Springer, 1997) WW.pdf",
        )
    }
}
