package com.techhurts.librisinfernem.data.book

import com.techhurts.librisinfernem.data.format.ZipArchive
import com.techhurts.librisinfernem.testing.RecordingRangeReader
import com.techhurts.librisinfernem.testing.ZipBuilder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cache that stops a book being unzipped over and over.
 *
 * A rendered chapter asks for the same stylesheet and the same fonts on every
 * page turn, and a font can be a megabyte and a half. Inflating it each time
 * happens on the thread the WebView is waiting on.
 */
class ZipResourceServerTest {

    private fun archiveOf(vararg entries: Pair<String, ByteArray>) = runTest {
        ZipArchive.open(
            RecordingRangeReader(
                ZipBuilder.build(entries.map { ZipBuilder.Entry(it.first, it.second) })
            )
        )
    }

    private suspend fun server(vararg entries: Pair<String, ByteArray>): ZipResourceServer =
        ZipResourceServer(
            ZipArchive.open(
                RecordingRangeReader(
                    ZipBuilder.build(entries.map { ZipBuilder.Entry(it.first, it.second) })
                )
            )
        )

    @Test
    fun `an entry is only inflated once`() = runTest {
        val css = "body { color: red }".toByteArray()
        val server = server("OEBPS/style.css" to css)

        repeat(5) { assertArrayEquals(css, server.open("OEBPS/style.css")) }

        assertEquals(5, server.requests)
        // The first goes to the archive; the rest are free.
        assertEquals(4, server.hits)
    }

    @Test
    fun `the same entry under a different href still hits`() = runTest {
        val css = "body{}".toByteArray()
        val server = server("OEBPS/styles/main.css" to css)

        server.open("OEBPS/styles/main.css")
        // A relative href from a chapter one directory down resolves to the
        // same entry, and must not be inflated a second time.
        server.open("OEBPS/text/../styles/main.css")

        assertEquals(1, server.hits)
    }

    @Test
    fun `a missing entry is reported rather than cached`() = runTest {
        val server = server("a.css" to "x".toByteArray())
        assertNull(server.open("nowhere.css"))
        assertNull(server.open("nowhere.css"))
        assertEquals(0, server.hits)
    }

    @Test
    fun `an href that lost its directory still resolves`() = runTest {
        // Archives are inconsistent about leading paths; matching on the leaf
        // rescues hrefs that would otherwise 404 into a blank page.
        val server = server("OEBPS/images/cover.jpg" to "jpeg".toByteArray())
        assertArrayEquals("jpeg".toByteArray(), server.open("cover.jpg"))
    }

    @Test
    fun `the cache is bounded and drops the least recently used`() = runTest {
        val big = ByteArray(400) { it.toByte() }
        val server = ZipResourceServer(
            ZipArchive.open(
                RecordingRangeReader(
                    ZipBuilder.build(
                        (1..5).map { ZipBuilder.Entry("e$it.bin", big, deflate = false) }
                    )
                )
            ),
            maxCacheBytes = 1000,
        )

        // Three fit; the fourth and fifth push the earliest out.
        (1..5).forEach { server.open("e$it.bin") }
        val hitsBefore = server.hits
        // The first is long gone, so this goes back to the archive.
        server.open("e1.bin")
        assertEquals("e1 should have been evicted", hitsBefore, server.hits)
        // The most recent is still there.
        server.open("e5.bin")
        assertTrue("e5 should still be cached", server.hits > hitsBefore)
    }

    @Test
    fun `an entry larger than the whole budget is still served`() = runTest {
        val huge = ByteArray(5000) { it.toByte() }
        val server = ZipResourceServer(
            ZipArchive.open(
                RecordingRangeReader(
                    ZipBuilder.build(listOf(ZipBuilder.Entry("huge.bin", huge, deflate = false)))
                )
            ),
            maxCacheBytes = 1000,
        )
        // Caching it would evict everything else to hold one thing, but
        // refusing to serve it would lose the page.
        assertArrayEquals(huge, server.open("huge.bin"))
        assertArrayEquals(huge, server.open("huge.bin"))
        assertEquals(0, server.hits)
    }

    @Test
    fun `closing releases what was held`() = runTest {
        val server = server("a.css" to "x".toByteArray())
        server.open("a.css")
        server.close()
        val hitsBefore = server.hits
        server.open("a.css")
        assertEquals("nothing should survive a close", hitsBefore, server.hits)
    }
}
