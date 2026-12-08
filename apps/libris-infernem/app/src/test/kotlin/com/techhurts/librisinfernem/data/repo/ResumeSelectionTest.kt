package com.techhurts.librisinfernem.data.repo

import com.techhurts.librisinfernem.data.db.ProgressEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decides which book "continue reading" opens, and where in it.
 */
class ResumeSelectionTest {

    private fun progress(
        key: String,
        progress: Float,
        locator: String = "0:0",
        updatedAt: Long = 1000,
    ) = ProgressEntity(
        bookKey = key,
        locator = locator,
        progress = progress,
        pageCount = 400,
        updatedAt = updatedAt,
    )

    @Test
    fun `picks the most recently read book`() {
        val chosen = ResumeSelection.pick(
            listOf(
                progress("old", 0.60f, updatedAt = 100),
                progress("newest", 0.12f, updatedAt = 900),
                progress("middle", 0.90f, updatedAt = 500),
            )
        )
        // Recency wins over how far in each book is.
        assertEquals("newest", chosen?.bookKey)
    }

    @Test
    fun `ignores books barely started`() {
        val chosen = ResumeSelection.pick(
            listOf(
                progress("barely", 0.002f, updatedAt = 900),
                progress("real", 0.60f, updatedAt = 100),
            )
        )
        assertEquals("real", chosen?.bookKey)
    }

    @Test
    fun `ignores books already finished`() {
        val chosen = ResumeSelection.pick(
            listOf(
                // Sitting on the last page; there is nothing left to continue.
                progress("done", 1.0f, updatedAt = 900),
                progress("unfinished", 0.60f, updatedAt = 100),
            )
        )
        assertEquals("unfinished", chosen?.bookKey)
    }

    @Test
    fun `a book near but not at the end is still resumable`() {
        val nearlyDone = progress("nearly", 0.95f, updatedAt = 900)
        assertFalse(ResumeSelection.isEffectivelyFinished(nearlyDone))
        assertEquals("nearly", ResumeSelection.pick(listOf(nearlyDone))?.bookKey)
    }

    @Test
    fun `nothing to resume returns nothing`() {
        assertNull(ResumeSelection.pick(emptyList()))
        assertNull(ResumeSelection.pick(listOf(progress("barely", 0.001f))))
        assertNull(ResumeSelection.pick(listOf(progress("done", 0.99f))))
    }

    @Test
    fun `resuming opens exactly where you stopped`() {
        // Unlike the audiobook original there is no rewind: the page you left
        // is still the page you want, and nudging it back would only annoy.
        val p = progress("book", 0.42f, locator = "12:4300")
        assertEquals("12:4300", ResumeSelection.startLocator(p))
    }

    @Test
    fun `a book with no saved locator resumes at the beginning`() {
        assertEquals("", ResumeSelection.startLocator(progress("book", 0.42f, locator = "")))
    }

    @Test
    fun `the finished threshold is a tolerance not an exact match`() {
        // Two pages from the end counts as finished; a tenth of the book does not.
        assertTrue(ResumeSelection.isEffectivelyFinished(progress("a", 0.99f)))
        assertFalse(ResumeSelection.isEffectivelyFinished(progress("b", 0.90f)))
    }

    @Test
    fun `the thresholds agree with the ones the resume dialog uses`() {
        // Two constants, one meaning: a book the library calls "in progress"
        // must be one this will actually offer to resume.
        assertEquals(ResumeOptions.MIN_MEANINGFUL_PROGRESS, ResumeSelection.MIN_PROGRESS)
        assertEquals(ResumeOptions.FINISH_THRESHOLD, ResumeSelection.FINISH_THRESHOLD)
    }
}
