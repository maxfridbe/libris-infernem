package com.techhurts.librisinfernem.data.book

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which parser a book's own documents get.
 *
 * Both cases below were found by opening a real book and seeing nothing: one
 * blanks under the HTML parser, the other would blank under the XML one. The
 * file extension distinguishes neither, which is why the content has to.
 */
class DocumentTypeTest {

    private fun typeOf(path: String, content: String) =
        DocumentType.of(path, content.toByteArray())

    @Test
    fun `a namespace-prefixed cover is served as XHTML`() {
        // Real EPUB, real cover page. Under the HTML parser `svg:svg` is an
        // unknown element and the page renders as nothing at all.
        val cover = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:svg="http://www.w3.org/2000/svg">
              <body><div><svg:svg viewBox="0 0 507 681"><svg:path d="M0,0"/></svg:svg></div></body>
            </html>
        """.trimIndent()
        assertEquals("application/xhtml+xml", typeOf("BFG/xhtml/cover.html", cover))
    }

    @Test
    fun `an XML prolog is enough on its own`() {
        assertEquals(
            "application/xhtml+xml",
            typeOf("OEBPS/cover.html", "<?xml version='1.0' encoding='utf-8'?><html><body/></html>"),
        )
    }

    @Test
    fun `plain HTML gets the forgiving parser`() {
        // Under XML a single bare ampersand here would be a fatal parse error.
        assertEquals(
            "text/html",
            typeOf("chapter1.html", "<html><body><p>Fish & chips</p></body></html>"),
        )
    }

    @Test
    fun `an inline svg namespace does not make a document XHTML`() {
        // `xmlns` on an inline <svg> is ordinary HTML5 and says nothing about
        // how the document as a whole should be parsed. Only the root counts.
        val html = """
            <!doctype html><html><body>
              <p>Tom & Jerry</p>
              <svg xmlns="http://www.w3.org/2000/svg"><circle r="4"/></svg>
            </body></html>
        """.trimIndent()
        assertEquals("text/html", typeOf("chapter2.html", html))
    }

    @Test
    fun `the extension is not what decides it`() {
        // The same bytes either way round: an .xhtml file that is plain HTML,
        // and an .html file that is XHTML. Both turn up in real books.
        val plain = "<html><body><p>hello</p></body></html>"
        val xhtml = """<html xmlns="http://www.w3.org/1999/xhtml"><body/></html>"""
        assertEquals("text/html", typeOf("a.xhtml", plain))
        assertEquals("application/xhtml+xml", typeOf("b.html", xhtml))
    }

    @Test
    fun `everything that is not a document keeps its own type`() {
        assertEquals("image/jpeg", typeOf("images/cover.jpg", "notreallyajpeg"))
        assertEquals("text/css", typeOf("styles/stylesheet.css", "body{}"))
        assertEquals("font/ttf", typeOf("fonts/CharisSILR.ttf", " "))
    }

    @Test
    fun `an empty or truncated document does not throw`() {
        assertEquals("text/html", typeOf("empty.html", ""))
        assertEquals("text/html", typeOf("cut.html", "<htm"))
    }
}
