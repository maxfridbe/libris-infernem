package com.techhurts.librisinfernem.data.book

/**
 * Splits a long document into windows small enough to lay out cheaply.
 *
 * A paginated chapter becomes a multi-column strip as wide as the whole
 * chapter — seventy-seven thousand pixels for one section of a play — and every
 * pixel of it is laid out before the first page can be shown. That is slow to
 * open, expensive to hold, and far more than the engine can rasterise if the
 * reader moves quickly through it.
 *
 * So only a window of the document is put in front of the renderer at a time,
 * and the reader walks from one window to the next. Roughly forty pages' worth
 * each: enough that crossing a boundary is rare, small enough that laying one
 * out is quick.
 *
 * Two things make this safe to do:
 *
 * - **Windows are cut at block boundaries**, never inside a tag or a paragraph,
 *   so each one is a complete document that renders on its own.
 * - **Positions are not expressed in windows.** A locator stays a spine index
 *   and a character offset, which means a position saved today still resolves
 *   after the window size changes, or after the text size changes the number of
 *   pages a window holds. The windowing is an implementation detail of
 *   rendering, and nothing durable is allowed to depend on it.
 */
object DocumentWindows {

    /**
     * Characters per window.
     *
     * Roughly forty pages at a comfortable size. The figure is deliberately
     * approximate: how many pages a window becomes depends on the text size,
     * the margins and the screen, none of which are known here. What matters is
     * the order of magnitude — that a window is tens of pages rather than
     * hundreds.
     */
    const val TARGET_CHARS = 24_000

    /**
     * A document shorter than this is never split. Most chapters are, and a
     * whole chapter in one piece is always the nicer thing to read.
     */
    const val MIN_SPLIT_CHARS = TARGET_CHARS * 3 / 2

    /**
     * One window: which spine document it came from, and the span of that
     * document's body it covers.
     */
    data class Window(
        val spineIndex: Int,
        val href: String,
        /** Character offset of this window's start within the document body. */
        val startChar: Int,
        val endChar: Int,
    ) {
        val length: Int get() = endChar - startChar
    }

    /**
     * Divides a document body into windows at block boundaries.
     *
     * Returns a single window covering everything when the document is short
     * enough, which is the common case and costs nothing.
     */
    fun split(spineIndex: Int, href: String, body: String): List<Window> {
        if (body.length < MIN_SPLIT_CHARS) {
            return listOf(Window(spineIndex, href, 0, body.length))
        }

        val windows = mutableListOf<Window>()
        var start = 0
        while (start < body.length) {
            val remaining = body.length - start
            // A tail shorter than half a window is folded into the one before
            // it rather than left as a stub of a few pages.
            if (remaining <= TARGET_CHARS + TARGET_CHARS / 2) {
                windows += Window(spineIndex, href, start, body.length)
                break
            }
            val cut = blockBoundaryNear(body, start + TARGET_CHARS)
            // No boundary found anywhere sensible: take the whole rest rather
            // than cut mid-element and hand the renderer broken markup.
            if (cut <= start) {
                windows += Window(spineIndex, href, start, body.length)
                break
            }
            windows += Window(spineIndex, href, start, cut)
            start = cut
        }
        return windows
    }

    /**
     * The end of the block element nearest [near].
     *
     * Cutting inside a tag would produce two invalid fragments, and cutting
     * inside a paragraph would split a sentence across a window boundary where
     * the reader would see it as a gap. Closing tags of block elements are the
     * only safe places, so the search is for one of those.
     */
    internal fun blockBoundaryNear(body: String, near: Int, reach: Int = 6_000): Int {
        if (near >= body.length) return body.length
        val from = (near - reach).coerceAtLeast(0)
        val to = (near + reach).coerceAtMost(body.length)

        var best = -1
        var bestDistance = Int.MAX_VALUE
        BLOCK_END.findAll(body.substring(from, to)).forEach { match ->
            val at = from + match.range.last + 1
            val distance = kotlin.math.abs(at - near)
            if (distance < bestDistance) {
                best = at
                bestDistance = distance
            }
        }
        return best
    }

    /** The window holding a character offset, for restoring a saved position. */
    fun windowFor(windows: List<Window>, spineIndex: Int, charOffset: Int): Int {
        val index = windows.indexOfLast {
            it.spineIndex == spineIndex && charOffset >= it.startChar
        }
        if (index >= 0) return index
        // Before the first window of that document, or a document that yielded
        // none: fall back to its first window, or to the start of the book.
        return windows.indexOfFirst { it.spineIndex == spineIndex }.coerceAtLeast(0)
    }

    /** How far into its own window an offset falls, 0-1. */
    fun fractionWithin(window: Window, charOffset: Int): Float {
        if (window.length <= 0) return 0f
        return ((charOffset - window.startChar).toFloat() / window.length).coerceIn(0f, 1f)
    }

    private val BLOCK_END = Regex(
        """</(?:p|div|section|article|h[1-6]|blockquote|ul|ol|li|table|pre|figure)\s*>""",
        RegexOption.IGNORE_CASE,
    )
}
