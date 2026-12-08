package com.techhurts.librisinfernem.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.R

/** Symbols-Only Nerd Font, shipped in res/font. Every icon in the app is a glyph from it. */
val NerdFontFamily = FontFamily(Font(R.font.nerdfont))

/**
 * Every icon Libris Infernem draws. All verified present in the bundled font, and all
 * in the BMP so they stay single UTF-16 units.
 */
object Nf {
    const val PLAY = ""
    const val PAUSE = ""
    const val STEP_FORWARD = ""
    const val STEP_BACKWARD = ""
    const val REWIND = ""
    const val FAST_FORWARD = ""

    const val BOOK = ""
    const val BOOKMARK = ""
    const val LIST = ""
    const val GRID = ""
    const val HEADPHONES = ""
    const val TEXT_SIZE = ""
    const val PALETTE = ""
    const val SUN = ""
    const val STAR = ""

    const val DOWNLOAD = ""
    const val CLOUD = ""
    const val CLOUD_DOWNLOAD = ""
    const val UPLOAD = ""
    const val REFRESH = ""
    const val LINK = ""
    const val FOLDER = ""
    const val DATABASE = ""

    const val SETTINGS = ""
    const val SEARCH = ""
    const val CLOSE = ""
    const val CHECK = ""
    const val BACK = ""
    const val CHEVRON_RIGHT = ""
    const val CHEVRON_DOWN = ""
    const val MORE = ""
    const val PLUS = ""
    const val TRASH = ""
    const val PENCIL = ""
    const val SHARE = ""

    const val CLOCK = ""
    const val SLEEP = ""
    const val SPEED = ""
    const val HISTORY = ""
    const val SKIP_BACK_30 = ""
    const val SKIP_FWD_30 = ""

    const val SORT = ""
    const val FILTER = ""
    const val MENU = ""
    const val INFO = ""
    const val WARNING = ""
    const val CAR = ""
    const val VOLUME = ""
    const val MOON = ""
    const val EXPAND = ""
    const val COMPRESS = ""
}

/**
 * Draws a Nerd Font glyph as an icon.
 *
 * Glyphs carry font metrics that would otherwise shift them off-centre inside a
 * fixed box, so the text is laid out with its line height collapsed and centred
 * in a square of the requested size — making it drop-in compatible with where a
 * vector Icon would go.
 */
@Composable
fun NfIcon(
    glyph: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
) {
    val fontSize = with(LocalDensity.current) { (size.toPx() * 0.82f).toSp() }
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Text(
            text = glyph,
            style = TextStyle(
                fontFamily = NerdFontFamily,
                fontSize = fontSize,
                color = tint,
                lineHeightStyle = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Center,
                    trim = LineHeightStyle.Trim.Both,
                ),
            ),
        )
    }
}
