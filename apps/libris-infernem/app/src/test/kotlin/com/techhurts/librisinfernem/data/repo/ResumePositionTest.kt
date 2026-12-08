package com.techhurts.librisinfernem.data.repo

import com.techhurts.librisinfernem.ui.common.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * How a saved position is described back to the reader.
 *
 * A page number is only meaningful where pages are: a PDF has real ones, an
 * EPUB does not. Its page count is estimated from character count, so it moves
 * with the text size, the margins and the screen — telling somebody they were
 * on "page 58 of 166" is telling them something that stops being true the next
 * time they change the type size.
 *
 * What survives is the locator: a document and an offset inside it, neither of
 * which reflowing can disturb. Resolved against the contents, that names the
 * chapter, and a chapter means the same thing at any size.
 */
class ResumePositionTest {

    private val toc = """
        [
          {"title":"Cover","locator":"0:0","depth":0},
          {"title":"Chapter One","locator":"2:0","depth":0},
          {"title":"Chapter Two","locator":"5:0","depth":0},
          {"title":"Chapter Three","locator":"9:0","depth":0}
        ]
    """.trimIndent()

    private fun section(locator: String, isPaged: Boolean = false) =
        PositionRepository.sectionFor(toc, locator, isPaged)

    // ---- naming the place --------------------------------------------------

    @Test
    fun `a position is named by the section that contains it`() {
        assertEquals("Chapter One", section("2:4300"))
        assertEquals("Chapter One", section("4:120"))
        assertEquals("Chapter Two", section("5:0"))
        assertEquals("Chapter Three", section("11:900"))
    }

    @Test
    fun `a position before the first entry still resolves`() {
        assertEquals("Cover", section("0:0"))
    }

    @Test
    fun `a book with no contents simply has no section`() {
        assertNull(PositionRepository.sectionFor(null, "3:100", isPaged = false))
        assertNull(PositionRepository.sectionFor("[]", "3:100", isPaged = false))
    }

    @Test
    fun `damaged contents do not take the dialog down with them`() {
        assertNull(PositionRepository.sectionFor("{not json", "3:100", isPaged = false))
    }

    @Test
    fun `a fixed book resolves by page rather than by document`() {
        val pdfToc = """[{"title":"Preface","locator":"1","depth":0},
                         {"title":"Algorithms","locator":"40","depth":0}]"""
        assertEquals("Preface", PositionRepository.sectionFor(pdfToc, "12", isPaged = true))
        assertEquals("Algorithms", PositionRepository.sectionFor(pdfToc, "80", isPaged = true))
    }

    // ---- what may be claimed about a position ------------------------------

    @Test
    fun `only a book with real pages gets a page number`() {
        // The bug: the resume dialog inferred "has pages" from "has a page
        // count", and every EPUB has an estimated one.
        assertEquals("Page 84 of 166", Format.position(0.5f, 166, paged = true))
        assertEquals("50%", Format.position(0.5f, 166, paged = false))
    }

    @Test
    fun `a reflowable position is unchanged by a different page estimate`() {
        // Same place in the book, two text sizes, two estimates. What is
        // reported has to be the same, because the reader has not moved.
        val atHalfway = 0.5f
        assertEquals(
            Format.position(atHalfway, 166, paged = false),
            Format.position(atHalfway, 240, paged = false),
        )
    }

    @Test
    fun `a fixed position is not affected either, because its pages are real`() {
        assertEquals("Page 51 of 100", Format.position(0.5f, 100, paged = true))
        assertEquals("Page 51 of 100", Format.position(0.5f, 100, paged = true))
    }
}
