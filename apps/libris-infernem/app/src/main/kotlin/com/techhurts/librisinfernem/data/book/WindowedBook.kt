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
    data class Document(
        val head: String,
        val body: String,
        val htmlAttributes: String,
        val bodyAttributes: String = "",
    )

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
     *
     * Any ancestor containers that were open at the start of the slice (such as
     * a `<div class="chapter">` wrapping the whole chapter) are re-opened before
     * the slice, and any elements still open at the end of the slice are closed
     * in reverse order. Without that, XHTML documents served as
     * `application/xhtml+xml` fail strict XML parsing with a tag-mismatch error,
     * and later windows lose the container classes their stylesheets depend on.
     */
    fun documentFor(index: Int): String? {
        val window = windows.getOrNull(index) ?: return null
        val document = documents[window.href] ?: return null
        val start = window.startChar.coerceIn(0, document.body.length)
        val end = window.endChar.coerceIn(start, document.body.length)
        val slice = document.body.substring(start, end)

        val (openAtStart, openAtEnd) = balanceTags(document.body, start, end)

        return buildString {
            append("<html").append(document.htmlAttributes).append(">")
            append(document.head)
            append("<body").append(document.bodyAttributes).append(">")
            openAtStart.forEach { append(it.openTag) }
            append(slice)
            openAtEnd.asReversed().forEach { append("</").append(it.name).append(">") }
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
            val bodyAttributes = bodyOpen?.groupValues?.get(1)?.trimEnd() ?: ""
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
            return Document(
                head = head,
                body = body,
                htmlAttributes = htmlAttributes,
                bodyAttributes = bodyAttributes,
            )
        }

        private data class OpenTag(val name: String, val openTag: String)

        /**
         * Tracks which container elements are open at [start] and at [end] of a
         * slice within [body], so the rebuilt window is well-formed XML and
         * preserves ancestor styling wrappers.
         */
        private fun balanceTags(
            body: String,
            start: Int,
            end: Int,
        ): Pair<List<OpenTag>, List<OpenTag>> {
            if (start == 0 && end == body.length) return emptyList<OpenTag>() to emptyList()

            val stack = ArrayList<OpenTag>()
            var openAtStart: List<OpenTag>? = null
            var i = 0
            while (i < end) {
                if (openAtStart == null && i >= start) {
                    openAtStart = stack.toList()
                }
                if (body[i] != '<') {
                    i++
                    continue
                }
                // Comments, CDATA, processing instructions, doctypes.
                if (body.startsWith("<!--", i)) {
                    val close = body.indexOf("-->", i + 4)
                    i = if (close < 0) end else close + 3
                    continue
                }
                if (body.startsWith("<![CDATA[", i)) {
                    val close = body.indexOf("]]>", i + 9)
                    i = if (close < 0) end else close + 3
                    continue
                }
                if (i + 1 < end && (body[i + 1] == '?' || body[i + 1] == '!')) {
                    val close = findTagEnd(body, i + 2, end)
                    i = if (close < 0) end else close + 1
                    continue
                }

                val tagEnd = findTagEnd(body, i + 1, end)
                if (tagEnd < 0) break

                val rawTag = body.substring(i, tagEnd + 1)
                val inner = body.substring(i + 1, tagEnd).trim()
                if (inner.startsWith("/")) {
                    val name = extractTagName(inner.substring(1))
                    if (name.isNotEmpty()) {
                        val match = stack.indexOfLast { it.name.equals(name, ignoreCase = true) }
                        if (match >= 0) {
                            while (stack.size > match) stack.removeAt(stack.lastIndex)
                        }
                    }
                } else if (!inner.endsWith("/")) {
                    val name = extractTagName(inner)
                    if (name.isNotEmpty() && name.lowercase() !in VOID_TAGS) {
                        stack.add(OpenTag(name, rawTag))
                    }
                }
                i = tagEnd + 1
            }

            val resolvedStart = openAtStart ?: stack.toList()
            return resolvedStart to stack.toList()
        }

        private fun findTagEnd(text: String, from: Int, limit: Int): Int {
            var quote: Char = 0.toChar()
            var i = from
            while (i < limit) {
                val c = text[i]
                if (quote != 0.toChar()) {
                    if (c == quote) quote = 0.toChar()
                } else when (c) {
                    '"', '\'' -> quote = c
                    '>' -> return i
                }
                i++
            }
            return -1
        }

        private fun extractTagName(inner: String): String {
            var i = 0
            while (i < inner.length && inner[i].isWhitespace()) i++
            val start = i
            while (i < inner.length) {
                val c = inner[i]
                if (c.isWhitespace() || c == '/' || c == '>') break
                i++
            }
            return inner.substring(start, i)
        }

        private val VOID_TAGS = setOf(
            "area", "base", "br", "col", "embed", "hr", "img",
            "input", "link", "meta", "param", "source", "track", "wbr",
        )

        private val HTML_TAG = Regex("""<html([^>]*)>""", RegexOption.IGNORE_CASE)
        private val HEAD = Regex("""<head[^>]*>.*?</head\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val BODY_OPEN = Regex("""<body([^>]*)>""", RegexOption.IGNORE_CASE)
    }
}

/** Kept separate so this file has no dependency on the format layer's naming. */
private object BookLocatorCompat {
    fun reflowable(spineIndex: Int, charOffset: Int): String =
        com.techhurts.librisinfernem.data.format.BookLocator.reflowable(spineIndex, charOffset)
}
