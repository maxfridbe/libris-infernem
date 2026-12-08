package com.techhurts.librisinfernem.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Book titles and author names carry the screen, so the display/title sizes are
 * tightened and given negative tracking; body copy keeps Material defaults.
 */
val LibrisTypography = Typography().let { d ->
    d.copy(
        displaySmall = d.displaySmall.copy(
            fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp,
        ),
        headlineMedium = d.headlineMedium.copy(
            fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp,
        ),
        headlineSmall = d.headlineSmall.copy(
            fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp,
        ),
        titleLarge = d.titleLarge.copy(
            fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp,
        ),
        titleMedium = d.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = d.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Tabular-ish style for timecodes, so digits don't jitter as they tick. */
val TimecodeStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    fontWeight = FontWeight.Medium,
)
