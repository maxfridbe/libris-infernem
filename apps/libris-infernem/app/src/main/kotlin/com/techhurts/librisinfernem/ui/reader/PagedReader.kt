package com.techhurts.librisinfernem.ui.reader

import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.data.book.OpenBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Renders PDFs and comics: fixed pages, so pinch-zoom instead of reflowing.
 *
 * The reading themes can only filter a rendered page here — there is no text to
 * restyle. That is honestly a compromise, and the settings screen says so: dark
 * mode over a scanned page is an inversion, and it looks poor on anything with
 * photographs in it.
 */
@Composable
fun PagedReader(
    book: OpenBook.Paged,
    page: Int,
    theme: ReaderTheme,
    modifier: Modifier = Modifier,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val widthPx = remember(configuration.screenWidthDp) {
        with(density) { configuration.screenWidthDp.dp.toPx() }.toInt().coerceIn(320, 2400)
    }

    var scale by remember(page) { mutableStateOf(1f) }
    var offsetX by remember(page) { mutableStateOf(0f) }
    var offsetY by remember(page) { mutableStateOf(0f) }
    val animatedScale by animateFloatAsState(scale, label = "pageZoom")

    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, book, page, widthPx) {
        value = null
        value = withContext(Dispatchers.IO) {
            val bytes = book.pages.page(page, widthPx) ?: return@withContext null
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        }
    }

    // Zoom resets on a page change: staying zoomed into the top-left corner of
    // every subsequent page is never what anyone wants.
    LaunchedEffect(page) { scale = 1f; offsetX = 0f; offsetY = 0f }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(page) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                    if (next > 1f) {
                        scale = next
                        val bounds = panBounds(size.width, size.height, scale)
                        offsetX = (offsetX + pan.x).coerceIn(-bounds.first, bounds.first)
                        offsetY = (offsetY + pan.y).coerceIn(-bounds.second, bounds.second)
                    } else {
                        scale = 1f
                        offsetX = 0f; offsetY = 0f
                    }
                }
            }
            .pointerInput(page) {
                // Double-tap zooms *into what was tapped*, not into the middle.
                // On a scanned page the thing worth a closer look is a column
                // or a figure, and having to zoom then hunt for it defeats the
                // gesture. Tapping again returns to the whole page.
                detectTapGestures(
                    onDoubleTap = { tap ->
                        if (scale > 1f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = DOUBLE_TAP_ZOOM
                            // Translate the tapped point to the centre. The
                            // layer scales about the centre, so the offset
                            // needed is the tap's distance from it, magnified.
                            val fromCentreX = size.width / 2f - tap.x
                            val fromCentreY = size.height / 2f - tap.y
                            val bounds = panBounds(size.width, size.height, scale)
                            offsetX = (fromCentreX * scale).coerceIn(-bounds.first, bounds.first)
                            offsetY = (fromCentreY * scale).coerceIn(-bounds.second, bounds.second)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        when {
            image != null -> Image(
                bitmap = image.asImageBitmap(),
                contentDescription = "Page ${page + 1}",
                contentScale = ContentScale.Fit,
                colorFilter = pageFilterOf(theme),
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = animatedScale,
                        scaleY = animatedScale,
                        translationX = offsetX,
                        translationY = offsetY,
                    ),
            )

            else -> CircularProgressIndicator()
        }
    }
}

/** How far a pinch may go, and where a double tap lands. */
private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.75f

/**
 * How far a zoomed page may be panned before it would show empty space.
 *
 * Half the overflow in each direction, because the layer scales about its
 * centre — so the page extends by the same amount on both sides.
 */
private fun panBounds(width: Int, height: Int, scale: Float): Pair<Float, Float> =
    (width * (scale - 1f) / 2f) to (height * (scale - 1f) / 2f)

/**
 * The theme, applied to a page image that has no stylesheet.
 *
 * Inversion is a colour matrix rather than a shader so it costs nothing per
 * frame; sepia is a desaturate-and-tint, which suits scanned text and leaves
 * illustrations recognisable.
 */
internal fun pageFilterOf(theme: ReaderTheme): ColorFilter? = when (theme.pageFilter) {
    PageFilter.NONE -> null

    PageFilter.INVERT -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    )

    // Not the textbook sepia matrix. That one collapses every channel into a
    // yellow-brown, which turns a white scanned page lime rather than warm.
    // Scaling each channel instead preserves the page's own contrast and lands
    // white on the same #f4ecd8 paper the reflowable theme uses.
    PageFilter.SEPIA -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.96f, 0f, 0f, 0f, 0f,
                0f, 0.93f, 0f, 0f, 0f,
                0f, 0f, 0.85f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    )
}
