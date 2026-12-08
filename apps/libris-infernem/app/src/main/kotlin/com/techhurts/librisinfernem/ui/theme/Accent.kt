package com.techhurts.librisinfernem.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a colour sampled from cover art into one that works as a UI accent.
 *
 * Artwork colours cannot be trusted as-is: a dark, muted cover yields a
 * near-black accent, and a dark accent on a dark theme makes controls
 * disappear. Hue and character are what the cover contributes, so those are
 * kept and only lightness and saturation are pulled into a range that stays
 * legible against the current theme.
 */
object Accent {

    /** Below this a colour reads as grey, and greys make poor accents. */
    private const val MIN_SATURATION = 0.35f

    /** Roughly WCAG AA for large text, which is what these controls are. */
    private const val TARGET_CONTRAST = 3.2f

    /**
     * The luminance at which black and white are equally readable on top of a
     * colour. Either side of it, one of them is clearly better.
     */
    private const val CONTENT_FLIP_LUMINANCE = 0.179f

    /**
     * Adjusts [color] until it stands out against [background].
     *
     * Lightness is stepped away from the background rather than clamped to a
     * fixed band, because HSL lightness is not perceived brightness: yellow at
     * lightness 0.5 is far brighter than blue at the same value, so one band
     * cannot serve every hue. Contrast is measured directly instead.
     */
    fun usable(color: Color, background: Color): Color {
        val hsl = toHsl(color)
        // A near-grey cover stays grey; saturating it would invent a hue.
        val saturation = if (hsl.s < 0.08f) hsl.s else max(hsl.s, MIN_SATURATION)
        val backgroundIsDark = background.luminance() < 0.5f

        var lightness = hsl.l
        var candidate = fromHsl(hsl.h, saturation, lightness)
        var steps = 0
        while (contrast(candidate, background) < TARGET_CONTRAST && steps < 50) {
            lightness = if (backgroundIsDark) {
                (lightness + 0.02f).coerceAtMost(0.98f)
            } else {
                (lightness - 0.02f).coerceAtLeast(0.02f)
            }
            candidate = fromHsl(hsl.h, saturation, lightness)
            steps++
        }
        return candidate
    }

    /** Convenience for callers that only know whether the theme is dark. */
    fun usable(color: Color, darkTheme: Boolean): Color =
        usable(color, if (darkTheme) Color(0xFF101216) else Color(0xFFF7F8FC))

    /** Black or white, whichever stays readable on top of [color]. */
    fun contentOn(color: Color): Color =
        if (color.luminance() > CONTENT_FLIP_LUMINANCE) Color.Black else Color.White

    fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    // ---- HSL, written out so it can be tested off-device ------------------

    data class Hsl(val h: Float, val s: Float, val l: Float)

    fun toHsl(color: Color): Hsl {
        val r = color.red
        val g = color.green
        val b = color.blue
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) / 2f

        if (delta < 1e-6f) return Hsl(0f, 0f, l)

        val s = delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-6f)
        val h = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        return Hsl(if (h < 0f) h + 360f else h, s.coerceIn(0f, 1f), l)
    }

    fun fromHsl(h: Float, s: Float, l: Float): Color {
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = ((h % 360f) + 360f) % 360f / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r1, g1, b1) = when {
            hp < 1f -> Triple(c, x, 0f)
            hp < 2f -> Triple(x, c, 0f)
            hp < 3f -> Triple(0f, c, x)
            hp < 4f -> Triple(0f, x, c)
            hp < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2f
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
        )
    }
}
