package com.techhurts.librisinfernem.data.book

/**
 * A book's text, cut into windows the renderer can lay out quickly, and served
 * back as whole documents.
 *
 * The renderer never sees a spine document; it sees a window. Each one is a
 * complete little HTML file — the original document's `<head>`, so its
 * stylesheets and links still resolve, wrapped around one slice of its body —
 * which means nothing downstream has to know that a chapter was divided.
 *
 * Windows are addressed by a synthetic path so the existing request
 * interception serves them like any other resource, and so relative links
 * inside the text keep resolving against the document they came from.
 */
class WindowedBook(
    val windows: List<DocumentWindows.Window>,
    private val documents: Map<String, Document>,
) {

    /** A spine document, split into the parts a window needs to be rebuilt. */
    data class Document(val head: String, val body: String, val htmlAttributes: String)

    val size: Int get() = maxOf(windows.size, 1)

    /**
     * The synthetic path the renderer asks for.
     *
     * Requested from inside the document's own directory, so relative links and
     * images in the text resolve against the file the window came from. That
     * means the path arrives with a directory in front of it, and everything
     * below matches on the marker rather than on the whole string.
     */
    fun pathFor(index: Int): String = "$PREFIX$index"

    fun indexOfPath(path: String): Int? = path
        .substringAfterLast(PREFIX, "")
        .takeIf { it.isNotEmpty() }
        ?.toIntOrNull()
        ?.takeIf { it in windows.indices }

    fun isWindowPath(path: String): Boolean = PREFIX in path

    /**
     * The window as a document.
     *
     * The head is carried over whole. A slice of a chapter with no stylesheet
     * would render as unstyled text, which would look like the styling had
     * failed rather than like the book had been divided.
     */
    fun documentFor(index: Int): String? {
        val window = windows.getOrNull(index) ?: return null
        val document = documents[window.href] ?: return null
        val slice = document.body.substring(
            window.startChar.coerceIn(0, document.body.length),
            window.endChar.coerceIn(0, document.body.length),
        )
        return buildString {
            append("<html").append(document.htmlAttributes).append(">")
            append(document.head)
            append("<body>")
            append(slice)
            append("</body></html>")
        }
    }

    /** Which window a saved position falls in, and how far into it. */
    fun locate(spineIndex: Int, charOffset: Int): Pair<Int, Float> {
        val index = DocumentWindows.windowFor(windows, spineIndex, charOffset)
        val window = windows.getOrNull(index) ?: return 0 to 0f
        return index to DocumentWindows.fractionWithin(window, charOffset)
    }

    /**
     * The locator for a position inside a window.
     *
     * Deliberately expressed in the *document's* terms rather than the window's:
     * a spine index and a character offset mean the same thing whatever the
     * window size, so a position outlives any change to how the text is cut up.
     */
    fun locatorFor(index: Int, fraction: Float): String {
        val window = windows.getOrNull(index)
            ?: return BookLocatorCompat.reflowable(0, 0)
        val offset = window.startChar + (fraction.coerceIn(0f, 1f) * window.length).toInt()
        return BookLocatorCompat.reflowable(window.spineIndex, offset)
    }

    companion object {
        private const val PREFIX = "libris-window/"

        /**
         * Builds the windows for a whole spine.
         *
         * Every document is read once here, which is what makes an exact window
         * count — and therefore an honest progress bar — possible before the
         * first page is shown. The file is already local by this point, so it
         * is a handful of decompressions rather than a network round trip.
         */
        suspend fun build(
            spine: List<String>,
            load: suspend (String) -> ByteArray?,
        ): WindowedBook {
            val windows = mutableListOf<DocumentWindows.Window>()
            val documents = mutableMapOf<String, Document>()

            spine.forEachIndexed { spineIndex, href ->
                val raw = load(href)?.toString(Charsets.UTF_8) ?: return@forEachIndexed
                val document = parse(raw)
                documents[href] = document
                windows += DocumentWindows.split(spineIndex, href, document.body)
            }
            return WindowedBook(windows, documents)
        }

        /**
         * Separates a document into the head, the body and the root element's
         * attributes.
         *
         * The attributes matter: a namespace declared on `<html>` is what makes
         * a prefixed `<svg:svg>` cover render, and dropping it while rebuilding
         * the document would break exactly the books that were hardest to get
         * working in the first place.
         */
        internal fun parse(raw: String): Document {
            val htmlAttributes = HTML_TAG.find(raw)?.groupValues?.get(1)?.trimEnd() ?: ""
            val head = HEAD.find(raw)?.value ?: ""

            val bodyOpen = BODY_OPEN.find(raw)
            val body = if (bodyOpen == null) {
                // No body element at all: treat the whole thing as content
                // rather than rendering nothing.
                raw
            } else {
                val from = bodyOpen.range.last + 1
                val to = raw.lastIndexOf("</body", ignoreCase = true).takeIf { it > from }
                    ?: raw.length
                raw.substring(from, to)
            }
            return Document(head = head, body = body, htmlAttributes = htmlAttributes)
        }

        private val HTML_TAG = Regex("""<html([^>]*)>""", RegexOption.IGNORE_CASE)
        private val HEAD = Regex("""<head[^>]*>.*?</head\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val BODY_OPEN = Regex("""<body[^>]*>""", RegexOption.IGNORE_CASE)
    }
}

/** Kept separate so this file has no dependency on the format layer's naming. */
private object BookLocatorCompat {
    fun reflowable(spineIndex: Int, charOffset: Int): String =
        com.techhurts.librisinfernem.data.format.BookLocator.reflowable(spineIndex, charOffset)
}
