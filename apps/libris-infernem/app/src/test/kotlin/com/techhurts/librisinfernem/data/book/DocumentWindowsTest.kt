package com.techhurts.librisinfernem.data.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cutting a long chapter into windows the renderer can lay out quickly.
 *
 * Two properties matter more than the sizes. A window must be a *complete*
 * document — cut inside a tag and the renderer gets broken markup — and the
 * windows must cover the text exactly once between them, because a gap is a
 * paragraph the reader never sees and an overlap is one they read twice.
 */
class DocumentWindowsTest {

    /** A body of roughly [chars] characters made of whole paragraphs. */
    private fun body(chars: Int): String {
        val paragraph = "<p>" + "word ".repeat(60) + "</p>\n"
        return paragraph.repeat(chars / paragraph.length + 1)
    }

    // ---- when to split at all ----------------------------------------------

    @Test
    fun `a chapter short enough to lay out is left whole`() {
        val text = body(5_000)
        val windows = DocumentWindows.split(0, "ch1.xhtml", text)
        assertEquals(1, windows.size)
        assertEquals(0, windows.single().startChar)
        assertEquals(text.length, windows.single().endChar)
    }

    @Test
    fun `a long chapter is divided`() {
        val text = body(200_000)
        val windows = DocumentWindows.split(0, "ch1.xhtml", text)
        assertTrue("expected several windows, got ${windows.size}", windows.size >= 5)
    }

    @Test
    fun `no window is wildly larger than the target`() {
        // The point of the exercise is bounded layout, so a window that ran
        // away would defeat it.
        DocumentWindows.split(0, "ch1.xhtml", body(300_000)).forEach {
            assertTrue(
                "window of ${it.length} chars",
                it.length <= DocumentWindows.TARGET_CHARS * 3,
            )
        }
    }

    @Test
    fun `a short tail is folded into the window before it`() {
        // Otherwise the last window is a stub of two pages, and crossing into
        // it feels like a glitch rather than a page turn.
        val windows = DocumentWindows.split(0, "ch1.xhtml", body(80_000))
        val last = windows.last()
        assertTrue("tail of ${last.length} chars", last.length > DocumentWindows.TARGET_CHARS / 2)
    }

    // ---- covering the text exactly once ------------------------------------

    @Test
    fun `windows cover the whole document with no gap and no overlap`() {
        val text = body(150_000)
        val windows = DocumentWindows.split(0, "ch1.xhtml", text)

        assertEquals(0, windows.first().startChar)
        assertEquals(text.length, windows.last().endChar)
        windows.zipWithNext().forEach { (before, after) ->
            assertEquals("a gap or overlap between windows", before.endChar, after.startChar)
        }
    }

    @Test
    fun `every cut lands at the end of a block`() {
        // Cutting inside a tag hands the renderer two invalid fragments; cutting
        // inside a paragraph splits a sentence across a boundary.
        val text = body(150_000)
        DocumentWindows.split(0, "ch1.xhtml", text).dropLast(1).forEach { window ->
            val before = text.substring(0, window.endChar)
            assertTrue(
                "cut at ${window.endChar} is not a block end: ..." +
                    before.takeLast(12),
                before.trimEnd().endsWith(">"),
            )
        }
    }

    @Test
    fun `a document with no block boundaries is not cut at random`() {
        // Better one large window than markup sliced down the middle.
        val runOn = "x".repeat(200_000)
        val windows = DocumentWindows.split(0, "odd.xhtml", runOn)
        assertEquals(1, windows.size)
    }

    // ---- finding a saved position ------------------------------------------

    @Test
    fun `an offset resolves to the window that contains it`() {
        val text = body(150_000)
        val windows = DocumentWindows.split(0, "ch1.xhtml", text)

        windows.forEachIndexed { index, window ->
            val middle = window.startChar + window.length / 2
            assertEquals(index, DocumentWindows.windowFor(windows, 0, middle))
            assertEquals(index, DocumentWindows.windowFor(windows, 0, window.startChar))
        }
    }

    @Test
    fun `a position saved before the windows changed still resolves`() {
        // The reason locators are spine-and-offset rather than window indices:
        // the window size is an implementation detail and may change between
        // versions, but a position saved under the old one must still land in
        // the right place.
        val text = body(150_000)
        val windows = DocumentWindows.split(0, "ch1.xhtml", text)
        val offsetSavedEarlier = 90_000

        val index = DocumentWindows.windowFor(windows, 0, offsetSavedEarlier)
        val window = windows[index]
        assertTrue(offsetSavedEarlier >= window.startChar)
        assertTrue(offsetSavedEarlier <= window.endChar)
    }

    @Test
    fun `an offset past the end lands in the last window rather than nowhere`() {
        val windows = DocumentWindows.split(0, "ch1.xhtml", body(150_000))
        assertEquals(windows.lastIndex, DocumentWindows.windowFor(windows, 0, 10_000_000))
    }

    @Test
    fun `an unknown document falls back to the start of the book`() {
        val windows = DocumentWindows.split(0, "ch1.xhtml", body(50_000))
        assertEquals(0, DocumentWindows.windowFor(windows, spineIndex = 7, charOffset = 100))
    }

    @Test
    fun `the fraction within a window is bounded`() {
        val window = DocumentWindows.Window(0, "ch1.xhtml", startChar = 1_000, endChar = 3_000)
        assertEquals(0f, DocumentWindows.fractionWithin(window, 1_000), 0.001f)
        assertEquals(0.5f, DocumentWindows.fractionWithin(window, 2_000), 0.001f)
        assertEquals(1f, DocumentWindows.fractionWithin(window, 3_000), 0.001f)
        // Out of range on either side must not produce a nonsense scroll.
        assertEquals(0f, DocumentWindows.fractionWithin(window, 0), 0.001f)
        assertEquals(1f, DocumentWindows.fractionWithin(window, 99_999), 0.001f)
    }

    @Test
    fun `an empty window does not divide by zero`() {
        val empty = DocumentWindows.Window(0, "ch1.xhtml", startChar = 5, endChar = 5)
        assertEquals(0f, DocumentWindows.fractionWithin(empty, 5), 0.001f)
    }
}

/**
 * Rebuilding a window into a document the renderer can load.
 *
 * The renderer never learns that a chapter was divided: it asks for a window
 * and gets a whole little HTML file back.
 */
class WindowedBookTest {

    private val chapter = """
        <?xml version="1.0" encoding="utf-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml" xmlns:svg="http://www.w3.org/2000/svg">
        <head><title>One</title><link rel="stylesheet" href="../style.css"/></head>
        <body class="calibre"><p>First.</p><p>Second.</p></body>
        </html>
    """.trimIndent()

    @Test
    fun `a document is separated into head, body and root attributes`() {
        val parsed = WindowedBook.parse(chapter)
        assertTrue(parsed.head, parsed.head.contains("stylesheet"))
        assertTrue(parsed.body, parsed.body.contains("<p>First.</p>"))
        assertTrue(parsed.body, !parsed.body.contains("<head"))
        // The namespace is what makes a prefixed <svg:svg> cover render, so
        // dropping it while rebuilding would break the hardest-won books.
        assertTrue(parsed.htmlAttributes, parsed.htmlAttributes.contains("xmlns:svg"))
    }

    @Test
    fun `a rebuilt window keeps the head and the namespaces`() = kotlinx.coroutines.test.runTest {
        val book = WindowedBook.build(listOf("ch1.xhtml")) { chapter.toByteArray() }
        val document = book.documentFor(0)!!

        assertTrue(document, document.contains("stylesheet"))
        assertTrue(document, document.contains("xmlns:svg"))
        assertTrue(document, document.contains("<p>First.</p>"))
        assertTrue(document, document.startsWith("<html"))
    }

    @Test
    fun `a window is addressed from inside its own directory`() = kotlinx.coroutines.test.runTest {
        // Relative links in the text resolve against the document the window
        // came from, so the request arrives with a directory in front of it.
        val book = WindowedBook.build(listOf("OEBPS/text/ch1.xhtml")) { chapter.toByteArray() }
        val path = "OEBPS/text/" + book.pathFor(0)

        assertTrue(book.isWindowPath(path))
        assertEquals(0, book.indexOfPath(path))
    }

    @Test
    fun `an ordinary resource is not mistaken for a window`() = kotlinx.coroutines.test.runTest {
        val book = WindowedBook.build(listOf("ch1.xhtml")) { chapter.toByteArray() }
        assertTrue(!book.isWindowPath("OEBPS/images/cover.jpg"))
        assertEquals(null, book.indexOfPath("OEBPS/images/cover.jpg"))
    }

    @Test
    fun `a locator survives the windows being cut differently`() = kotlinx.coroutines.test.runTest {
        // The locator is the document and the offset, never the window index —
        // so it still means the same place if the window size ever changes.
        val long = "<html><body>" + "<p>${"word ".repeat(50)}</p>".repeat(400) + "</body></html>"
        val book = WindowedBook.build(listOf("ch1.xhtml")) { long.toByteArray() }

        val (index, fraction) = book.locate(spineIndex = 0, charOffset = 40_000)
        val locator = book.locatorFor(index, fraction)

        assertEquals(0, com.techhurts.librisinfernem.data.format.BookLocator.spineIndexOf(locator))
        val offset = com.techhurts.librisinfernem.data.format.BookLocator.charOffsetOf(locator)
        assertTrue("round-tripped to $offset", kotlin.math.abs(offset - 40_000) < 200)
    }

    @Test
    fun `a missing document does not produce a broken window`() = kotlinx.coroutines.test.runTest {
        val book = WindowedBook.build(listOf("gone.xhtml")) { null }
        assertEquals(0, book.windows.size)
        assertEquals(null, book.documentFor(0))
        // A book with nothing renderable still reports one unit, so the reader
        // shows an empty page rather than dividing by zero.
        assertEquals(1, book.size)
    }

    @Test
    fun `split windows inside an outer div remain valid XHTML`() = kotlinx.coroutines.test.runTest {
        // Real EPUB chapters routinely wrap every paragraph inside a single
        // <div class="chapter"> (or nested <section><div>). Slicing at </p>
        // without balancing ancestors leaves an unclosed <div> before </body>
        // and triggers Blink's strict XML error banner.
        val paragraph = "<p>" + "word ".repeat(60) + "<br/></p>\n"
        val longXhtml = buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append("""<html xmlns="http://www.w3.org/1999/xhtml">""")
            append("""<head><title>Chapter</title></head>""")
            append("""<body class="calibre"><section id="s1"><div class="chapter">""")
            append("<!-- chapter start -->")
            append(paragraph.repeat(250))
            append("</div></section></body></html>")
        }

        val book = WindowedBook.build(listOf("ch1.xhtml")) { longXhtml.toByteArray() }
        assertTrue("expected multiple windows, got ${book.size}", book.size >= 3)

        val parser = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        for (i in 0 until book.size) {
            val doc = book.documentFor(i)!!
            // Every window must parse as strict XML without tag mismatch errors.
            parser.newDocumentBuilder().parse(doc.byteInputStream())
            assertTrue("window $i lost body class", doc.contains("""<body class="calibre">"""))
            assertTrue("window $i lost chapter wrapper", doc.contains("""<div class="chapter">"""))
            assertTrue("window $i lost section wrapper", doc.contains("""<section id="s1">"""))
        }
    }
}
