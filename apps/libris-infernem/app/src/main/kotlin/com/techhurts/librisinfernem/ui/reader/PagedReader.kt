package com.techhurts.librisinfernem.ui.reader

import android.graphics.Bitmap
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import com.techhurts.librisinfernem.data.book.BitmapPageSource
import com.techhurts.librisinfernem.data.book.OpenBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Renders PDFs and comics: fixed pages, so pinch-zoom instead of reflowing.
 *
 * Pages are kept in a small in-memory LRU cache and neighbouring pages
 * (`page + 1`, `page - 1`, `page + 2`) are prefetched in the background so
 * turning pages is instantaneous. When zoomed in, dragging pans across the
 * page and stops at the edge; only continuing to pan past the edge turns the
 * page.
 */
@Composable
fun PagedReader(
    book: OpenBook.Paged,
    page: Int,
    theme: ReaderTheme,
    onZoomChanged: (Boolean) -> Unit = {},
    onNextPage: () -> Unit = {},
    onPreviousPage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val widthPx = remember(configuration.screenWidthDp) {
        with(density) { configuration.screenWidthDp.dp.toPx() }.toInt().coerceIn(320, 2400)
    }
    val edgeTurnThresholdPx = remember(density) { with(density) { EDGE_TURN_THRESHOLD_DP.dp.toPx() } }

    val currentOnNext by rememberUpdatedState(onNextPage)
    val currentOnPrevious by rememberUpdatedState(onPreviousPage)
    val currentOnZoomChanged by rememberUpdatedState(onZoomChanged)

    // Small LRU bitmap cache scoped to this open book and viewport width.
    val pageCache = remember(book, widthPx) { PageBitmapCache(MAX_CACHED_PAGES) }
    DisposableEffect(book, widthPx) {
        onDispose { pageCache.clear() }
    }

    var scale by remember(page) { mutableStateOf(1f) }
    var offsetX by remember(page) { mutableStateOf(0f) }
    var offsetY by remember(page) { mutableStateOf(0f) }
    var edgeOverscrollX by remember(page) { mutableStateOf(0f) }
    var turnedThisGesture by remember(page) { mutableStateOf(false) }
    val animatedScale by animateFloatAsState(scale, label = "pageZoom")

    // Check the cache synchronously so a prefetched page renders on frame 0
    // with no spinner flash.
    var bitmap by remember(book, page, widthPx) { mutableStateOf(pageCache.get(page)) }

    LaunchedEffect(book, page, widthPx) {
        if (bitmap == null) {
            val loaded = loadPageBitmap(book, page, widthPx)
            if (loaded != null) {
                pageCache.put(page, loaded)
                bitmap = loaded
            }
        }
        // Prefetch neighbours quietly after the visible page is on screen.
        val count = book.pages.pageCount
        for (neighbour in listOf(page + 1, page - 1, page + 2)) {
            if (neighbour in 0 until count && pageCache.get(neighbour) == null) {
                val prefetched = loadPageBitmap(book, neighbour, widthPx)
                if (prefetched != null) pageCache.put(neighbour, prefetched)
            }
        }
    }

    // Zoom resets on a page change: staying zoomed into the top-left corner of
    // every subsequent page is never what anyone wants.
    LaunchedEffect(page) {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        edgeOverscrollX = 0f
        turnedThisGesture = false
        currentOnZoomChanged(false)
    }

    LaunchedEffect(scale > ZOOM_EPSILON) {
        currentOnZoomChanged(scale > ZOOM_EPSILON)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(page, edgeTurnThresholdPx) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val isPinching = abs(zoom - 1f) > 0.01f
                    val next = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                    if (next > ZOOM_EPSILON) {
                        scale = next
                        val bounds = panBounds(size.width, size.height, scale)
                        val step = PagedPanMath.step(
                            offsetX = offsetX,
                            offsetY = offsetY,
                            panX = pan.x,
                            panY = pan.y,
                            maxOffsetX = bounds.first,
                            maxOffsetY = bounds.second,
                            edgeOverscrollX = edgeOverscrollX,
                            edgeTurnThresholdPx = edgeTurnThresholdPx,
                            isPinching = isPinching,
                        )
                        offsetX = step.offsetX
                        offsetY = step.offsetY
                        edgeOverscrollX = step.edgeOverscrollX
                        if (step.pageTurn != 0 && !turnedThisGesture) {
                            turnedThisGesture = true
                            if (step.pageTurn > 0) currentOnNext() else currentOnPrevious()
                        }
                    } else {
                        scale = 1f
                        offsetX = 0f
                        offsetY = 0f
                        edgeOverscrollX = 0f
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
                        edgeOverscrollX = 0f
                        if (scale > ZOOM_EPSILON) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = DOUBLE_TAP_ZOOM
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

private suspend fun loadPageBitmap(
    book: OpenBook.Paged,
    index: Int,
    widthPx: Int,
): Bitmap? = withContext(Dispatchers.IO) {
    val source = book.pages
    if (source is BitmapPageSource) {
        return@withContext source.bitmap(index, widthPx)
    }
    val bytes = source.page(index, widthPx) ?: return@withContext null
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
}

private class PageBitmapCache(private val maxEntries: Int) {
    private val map = object : LinkedHashMap<Int, Bitmap>(maxEntries + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(index: Int): Bitmap? = map[index]

    @Synchronized
    fun put(index: Int, bitmap: Bitmap) {
        map[index] = bitmap
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}

/**
 * Pure pan-and-edge-turn math for a zoomed fixed page.
 *
 * When zoomed in, dragging pans across the page and stops at the edge rather
 * than flipping mid-pan. Only when the viewport is *already* at the left or
 * right edge and the user continues panning past that edge beyond
 * [edgeTurnThresholdPx] does the gesture turn the page.
 */
internal object PagedPanMath {
    data class StepResult(
        val offsetX: Float,
        val offsetY: Float,
        val edgeOverscrollX: Float,
        /** +1 = next page, -1 = previous page, 0 = stay on page. */
        val pageTurn: Int,
    )

    fun step(
        offsetX: Float,
        offsetY: Float,
        panX: Float,
        panY: Float,
        maxOffsetX: Float,
        maxOffsetY: Float,
        edgeOverscrollX: Float,
        edgeTurnThresholdPx: Float,
        isPinching: Boolean,
    ): StepResult {
        val nextY = (offsetY + panY).coerceIn(-maxOffsetY, maxOffsetY)
        val nextX = (offsetX + panX).coerceIn(-maxOffsetX, maxOffsetX)

        // Never turn pages while actively pinching (zooming).
        if (isPinching || maxOffsetX <= 0f) {
            return StepResult(nextX, nextY, edgeOverscrollX = 0f, pageTurn = 0)
        }

        val atRightEdge = offsetX <= -maxOffsetX + EDGE_SLOP_PX
        val atLeftEdge = offsetX >= maxOffsetX - EDGE_SLOP_PX

        val nextOverscroll = when {
            atRightEdge && panX < 0f -> edgeOverscrollX.coerceAtMost(0f) + panX
            atLeftEdge && panX > 0f -> edgeOverscrollX.coerceAtLeast(0f) + panX
            else -> 0f
        }

        val turn = when {
            nextOverscroll <= -edgeTurnThresholdPx -> 1
            nextOverscroll >= edgeTurnThresholdPx -> -1
            else -> 0
        }

        return StepResult(
            offsetX = nextX,
            offsetY = nextY,
            edgeOverscrollX = if (turn != 0) 0f else nextOverscroll,
            pageTurn = turn,
        )
    }

    private const val EDGE_SLOP_PX = 1.5f
}

/** How far a pinch may go, and where a double tap lands. */
private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.75f
private const val ZOOM_EPSILON = 1.02f
private const val EDGE_TURN_THRESHOLD_DP = 96f
private const val MAX_CACHED_PAGES = 5

/**
 * How far a zoomed page may be panned before it would show empty space.
 *
 * Half the overflow in each direction, because the layer scales about its
 * centre — so the page extends by the same amount on both sides.
 */
internal fun panBounds(width: Int, height: Int, scale: Float): Pair<Float, Float> =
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
