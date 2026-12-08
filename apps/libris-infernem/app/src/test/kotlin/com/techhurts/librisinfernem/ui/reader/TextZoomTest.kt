package com.techhurts.librisinfernem.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the text size setting reaches the page.
 *
 * It goes through the WebView's own zoom rather than a CSS rule, because a rule
 * on `body` is inherited and inheritance loses to any publisher stylesheet that
 * states a size in points or pixels. Most of them do, which is why the slider
 * appeared to do nothing at all while line spacing and margins worked.
 */
class TextZoomTest {

    @Test
    fun `the scale becomes a zoom percentage`() {
        assertEquals(100, textZoomFor(ReaderTypography(fontScale = 1f)))
        assertEquals(150, textZoomFor(ReaderTypography(fontScale = 1.5f)))
        assertEquals(60, textZoomFor(ReaderTypography(fontScale = 0.6f)))
    }

    @Test
    fun `a scale outside the engine's range is clamped, not ignored`() {
        // Out of range is silently dropped by the WebView, which would leave
        // the setting doing nothing at one end of its own slider.
        assertEquals(50, textZoomFor(ReaderTypography(fontScale = 0.1f)))
        assertEquals(300, textZoomFor(ReaderTypography(fontScale = 9f)))
    }

    @Test
    fun `every size the slider offers is within range`() {
        val range = ReaderTypography.FONT_SCALE_RANGE
        listOf(range.start, 1f, range.endInclusive).forEach { scale ->
            val zoom = textZoomFor(ReaderTypography(fontScale = scale))
            assertEquals(
                "scale $scale should not need clamping",
                (scale * 100).toInt(),
                zoom,
            )
        }
    }

    @Test
    fun `the stylesheet no longer tries to set a size itself`() {
        // Two mechanisms fighting over the same thing is how this broke; the
        // CSS states a neutral 100% and leaves it to the zoom.
        val rules = ReaderStyle.css(ReaderTheme.LIGHT, ReaderTypography(fontScale = 1.8f))
        assertTrue(rules, rules.contains("font-size: 100%"))
        assertFalse("a scaled font-size crept back in", rules.contains("font-size: 180%"))
        // text-size-adjust: none would suppress the zoom entirely.
        assertFalse(rules, rules.contains("text-size-adjust: none"))
    }
}
