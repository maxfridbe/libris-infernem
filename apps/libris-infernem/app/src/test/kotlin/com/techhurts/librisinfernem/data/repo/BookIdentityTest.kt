package com.techhurts.librisinfernem.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The identity rules decide whether two files are one book. Getting these wrong
 * either splits a book's progress in two or merges two books' progress into
 * one, so they are pinned down closely — including against real filenames from
 * a live Drive folder.
 */
class BookIdentityTest {

    // ---- key selection -----------------------------------------------------

    @Test
    fun `the same md5 gives the same key regardless of filename or folder`() {
        val a = BookIdentity.best(
            md5 = "8dc15b6300ee9c5fd6e336109918cc02",
            title = null, author = null, lengthHint = 0,
            name = "Craig_Alanson_Expeditionary_Force_Match_Game_B09V1X64YV.m4b",
            sizeBytes = 738_313_704,
        )
        // Same bytes, uploaded again under a different name — this pair really
        // exists in the test library.
        val b = BookIdentity.best(
            md5 = "8dc15b6300ee9c5fd6e336109918cc02",
            title = null, author = null, lengthHint = 0,
            name = "Craig_Alanson_Match_Game_Expeditionary_Force_Book_14.m4b",
            sizeBytes = 738_313_704,
        )
        assertEquals(a, b)
    }

    @Test
    fun `md5 comparison is case-insensitive`() {
        assertEquals(BookIdentity.fromMd5("ABCDEF01"), BookIdentity.fromMd5("abcdef01"))
    }

    @Test
    fun `different md5s give different keys`() {
        assertNotEquals(BookIdentity.fromMd5("aaaa"), BookIdentity.fromMd5("bbbb"))
    }

    @Test
    fun `md5 wins over metadata and filename`() {
        val key = BookIdentity.best(
            md5 = "deadbeef", title = "Some Title", author = "Someone",
            lengthHint = 1000, name = "file.m4b", sizeBytes = 10,
        )
        assertTrue(key.startsWith("md5:"))
    }

    @Test
    fun `metadata is used when there is no md5`() {
        val key = BookIdentity.best(
            md5 = null, title = "Project Hail Mary", author = "Andy Weir",
            lengthHint = 58_200_000, name = "phm.m4b", sizeBytes = 10,
        )
        assertTrue(key.startsWith("meta:"))
    }

    @Test
    fun `filename is the last resort`() {
        val key = BookIdentity.best(
            md5 = null, title = null, author = null, lengthHint = 0,
            name = "mystery.m4b", sizeBytes = 123,
        )
        assertTrue(key.startsWith("file:"))
    }

    @Test
    fun `a blank md5 does not produce a key`() {
        val key = BookIdentity.best(
            md5 = "   ", title = null, author = null, lengthHint = 0,
            name = "x.m4b", sizeBytes = 1,
        )
        assertFalse(key.startsWith("md5:"))
    }

    // ---- metadata fingerprint ----------------------------------------------

    @Test
    fun `metadata key ignores case punctuation and edition wording`() {
        val a = BookIdentity.fromMetadata("Project Hail Mary", "Andy Weir", 58_200_000)
        val b = BookIdentity.fromMetadata("project hail mary (Unabridged)", "ANDY WEIR!", 58_200_000)
        assertEquals(a, b)
    }

    @Test
    fun `metadata key tolerates a small length difference`() {
        val a = BookIdentity.fromMetadata("Book", "Author", 58_200_000)
        val b = BookIdentity.fromMetadata("Book", "Author", 58_200_999)
        assertEquals(a, b)
    }

    @Test
    fun `the tolerance works at page-count scale as well as at millisecond scale`() {
        // The same rule has to serve a 432-page book and a 16-hour recording,
        // which is why the bucket is proportional rather than a fixed width.
        assertEquals(
            BookIdentity.fromMetadata("Book", "Author", 432),
            BookIdentity.fromMetadata("Book", "Author", 434),
        )
        assertNotEquals(
            BookIdentity.fromMetadata("Book", "Author", 432),
            BookIdentity.fromMetadata("Book", "Author", 620),
        )
    }

    @Test
    fun `a book of unknown length still gets a key`() {
        assertNotNull(BookIdentity.fromMetadata("Book", "Author", 0))
        assertEquals(
            BookIdentity.fromMetadata("Book", "Author", 0),
            BookIdentity.fromMetadata("Book", "Author", -5),
        )
    }

    @Test
    fun `metadata key separates genuinely different editions`() {
        val a = BookIdentity.fromMetadata("Book", "Author", 58_200_000)
        val b = BookIdentity.fromMetadata("Book", "Author", 61_000_000)
        assertNotEquals(a, b)
    }

    @Test
    fun `metadata key needs a title`() {
        assertNull(BookIdentity.fromMetadata(null, "Author", 1000))
        assertNull(BookIdentity.fromMetadata("   ", "Author", 1000))
    }

    @Test
    fun `metadata key works without an author`() {
        assertNotNull(BookIdentity.fromMetadata("Solo Title", null, 1000))
    }

    @Test
    fun `file key ignores the extension and separators`() {
        assertEquals(
            BookIdentity.fromFile("The_Martian.m4b", 500),
            BookIdentity.fromFile("the martian.M4A", 500),
        )
    }

    @Test
    fun `file key separates different sizes`() {
        assertNotEquals(
            BookIdentity.fromFile("book.m4b", 500),
            BookIdentity.fromFile("book.m4b", 501),
        )
    }

    // ---- identifier mining -------------------------------------------------

    @Test
    fun `extracts audible asins from real filenames`() {
        val cases = mapOf(
            "A.G._Riddle_Lost_in_Time_B09WRTRR4F.m4b" to "B09WRTRR4F",
            "Andy_Weir_Project_Hail_Mary_B08G9PRS1K.m4b" to "B08G9PRS1K",
            "Carl_Hiaasen_Hoot_B002UUKQ0M.m4b" to "B002UUKQ0M",
            "Craig_Alanson_Convergence_Desperate_Measures_B0FH7CT5WH.m4b" to "B0FH7CT5WH",
        )
        cases.forEach { (name, expected) ->
            assertEquals(name, expected, BookIdentity.extractAsin(name))
        }
    }

    @Test
    fun `returns no asin when the filename has none`() {
        assertNull(BookIdentity.extractAsin("Craig_Alanson_Aftermath_Expeditionary_Force_Book_16.m4b"))
    }

    @Test
    fun `extracts isbn-10 identifiers`() {
        assertEquals(
            "1250241669",
            BookIdentity.extractIsbn("Cixin_Liu_Supernova_Era_1250241669.m4b"),
        )
        assertEquals(
            "0062969560",
            BookIdentity.extractIsbn("Becky_Chambers_A_Closed_and_Common_Orbit_0062969560.m4b"),
        )
    }

    @Test
    fun `prefers isbn-13 when both forms could match`() {
        assertEquals(
            "9781603935470",
            BookIdentity.extractIsbn("Some_Book_9781603935470.m4b"),
        )
    }

    @Test
    fun `does not mistake a book number for an isbn`() {
        assertNull(BookIdentity.extractIsbn("Craig_Alanson_Armageddon_Expeditionary_Force_Book_8.m4b"))
    }

    // ---- placeholder titles ------------------------------------------------

    @Test
    fun `builds a readable title from a filename`() {
        assertEquals(
            "Andy Weir Project Hail Mary",
            BookIdentity.titleFromFilename("Andy_Weir_Project_Hail_Mary_B08G9PRS1K.m4b"),
        )
    }

    @Test
    fun `strips isbn identifiers from the placeholder title`() {
        assertEquals(
            "Cixin Liu Supernova Era",
            BookIdentity.titleFromFilename("Cixin_Liu_Supernova_Era_1250241669.m4b"),
        )
    }

    @Test
    fun `leaves a filename with no identifier alone`() {
        assertEquals(
            "Dennis E Taylor Earthside Quantum Earth Book 2",
            BookIdentity.titleFromFilename("Dennis_E._Taylor_Earthside_Quantum_Earth_Book_2.m4b"),
        )
    }

    @Test
    fun `falls back to the raw name when nothing is left`() {
        assertEquals("B09WRTRR4F.m4b", BookIdentity.titleFromFilename("B09WRTRR4F.m4b"))
    }

    private fun assertNotNull(value: Any?) = assertTrue(value != null)
}
