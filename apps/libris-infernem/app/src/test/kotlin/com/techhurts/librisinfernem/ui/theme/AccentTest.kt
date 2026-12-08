package com.techhurts.librisinfernem.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cover art decides the accent colour, and cover art is not designed to be a
 * UI palette. These pin the guarantee that whatever comes out of a cover, the
 * play button stays visible.
 */
class AccentTest {

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    private val darkBackground = Color(0xFF0E0F16)
    private val lightBackground = Color(0xFFF7F8FC)

    @Test
    fun `a near-black cover colour still yields a visible accent`() {
        // The rusted-door cover that exposed this: dark, muted, almost black.
        val fromArt = Color(0xFF1A1206)

        val accent = Accent.usable(fromArt, darkTheme = true)

        assertTrue(
            "accent contrast was ${contrast(accent, darkBackground)}",
            contrast(accent, darkBackground) >= 3f,
        )
    }

    @Test
    fun `a blinding white cover colour is toned down on a light theme`() {
        val accent = Accent.usable(Color(0xFFFFFDF8), darkTheme = false)
        assertTrue(
            "accent contrast was ${contrast(accent, lightBackground)}",
            contrast(accent, lightBackground) >= 3f,
        )
    }

    @Test
    fun `every hue survives normalisation with usable contrast`() {
        // Sweep the wheel at a punishing lightness and check none disappear.
        for (hue in 0 until 360 step 15) {
            val raw = Accent.fromHsl(hue.toFloat(), 0.9f, 0.06f)
            val onDark = Accent.usable(raw, darkTheme = true)
            val onLight = Accent.usable(raw, darkTheme = false)
            assertTrue(
                "hue $hue on dark: ${contrast(onDark, darkBackground)}",
                contrast(onDark, darkBackground) >= 3f,
            )
            assertTrue(
                "hue $hue on light: ${contrast(onLight, lightBackground)}",
                contrast(onLight, lightBackground) >= 3f,
            )
        }
    }

    @Test
    fun `the hue of the artwork is preserved`() {
        val raw = Accent.fromHsl(210f, 0.8f, 0.1f)
        val accent = Accent.usable(raw, darkTheme = true)
        // Only lightness and saturation are allowed to move.
        assertEquals(210f, Accent.toHsl(accent).h, 2f)
    }

    @Test
    fun `content on an accent is always readable`() {
        for (hue in 0 until 360 step 20) {
            for (lightness in listOf(0.05f, 0.3f, 0.5f, 0.75f, 0.98f)) {
                val accent = Accent.fromHsl(hue.toFloat(), 0.7f, lightness)
                val content = Accent.contentOn(accent)
                assertTrue(
                    "hue $hue l=$lightness gave ${contrast(content, accent)}",
                    contrast(content, accent) >= 3.5f,
                )
            }
        }
    }

    @Test
    fun `content flips between black and white`() {
        assertEquals(Color.Black, Accent.contentOn(Color(0xFFFFE082)))
        assertEquals(Color.White, Accent.contentOn(Color(0xFF1A237E)))
    }

    @Test
    fun `greys are left grey rather than forced into a colour`() {
        // Saturating a genuinely grey cover would invent a hue that isn't there.
        val grey = Color(0xFF808080)
        val accent = Accent.usable(grey, darkTheme = true)
        assertTrue("saturation was ${Accent.toHsl(accent).s}", Accent.toHsl(accent).s < 0.1f)
    }

    @Test
    fun `hsl conversion round-trips`() {
        listOf(
            Color(0xFFB71C1C), Color(0xFF1B5E20), Color(0xFF0D47A1),
            Color(0xFFFFFFFF), Color(0xFF000000), Color(0xFF7F7F7F),
        ).forEach { original ->
            val hsl = Accent.toHsl(original)
            val back = Accent.fromHsl(hsl.h, hsl.s, hsl.l)
            assertEquals("red of $original", original.red, back.red, 0.02f)
            assertEquals("green of $original", original.green, back.green, 0.02f)
            assertEquals("blue of $original", original.blue, back.blue, 0.02f)
        }
    }
}
