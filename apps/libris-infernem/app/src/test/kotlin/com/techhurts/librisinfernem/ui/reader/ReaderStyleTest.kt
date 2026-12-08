package com.techhurts.librisinfernem.ui.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stylesheet injected into every rendered document.
 *
 * Kept testable because the alternative is finding out a book renders blank by
 * looking at a phone — which is exactly how the rules below were found.
 */
class ReaderStyleTest {

    private fun css(
        theme: ReaderTheme = ReaderTheme.LIGHT,
        type: ReaderTypography = ReaderTypography(),
    ) = ReaderStyle.css(theme, type)

    @Test
    fun `images are capped to the viewport rather than the body`() {
        // The bug this exists for: calibre sizes cover images `height: 100%`,
        // which against an auto-height body resolves to zero. The image is then
        // laid out, invisible, and indistinguishable from a book that failed to
        // open. The override has to win, so it has to be !important.
        val rules = css()
        assertTrue(rules, rules.contains("max-height: 100vh !important"))
        assertTrue(rules, rules.contains("height: auto !important"))
    }

    @Test
    fun `pagination never depends on measuring the view`() {
        // The height used to be read from WebView.height, which is zero until
        // the view is laid out — a different moment from when the style is
        // injected. Losing that race silently unpaginated the book. A viewport
        // unit is correct by construction.
        val rules = css(type = ReaderTypography(layout = PageLayout.PAGED))
        assertTrue(rules, rules.contains("height: 100vh"))
        assertFalse("a measured pixel height crept back in", rules.contains("px;"))
        assertTrue(rules, rules.contains("column-width:"))
    }

    @Test
    fun `continuous scrolling never paginates`() {
        val scrolling = css(type = ReaderTypography(layout = PageLayout.SCROLL))
        assertFalse(scrolling.contains("column-width"))
        assertTrue(scrolling.contains("overflow-x: hidden"))
    }

    @Test
    fun `the column pitch is exactly one screen`() {
        // The arithmetic that makes a page turn land on a column boundary:
        // column + gap must come to the screen's share, or every turn drifts
        // and the first letters of each line are clipped. This was a real bug,
        // visible the moment a page was turned.
        val margin = 8
        val paged = css(
            type = ReaderTypography(marginPercent = margin, layout = PageLayout.PAGED),
        )
        assertTrue(paged, paged.contains("column-width: calc(100vw - 16vw)"))
        assertTrue(paged, paged.contains("column-gap: 16vw"))

        // Two columns: each is half a screen wide, so a page is still one turn.
        val twoUp = css(
            type = ReaderTypography(marginPercent = margin, layout = PageLayout.TWO_COLUMN),
        )
        assertTrue(twoUp, twoUp.contains("column-width: calc(50vw - 16vw)"))
        assertTrue(twoUp, twoUp.contains("column-gap: 16vw"))
    }

    @Test
    fun `padding sits inside the page width`() {
        // Without border-box the side padding is added *outside* 100vw, so the
        // body is wider than the screen before a single column is laid out.
        val rules = css(type = ReaderTypography(layout = PageLayout.PAGED))
        assertTrue(rules, rules.contains("box-sizing: border-box"))
    }

    @Test
    fun `a zero margin still yields a whole-screen column`() {
        val edgeToEdge = css(
            type = ReaderTypography(marginPercent = 0, layout = PageLayout.PAGED),
        )
        assertTrue(edgeToEdge, edgeToEdge.contains("column-width: calc(100vw - 0vw)"))
        assertTrue(edgeToEdge, edgeToEdge.contains("column-gap: 0vw"))
    }

    @Test
    fun `paragraphs are separated the way the style asks`() {
        val print = css(
            type = ReaderTypography(paragraphIndentEm = 1.2f, paragraphSpacingEm = 0f),
        )
        assertTrue(print, print.contains("text-indent: 1.2em"))
        assertTrue(print, print.contains("margin-bottom: 0.0em"))

        val web = css(type = ReaderTypography(paragraphIndentEm = 0f, paragraphSpacingEm = 1f))
        assertTrue(web, web.contains("text-indent: 0.0em"))
        assertTrue(web, web.contains("margin-bottom: 1.0em"))
    }

    @Test
    fun `the paragraph after a heading is never indented`() {
        // An indent marks continuation, and there is nothing to continue from
        // at the start of a chapter.
        val rules = css(type = ReaderTypography(paragraphIndentEm = 1.5f))
        assertTrue(rules, rules.contains("h1 + p"))
        assertTrue(rules, rules.contains("text-indent: 0;"))
    }

    @Test
    fun `hyphenation follows the setting`() {
        assertTrue(css(type = ReaderTypography(hyphenate = true)).contains("hyphens: auto"))
        assertTrue(css(type = ReaderTypography(hyphenate = false)).contains("hyphens: manual"))
    }

    @Test
    fun `the preview sample is a whole document set by the same rules`() {
        // The preview has to be the real stylesheet, or it is a mock-up — a
        // promise the reader has not made.
        val paperback = ReaderPreset.PAPERBACK.typography
        val sample = ReaderStyle.sampleDocument(ReaderTheme.EASY, paperback)

        assertTrue(sample.startsWith("<!doctype html>"))
        // The sample is always laid out scrolling: a preview a few centimetres
        // tall cannot show a page turn, and what it is for is the type.
        assertTrue(
            sample.contains(
                ReaderStyle.css(ReaderTheme.EASY, paperback.copy(layout = PageLayout.SCROLL))
            )
        )
        // Real sentences of varying length: the thing being judged is where
        // lines break and how the indent reads.
        assertTrue(sample.contains("<p>"))
        assertTrue(sample.count { it == '<' } > 8)
    }

    @Test
    fun `every preset produces a usable stylesheet`() {
        ReaderPreset.entries.forEach { preset ->
            val rules = css(type = preset.typography)
            assertTrue(preset.name, rules.contains("font-size:"))
            assertTrue(preset.name, rules.contains("line-height:"))
            // A zero-height page would collapse the document entirely.
            assertFalse(preset.name, rules.contains("height: 0px"))
        }
    }

    @Test
    fun `each theme paints its own page`() {
        ReaderTheme.entries.forEach { theme ->
            val rules = css(theme)
            assertTrue(theme.name, rules.contains(theme.background))
            assertTrue(theme.name, rules.contains(theme.text))
        }
    }

    @Test
    fun `publisher colours are overridden so the theme actually applies`() {
        // Publisher stylesheets routinely hardcode black on white, which would
        // otherwise defeat dark mode entirely.
        val dark = css(ReaderTheme.DARK)
        assertTrue(dark.contains("color: ${ReaderTheme.DARK.text} !important"))
        assertTrue(dark.contains("color-scheme: dark"))
    }

    @Test
    fun `typography reaches the page`() {
        val big = css(type = ReaderTypography(fontScale = 1.5f, lineHeight = 2f, marginPercent = 12))
        // Text size is deliberately *not* here — it goes through the WebView's
        // zoom, because a CSS rule loses to publisher stylesheets. See
        // TextZoomTest.
        assertTrue(big.contains("line-height: 2.0"))
        assertTrue(big.contains("padding: 1.2em 12%"))
    }

    @Test
    fun `justification follows the setting`() {
        assertTrue(css(type = ReaderTypography(justify = true)).contains("text-align: justify"))
        assertTrue(css(type = ReaderTypography(justify = false)).contains("text-align: start"))
    }

    @Test
    fun `the gap is twice the margin, which is what makes a page turn land`() {
        // The turn steps by the scroller's client width, and that is only the
        // column pitch because the gap is exactly two margins:
        //
        //     pitch = content + gap = (client - 2m) + 2m = client
        //
        // Break this relationship and every turn drifts by the difference —
        // thirteen pixels a page, half a column after ten. It was a real bug,
        // and this is the invariant that fixes it.
        listOf(0, 5, 8, 13, 20).forEach { margin ->
            val rules = ReaderStyle.css(
                ReaderTheme.LIGHT,
                ReaderTypography(marginPercent = margin, layout = PageLayout.PAGED),
            )
            assertTrue("margin $margin", rules.contains("padding: 1.2em ${margin}vw !important"))
            assertTrue("margin $margin", rules.contains("column-gap: ${2 * margin}vw !important"))
        }
    }

    @Test
    fun `the page box outranks the publisher's own rules`() {
        // Real books zero the body padding with a class selector, which beats a
        // bare `body`. That silently breaks the pitch the page turn relies on,
        // so in paginated mode the geometry is taken rather than requested.
        val paged = ReaderStyle.css(ReaderTheme.LIGHT, ReaderTypography(layout = PageLayout.PAGED))
        listOf("margin: 0 !important", "padding: 1.2em 8vw !important",
               "column-width: calc(100vw - 16vw) !important", "column-gap: 16vw !important")
            .forEach { assertTrue(it, paged.contains(it)) }
    }

    @Test
    fun `scrolling mode leaves the publisher's box alone`() {
        // Nothing depends on the geometry when the page simply scrolls, so
        // there is no reason to override anything.
        val scrolling = ReaderStyle.css(
            ReaderTheme.LIGHT,
            ReaderTypography(layout = PageLayout.SCROLL),
        )
        assertFalse(scrolling, scrolling.contains("padding: 1.2em 8vw !important"))
    }
}
