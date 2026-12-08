package com.techhurts.librisinfernem.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that decides whether a search result is the same book.
 *
 * This is the guard on the one operation that can quietly ruin a library: a
 * filename with no ISBN goes to a search, the search always returns *something*,
 * and accepting the wrong something rewrites the title, author, cover and
 * description of a book that was previously merely unlabelled. So the bar is
 * set here, and pinned here.
 */
class TitleSimilarityTest {

    private fun similar(a: String?, b: String?) = MetadataScanner.titleSimilarity(a, b)

    private fun matches(a: String?, b: String?) =
        similar(a, b) >= MetadataScanner.TITLE_MATCH_THRESHOLD

    @Test
    fun `an exact title matches`() {
        assertEquals(1f, similar("Ancillary Justice", "Ancillary Justice"), 0.001f)
    }

    @Test
    fun `case and punctuation are irrelevant`() {
        assertTrue(matches("ancillary justice", "Ancillary Justice!"))
        assertTrue(matches("Ancillary Justice", "ANCILLARY JUSTICE"))
    }

    @Test
    fun `a subtitle does not break the match`() {
        // The single most common shape: a bare filename against a catalogue
        // record that carries the series and volume in its title.
        assertTrue(matches("Ancillary Justice", "Ancillary Justice: Imperial Radch, Book 1"))
    }

    @Test
    fun `a dropped article does not break the match`() {
        assertTrue(matches("Martian", "The Martian"))
    }

    @Test
    fun `a different book by the same author is rejected`() {
        // The failure this guard exists for: searching "Andy Weir Artemis"
        // returns The Martian near the top, and taking it would be silent.
        assertTrue(!matches("Artemis", "The Martian"))
        assertTrue(!matches("Ancillary Justice", "Ancillary Sword"))
    }

    @Test
    fun `a sequel is not mistaken for its predecessor`() {
        assertTrue(!matches("Ancillary Mercy", "Ancillary Justice"))
    }

    @Test
    fun `nothing matches nothing`() {
        assertEquals(0f, similar(null, "Ancillary Justice"), 0.001f)
        assertEquals(0f, similar("Ancillary Justice", null), 0.001f)
        assertEquals(0f, similar("", ""), 0.001f)
    }

    @Test
    fun `a title of only stop words cannot match anything`() {
        // "The Book" carries no distinguishing word at all, so it must never
        // be treated as agreeing with something.
        assertEquals(0f, similar("The Book", "The Martian"), 0.001f)
    }

    @Test
    fun `short words are ignored rather than counted as agreement`() {
        assertTrue(!matches("It", "Its a Wonderful Life"))
    }

    @Test
    fun `author names compare by the same rule`() {
        assertTrue(similar("Ann Leckie", "Ann Leckie") >= MetadataScanner.AUTHOR_MATCH_THRESHOLD)
        assertTrue(
            "a surname in common is enough to agree",
            similar("A Leckie", "Ann Leckie") >= MetadataScanner.AUTHOR_MATCH_THRESHOLD,
        )
        assertTrue(
            "different authors must not agree",
            similar("Ann Leckie", "Andy Weir") < MetadataScanner.AUTHOR_MATCH_THRESHOLD,
        )
    }
}
