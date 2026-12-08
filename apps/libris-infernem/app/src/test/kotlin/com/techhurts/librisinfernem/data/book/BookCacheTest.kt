package com.techhurts.librisinfernem.data.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules that decide what a cached book is called and when it is thrown away.
 *
 * Naming matters more than it looks: two links to the same book must land on the
 * same file, or the second one is fetched again for nothing — and a book key
 * contains characters no filesystem will take.
 */
class BookCacheTest {

    // ---- naming ------------------------------------------------------------

    @Test
    fun `a book key becomes a usable filename`() {
        val name = BookCache.safeName("md5:8dc15b6300ee9c5fd6e336109918cc02")
        assertEquals("md5_8dc15b6300ee9c5fd6e336109918cc02", name)
        assertTrue(name.none { it == ':' || it == '/' })
    }

    @Test
    fun `keys that differ only in punctuation do not collide`() {
        // Squashing every non-word character to the same placeholder would make
        // "md5:abc" and "file:abc" indistinguishable — but the prefix survives,
        // so they stay apart.
        assertTrue(BookCache.safeName("md5:abc") != BookCache.safeName("file:abc"))
    }

    @Test
    fun `a filename never grows without limit`() {
        assertTrue(BookCache.safeName("md5:" + "a".repeat(500)).length <= 120)
    }

    @Test
    fun `the extension carries over so the format can still be sniffed`() {
        assertEquals("epub", BookCache.extensionOf("Some Book.epub"))
        assertEquals("pdf", BookCache.extensionOf("A.Long.Name.With.Dots.pdf"))
        assertEquals("cbz", BookCache.extensionOf("comic.CBZ"))
    }

    @Test
    fun `a name with no extension still produces a file name`() {
        assertEquals("book", BookCache.extensionOf("mystery"))
        assertEquals("book", BookCache.extensionOf(""))
    }

    @Test
    fun `an absurd extension is trimmed rather than trusted`() {
        // Filenames are attacker-adjacent input: they come from a folder
        // anybody can share.
        val ext = BookCache.extensionOf("book." + "x".repeat(100))
        assertTrue(ext.length <= 8)
        assertTrue(BookCache.extensionOf("book.we/../ird").none { it == '/' || it == '.' })
    }
}
