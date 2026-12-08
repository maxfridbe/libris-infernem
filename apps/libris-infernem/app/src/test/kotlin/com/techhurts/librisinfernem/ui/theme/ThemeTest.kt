package com.techhurts.librisinfernem.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Themes are user-visible surface, and a palette that produces unreadable text
 * is a real bug rather than a matter of taste — so contrast is asserted, not
 * eyeballed.
 */
class ThemeTest {

    @Test
    fun `every theme has a stable id and a label`() {
        AppTheme.entries.forEach {
            assertTrue(it.id.isNotBlank())
            assertTrue(it.label.isNotBlank())
        }
        val ids = AppTheme.entries.map { it.id }
        assertEquals("theme ids must be unique", ids.size, ids.distinct().size)
    }

    @Test
    fun `themes are looked up by id and fall back safely`() {
        assertEquals(AppTheme.NORD, AppTheme.from("nord"))
        assertEquals(AppTheme.GRUVBOX, AppTheme.from("gruvbox"))
        // An id from a future version must not crash the app on startup.
        assertEquals(AppTheme.MIDNIGHT, AppTheme.from("no-such-theme"))
        assertEquals(AppTheme.MIDNIGHT, AppTheme.from(null))
    }

    @Test
    fun `dark modes are looked up by id and fall back safely`() {
        assertEquals(DarkMode.DARK, DarkMode.from("dark"))
        assertEquals(DarkMode.LIGHT, DarkMode.from("light"))
        assertEquals(DarkMode.SYSTEM, DarkMode.from("nonsense"))
        assertEquals(DarkMode.SYSTEM, DarkMode.from(null))
    }

    @Test
    fun `dark-only themes stay dark even when light is requested`() {
        AppTheme.entries.filter { it.darkOnly }.forEach { theme ->
            val light = theme.colorScheme(dark = false, null, null)
            assertTrue(
                "${theme.label} produced a light background",
                light.background.luminanceApprox() < 0.3f,
            )
        }
    }

    @Test
    fun `text is readable against the background in every theme`() {
        AppTheme.entries.filter { it != AppTheme.DYNAMIC }.forEach { theme ->
            listOf(true, false).forEach { dark ->
                val scheme = theme.colorScheme(dark, null, null)
                val contrast = contrastRatio(
                    scheme.onBackground.luminanceApprox(),
                    scheme.background.luminanceApprox(),
                )
                assertTrue(
                    "${theme.label} (dark=$dark) contrast was $contrast",
                    contrast >= 4.5f,
                )
            }
        }
    }

    @Test
    fun `the primary accent stands apart from the background`() {
        AppTheme.entries.filter { it != AppTheme.DYNAMIC }.forEach { theme ->
            listOf(true, false).forEach { dark ->
                val scheme = theme.colorScheme(dark, null, null)
                val contrast = contrastRatio(
                    scheme.primary.luminanceApprox(),
                    scheme.background.luminanceApprox(),
                )
                assertTrue(
                    "${theme.label} (dark=$dark) accent contrast was $contrast",
                    contrast >= 2.5f,
                )
            }
        }
    }

    @Test
    fun `text on the accent colour is readable`() {
        AppTheme.entries.filter { it != AppTheme.DYNAMIC }.forEach { theme ->
            val scheme = theme.colorScheme(dark = true, null, null)
            val contrast = contrastRatio(
                scheme.onPrimary.luminanceApprox(),
                scheme.primary.luminanceApprox(),
            )
            assertTrue("${theme.label} onPrimary contrast was $contrast", contrast >= 3f)
        }
    }

    @Test
    fun `light and dark variants actually differ`() {
        AppTheme.entries.filter { !it.darkOnly && it != AppTheme.DYNAMIC }.forEach { theme ->
            val light = theme.colorScheme(dark = false, null, null)
            val dark = theme.colorScheme(dark = true, null, null)
            assertNotEquals("${theme.label} light and dark are identical", light.background, dark.background)
        }
    }

    @Test
    fun `every colour is fully opaque`() {
        // A translucent surface would let the wrong thing show through.
        AppTheme.entries.filter { it != AppTheme.DYNAMIC }.forEach { theme ->
            val scheme = theme.colorScheme(dark = true, null, null)
            listOf(
                scheme.background, scheme.surface, scheme.primary,
                scheme.onBackground, scheme.surfaceVariant,
            ).forEach {
                assertEquals("${theme.label} has a translucent colour", 1f, it.alpha, 0.001f)
            }
        }
    }

    @Test
    fun `dynamic colour falls back when the platform provides none`() {
        val scheme = AppTheme.DYNAMIC.colorScheme(dark = true, null, null)
        assertEquals(AppTheme.MIDNIGHT.colorScheme(true, null, null).background, scheme.background)
    }

    @Test
    fun `swatches expose three distinct colours`() {
        AppTheme.entries.filter { it != AppTheme.DYNAMIC }.forEach { theme ->
            val swatch = theme.swatch(dark = true)
            assertEquals(3, swatch.size)
            assertEquals("${theme.label} swatch has duplicates", 3, swatch.distinct().size)
        }
    }

    // ---- helpers -----------------------------------------------------------

    /** Relative luminance, close enough to WCAG for a regression guard. */
    private fun androidx.compose.ui.graphics.Color.luminanceApprox(): Float {
        fun channel(c: Float) =
            if (c <= 0.03928f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        return 0.2126f * channel(red) + 0.7152f * channel(green) + 0.0722f * channel(blue)
    }

    private fun contrastRatio(a: Float, b: Float): Float {
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
