package com.techhurts.librisinfernem.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Which palette the user picked in Settings. */
enum class AppTheme(val id: String, val label: String, val darkOnly: Boolean = false) {
    MIDNIGHT("midnight", "Midnight"),
    AMOLED("amoled", "AMOLED Black", darkOnly = true),
    PAPER("paper", "Paper"),
    NORD("nord", "Nord"),
    GRUVBOX("gruvbox", "Gruvbox"),
    DRACULA("dracula", "Dracula", darkOnly = true),
    SOLARIZED("solarized", "Solarized"),
    TERMINAL("terminal", "Terminal", darkOnly = true),
    DYNAMIC("dynamic", "Material You");

    companion object {
        fun from(id: String?): AppTheme = entries.firstOrNull { it.id == id } ?: MIDNIGHT

        /** Material You only exists on Android 12+. */
        val available: List<AppTheme>
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) entries
            else entries.filter { it != DYNAMIC }
    }
}

/** Light/dark selection, independent of which palette is chosen. */
enum class DarkMode(val id: String, val label: String) {
    SYSTEM("system", "Follow system"),
    LIGHT("light", "Always light"),
    DARK("dark", "Always dark");

    companion object {
        fun from(id: String?): DarkMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/**
 * Builds a full Material 3 scheme from the handful of colours that actually
 * distinguish a palette, so adding a theme stays a five-line job instead of a
 * thirty-slot table.
 */
private fun buildScheme(
    dark: Boolean,
    bg: Color,
    surface: Color,
    surfaceHigh: Color,
    primary: Color,
    secondary: Color,
    onBg: Color,
    onPrimary: Color,
    outline: Color,
    error: Color = if (dark) Color(0xFFFF6E6E) else Color(0xFFB3261E),
): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primary.copy(alpha = 0.22f).compositeOn(surface),
        onPrimaryContainer = primary,
        secondary = secondary,
        onSecondary = onPrimary,
        secondaryContainer = secondary.copy(alpha = 0.20f).compositeOn(surface),
        onSecondaryContainer = secondary,
        tertiary = secondary,
        onTertiary = onPrimary,
        background = bg,
        onBackground = onBg,
        surface = surface,
        onSurface = onBg,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = onBg.copy(alpha = 0.72f).compositeOn(surfaceHigh),
        surfaceContainer = surfaceHigh,
        surfaceContainerHigh = surfaceHigh.lighten(if (dark) 0.04f else -0.03f),
        surfaceContainerHighest = surfaceHigh.lighten(if (dark) 0.07f else -0.06f),
        surfaceContainerLow = surface.lighten(if (dark) 0.02f else -0.01f),
        surfaceContainerLowest = bg,
        inverseSurface = onBg,
        inverseOnSurface = bg,
        outline = outline,
        outlineVariant = outline.copy(alpha = 0.4f).compositeOn(surface),
        error = error,
        onError = onPrimary,
        errorContainer = error.copy(alpha = 0.2f).compositeOn(surface),
        onErrorContainer = error,
        scrim = Color.Black,
    )
}

/** Flattens a translucent colour against an opaque one. */
private fun Color.compositeOn(bg: Color): Color = Color(
    red = red * alpha + bg.red * (1 - alpha),
    green = green * alpha + bg.green * (1 - alpha),
    blue = blue * alpha + bg.blue * (1 - alpha),
    alpha = 1f,
)

/** Positive nudges toward white, negative toward black. */
internal fun Color.lighten(amount: Float): Color {
    val t = if (amount >= 0f) Color.White else Color.Black
    return Color(
        red = red + (t.red - red) * kotlin.math.abs(amount),
        green = green + (t.green - green) * kotlin.math.abs(amount),
        blue = blue + (t.blue - blue) * kotlin.math.abs(amount),
        alpha = alpha,
    )
}

fun AppTheme.colorScheme(dark: Boolean, dynamicDark: ColorScheme?, dynamicLight: ColorScheme?): ColorScheme {
    val d = dark || darkOnly
    return when (this) {
        AppTheme.DYNAMIC ->
            (if (d) dynamicDark else dynamicLight)
                ?: AppTheme.MIDNIGHT.colorScheme(d, null, null)

        // The amber both of these used to carry came from the audiobook
        // original, where it was deliberately Audible-ish. It has no business
        // here: the accent now follows the app's own mark — the violet of the
        // burning tree — so the chrome reads as one palette rather than as a
        // borrowed one.
        AppTheme.MIDNIGHT -> if (d) buildScheme(
            dark = true,
            bg = Color(0xFF0E0F16), surface = Color(0xFF14161F), surfaceHigh = Color(0xFF1C1F2B),
            primary = Color(0xFFC084FC), secondary = Color(0xFF7DA9F0),
            onBg = Color(0xFFE8EAF2), onPrimary = Color(0xFF1E1033), outline = Color(0xFF3A3F52),
        ) else buildScheme(
            dark = false,
            bg = Color(0xFFF7F8FC), surface = Color(0xFFFFFFFF), surfaceHigh = Color(0xFFEDEFF6),
            primary = Color(0xFF6D28D9), secondary = Color(0xFF2C5AA8),
            onBg = Color(0xFF161822), onPrimary = Color(0xFFFFFFFF), outline = Color(0xFFC5C9D6),
        )

        AppTheme.AMOLED -> buildScheme(
            dark = true,
            bg = Color(0xFF000000), surface = Color(0xFF000000), surfaceHigh = Color(0xFF101010),
            primary = Color(0xFFC77DFF), secondary = Color(0xFF7DA9F0),
            onBg = Color(0xFFEDEDED), onPrimary = Color(0xFF120020), outline = Color(0xFF2E2E2E),
        )

        AppTheme.PAPER -> if (d) buildScheme(
            dark = true,
            bg = Color(0xFF1B1917), surface = Color(0xFF232019), surfaceHigh = Color(0xFF2E2A22),
            primary = Color(0xFFD9A566), secondary = Color(0xFF9DB08C),
            onBg = Color(0xFFEDE6DA), onPrimary = Color(0xFF1B1408), outline = Color(0xFF4A4338),
        ) else buildScheme(
            dark = false,
            bg = Color(0xFFF6F1E7), surface = Color(0xFFFFFBF3), surfaceHigh = Color(0xFFEDE5D6),
            primary = Color(0xFF8A5A20), secondary = Color(0xFF4F6B44),
            onBg = Color(0xFF2A241B), onPrimary = Color(0xFFFFFBF3), outline = Color(0xFFCBBFA8),
        )

        AppTheme.NORD -> if (d) buildScheme(
            dark = true,
            bg = Color(0xFF2E3440), surface = Color(0xFF343B48), surfaceHigh = Color(0xFF3B4252),
            primary = Color(0xFF88C0D0), secondary = Color(0xFFA3BE8C),
            onBg = Color(0xFFECEFF4), onPrimary = Color(0xFF1F2530), outline = Color(0xFF4C566A),
        ) else buildScheme(
            dark = false,
            bg = Color(0xFFECEFF4), surface = Color(0xFFF7F9FC), surfaceHigh = Color(0xFFE0E5EE),
            primary = Color(0xFF2E6B7D), secondary = Color(0xFF4C7A3F),
            onBg = Color(0xFF2E3440), onPrimary = Color(0xFFFFFFFF), outline = Color(0xFFB8C1D1),
        )

        AppTheme.GRUVBOX -> if (d) buildScheme(
            dark = true,
            bg = Color(0xFF1D2021), surface = Color(0xFF282828), surfaceHigh = Color(0xFF3C3836),
            primary = Color(0xFFFABD2F), secondary = Color(0xFF8EC07C),
            onBg = Color(0xFFEBDBB2), onPrimary = Color(0xFF1D2021), outline = Color(0xFF504945),
        ) else buildScheme(
            dark = false,
            bg = Color(0xFFFBF1C7), surface = Color(0xFFF9F5D7), surfaceHigh = Color(0xFFEBDBB2),
            primary = Color(0xFFB57614), secondary = Color(0xFF427B58),
            onBg = Color(0xFF3C3836), onPrimary = Color(0xFFFBF1C7), outline = Color(0xFFBDAE93),
        )

        AppTheme.DRACULA -> buildScheme(
            dark = true,
            bg = Color(0xFF282A36), surface = Color(0xFF2F323F), surfaceHigh = Color(0xFF44475A),
            primary = Color(0xFFBD93F9), secondary = Color(0xFF50FA7B),
            onBg = Color(0xFFF8F8F2), onPrimary = Color(0xFF21222C), outline = Color(0xFF6272A4),
        )

        AppTheme.SOLARIZED -> if (d) buildScheme(
            dark = true,
            bg = Color(0xFF002B36), surface = Color(0xFF073642), surfaceHigh = Color(0xFF0D4552),
            primary = Color(0xFFB58900), secondary = Color(0xFF2AA198),
            onBg = Color(0xFF93A1A1), onPrimary = Color(0xFF002B36), outline = Color(0xFF345F6B),
        ) else buildScheme(
            dark = false,
            bg = Color(0xFFFDF6E3), surface = Color(0xFFFFFBF0), surfaceHigh = Color(0xFFEEE8D5),
            primary = Color(0xFF859900), secondary = Color(0xFF268BD2),
            onBg = Color(0xFF586E75), onPrimary = Color(0xFFFDF6E3), outline = Color(0xFFD3CBB7),
        )

        AppTheme.TERMINAL -> buildScheme(
            dark = true,
            bg = Color(0xFF050807), surface = Color(0xFF0A0F0C), surfaceHigh = Color(0xFF121A15),
            primary = Color(0xFF3BF07A), secondary = Color(0xFF2BD4C4),
            onBg = Color(0xFFC6F5D6), onPrimary = Color(0xFF041008), outline = Color(0xFF1F3A2A),
        )
    }
}

/** Three colours per theme, used to draw the swatches in the theme picker. */
fun AppTheme.swatch(dark: Boolean): List<Color> {
    val s = colorScheme(dark, null, null)
    return listOf(s.background, s.primary, s.secondary)
}

@Composable
fun LibrisTheme(
    theme: AppTheme,
    darkMode: DarkMode,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (darkMode) {
        DarkMode.SYSTEM -> systemDark
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
    val ctx = LocalContext.current
    val dynDark = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(ctx) else null
    val dynLight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicLightColorScheme(ctx) else null
    val scheme = theme.colorScheme(dark, dynDark, dynLight)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            // System bars are drawn behind content; only the icon tint needs
            // to follow the palette so they stay readable.
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = scheme.background.luminance() > 0.5f
                isAppearanceLightNavigationBars = scheme.background.luminance() > 0.5f
            }
        }
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = LibrisTypography,
        content = content,
    )
}
