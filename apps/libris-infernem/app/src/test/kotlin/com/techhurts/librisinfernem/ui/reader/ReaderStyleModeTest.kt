package com.techhurts.librisinfernem.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How much of a book's own styling survives.
 *
 * Publisher stylesheets are part of the book and some are carefully made; they
 * also hardcode colours, size text in points, and zero the page margins with
 * class selectors that outrank anything a reader can write. There is no single
 * right answer, so this is a choice — and each option has to actually mean what
 * it says.
 */
class ReaderStyleModeTest {

    private fun css(mode: ReaderStyleMode, type: ReaderTypography = ReaderTypography()) =
        ReaderStyle.css(ReaderTheme.DARK, type, mode)

    @Test
    fun `enhanced forces the theme over the publisher's colours`() {
        val rules = css(ReaderStyleMode.ENHANCED)
        assertTrue(rules, rules.contains("color: ${ReaderTheme.DARK.text} !important"))
    }

    @Test
    fun `original leaves the book's colours alone`() {
        // The whole point of the option: a designed book stays as designed.
        val rules = css(ReaderStyleMode.ORIGINAL)
        assertFalse(rules, rules.contains("color: ${ReaderTheme.DARK.text} !important"))
        assertFalse(rules, rules.contains("background-color: transparent !important"))
        assertFalse("link colour is the publisher's too", rules.contains("a { color:"))
    }

    @Test
    fun `original still keeps images from collapsing`() {
        // Not a style choice. A cover sized `height: 100%` against an
        // auto-height body is zero pixels tall in any mode, and a book that
        // shows nothing is not the book as published either.
        val rules = css(ReaderStyleMode.ORIGINAL)
        assertTrue(rules, rules.contains("max-height: 100vh !important"))
    }

    @Test
    fun `original still takes the page geometry, or turns would not land`() {
        // Colour and type are the publisher's; the box the pagination measures
        // is not negotiable, because a turn that misses is not a style choice.
        val rules = ReaderStyle.css(
            ReaderTheme.DARK,
            ReaderTypography(layout = PageLayout.PAGED),
            ReaderStyleMode.ORIGINAL,
        )
        assertTrue(rules, rules.contains("column-width:"))
        assertTrue(rules, rules.contains("column-gap:"))
    }

    @Test
    fun `every mode still paints the page itself`() {
        // Whatever the mode, the reader supplies the paper — otherwise a dark
        // theme would show a white page behind the text.
        ReaderStyleMode.entries.forEach { mode ->
            assertTrue(mode.name, css(mode).contains(ReaderTheme.DARK.background))
        }
    }

    @Test
    fun `an unknown stored mode falls back rather than crashing`() {
        assertEquals(ReaderStyleMode.ENHANCED, ReaderStyleMode.from("SOMETHING_ELSE"))
        assertEquals(ReaderStyleMode.ENHANCED, ReaderStyleMode.from(null))
        assertEquals(ReaderStyleMode.STRIPPED, ReaderStyleMode.from("STRIPPED"))
    }

    @Test
    fun `every mode explains itself`() {
        ReaderStyleMode.entries.forEach {
            assertTrue(it.name, it.label.isNotBlank())
            assertTrue(it.name, it.description.isNotBlank())
        }
    }

    // ---- page direction ----------------------------------------------------

    @Test
    fun `downward pages need no column layout at all`() {
        // Which is exactly why the option exists: nothing a publisher does to
        // the page box can misalign a turn that moves by one screen.
        val vertical = ReaderStyle.css(
            ReaderTheme.LIGHT,
            ReaderTypography(layout = PageLayout.VERTICAL_PAGED),
        )
        assertFalse(vertical, vertical.contains("column-width"))
        // A fixed window the reader scrolls, like the sideways form — but with
        // the text in ordinary flow rather than columns.
        assertTrue(vertical, vertical.contains("height: 100vh"))
        assertTrue(vertical, vertical.contains("overflow: hidden"))
    }

    @Test
    fun `only sideways pages are horizontal`() {
        assertTrue(PageLayout.PAGED.isHorizontal)
        assertTrue(PageLayout.TWO_COLUMN.isHorizontal)
        assertFalse(PageLayout.VERTICAL_PAGED.isHorizontal)
        assertFalse(PageLayout.SCROLL.isHorizontal)
    }

    @Test
    fun `downward pages are still pages`() {
        // Paginated but not horizontal: it turns, it just turns the other way.
        assertTrue(ReaderTypography(layout = PageLayout.VERTICAL_PAGED).paginated)
    }
}
