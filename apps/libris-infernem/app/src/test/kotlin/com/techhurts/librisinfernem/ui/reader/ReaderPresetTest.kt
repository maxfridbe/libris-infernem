package com.techhurts.librisinfernem.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The named page styles, and the typographic rules they exist to encode.
 *
 * A preset is a claim: choose "Paperback" and the text will read like a
 * paperback. These check the claims hold — and that the screen can always tell
 * which one, if any, is currently in force.
 */
class ReaderPresetTest {

    @Test
    fun `every preset is recognisable from its own values`() {
        // The chip highlights whichever preset matches; a preset that failed to
        // match itself would leave the screen showing none selected.
        ReaderPreset.entries.forEach { preset ->
            assertEquals(preset.name, preset, ReaderPreset.matching(preset.typography))
        }
    }

    @Test
    fun `no two presets are the same settings under different names`() {
        val distinct = ReaderPreset.entries.map { it.typography }.toSet()
        assertEquals(ReaderPreset.entries.size, distinct.size)
    }

    @Test
    fun `adjusting a preset leaves it behind rather than mislabelling it`() {
        val tweaked = ReaderPreset.PAPERBACK.typography.copy(fontScale = 1.9f)
        assertNull(ReaderPreset.matching(tweaked))
    }

    @Test
    fun `a print style indents rather than spacing its paragraphs`() {
        // Doing both is the typographic error the presets exist to prevent.
        listOf(ReaderPreset.PAPERBACK, ReaderPreset.HARDBACK, ReaderPreset.TWO_UP).forEach {
            val type = it.typography
            assertTrue(it.name, type.paragraphIndentEm > 0f)
            assertEquals(it.name, 0f, type.paragraphSpacingEm, 0.001f)
        }
    }

    @Test
    fun `a screen style spaces rather than indenting`() {
        listOf(ReaderPreset.ARTICLE, ReaderPreset.LARGE_PRINT, ReaderPreset.EASY_READING).forEach {
            val type = it.typography
            assertTrue(it.name, type.paragraphSpacingEm > 0f)
            assertEquals(it.name, 0f, type.paragraphIndentEm, 0.001f)
        }
    }

    @Test
    fun `justified text is always hyphenated`() {
        // Justification without hyphenation opens rivers of white space, which
        // is worse than not justifying at all.
        ReaderPreset.entries.filter { it.typography.justify }.forEach {
            assertTrue("${it.name} justifies without hyphenating", it.typography.hyphenate)
        }
    }

    @Test
    fun `large print is larger, and stops justifying`() {
        val large = ReaderPreset.LARGE_PRINT.typography
        assertTrue(large.fontScale > ReaderPreset.PAPERBACK.typography.fontScale)
        // At this size a straight right edge costs more than it returns.
        assertFalse(large.justify)
        assertFalse(large.hyphenate)
    }

    @Test
    fun `as published leaves the book's own type alone`() {
        assertEquals(ReaderFont.PUBLISHER, ReaderPreset.AS_PUBLISHED.typography.fontFamily)
    }

    @Test
    fun `every preset says what it is and what it does`() {
        ReaderPreset.entries.forEach {
            assertTrue(it.name, it.label.isNotBlank())
            assertTrue(it.name, it.description.isNotBlank())
        }
    }

    @Test
    fun `a stored name that no longer exists falls back rather than crashing`() {
        assertNull(ReaderPreset.from("SOMETHING_REMOVED"))
        assertNull(ReaderPreset.from(null))
        assertNotNull(ReaderPreset.from("PAPERBACK"))
    }

    // ---- layout ------------------------------------------------------------

    @Test
    fun `only scrolling is not paginated`() {
        assertTrue(ReaderTypography(layout = PageLayout.PAGED).paginated)
        assertTrue(ReaderTypography(layout = PageLayout.TWO_COLUMN).paginated)
        assertFalse(ReaderTypography(layout = PageLayout.SCROLL).paginated)
    }

    @Test
    fun `an unknown stored layout falls back to pages`() {
        assertEquals(PageLayout.PAGED, PageLayout.from("SOMETHING_ELSE"))
        assertEquals(PageLayout.PAGED, PageLayout.from(null))
        assertEquals(PageLayout.SCROLL, PageLayout.from("SCROLL"))
    }

    @Test
    fun `every layout explains itself to the reader`() {
        PageLayout.entries.forEach {
            assertTrue(it.name, it.label.isNotBlank())
            assertTrue(it.name, it.description.isNotBlank())
        }
    }
}
