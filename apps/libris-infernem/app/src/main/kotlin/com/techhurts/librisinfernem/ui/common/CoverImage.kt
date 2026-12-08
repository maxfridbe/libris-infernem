package com.techhurts.librisinfernem.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import java.io.File

/**
 * Cover art, with a placeholder that carries its weight.
 *
 * Most of the library has no artwork for the first few minutes after a folder
 * is added, so the fallback is a deterministic gradient seeded by the book's
 * key — different books look different, and the grid never reads as a wall of
 * identical grey squares while the scanner catches up.
 */
@Composable
fun CoverImage(
    coverPath: String?,
    bookKey: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp,
    glyphSize: Dp = 28.dp,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)

    val painter = coverPath?.takeIf { it.isNotBlank() }?.let { path ->
        rememberAsyncImagePainter(
            ImageRequest.Builder(context)
                .data(if (path.startsWith("content://")) path else File(path))
                .crossfade(true)
                .build()
        )
    }

    // Reading painter.state inside composition is what drives the crossfade.
    val loaded = painter != null && painter.state is AsyncImagePainter.State.Success

    Box(
        modifier = modifier.clip(shape).background(placeholderBrush(bookKey)),
        contentAlignment = Alignment.Center,
    ) {
        // The Image is composed unconditionally on purpose: Coil only starts
        // the request once the painter is actually drawn, so gating it on
        // "has loaded" would mean it never loads at all.
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // The glyph sits on top of the gradient until real artwork arrives.
        if (!loaded) {
            NfIcon(
                glyph = Nf.BOOK,
                size = glyphSize,
                tint = Color.White.copy(alpha = 0.55f),
            )
        }
    }
}

/** Two hues derived from the key, so the same book always gets the same colours. */
internal fun placeholderBrush(bookKey: String): Brush {
    val hue = placeholderHue(bookKey)
    return Brush.linearGradient(
        listOf(
            Color.hsl(hue, 0.32f, 0.34f),
            Color.hsl((hue + 40f) % 360f, 0.30f, 0.22f),
        )
    )
}

/** Extracted so the mapping can be asserted on directly in tests. */
internal fun placeholderHue(bookKey: String): Float {
    val hash = bookKey.fold(7) { acc, c -> acc * 31 + c.code }
    return (((hash % 360) + 360) % 360).toFloat()
}
