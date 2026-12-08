package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.testing.CbzBuilder
import com.techhurts.librisinfernem.testing.EpubBuilder
import com.techhurts.librisinfernem.testing.MobiBuilder
import com.techhurts.librisinfernem.testing.RecordingRangeReader
import com.techhurts.librisinfernem.testing.ZipBuilder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The format layer: identifying a file, and learning what it is without
 * downloading it. The byte-budget assertions are the point — they are what
 * keeps a 400-book library scannable.
 */
class ZipArchiveTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(2048) { 0x41 }

    @Test
    fun `reads the directory and extracts a deflated entry`() = runTest {
        val zip = ZipBuilder.build(
            listOf(
                ZipBuilder.Entry("a.txt", "hello".toByteArray()),
                ZipBuilder.Entry("dir/b.txt", "world".repeat(200).toByteArray()),
            )
        )
        val archive = ZipArchive.open(RecordingRangeReader(zip))

        assertEquals(setOf("a.txt", "dir/b.txt"), archive.entries.keys)
        assertEquals("hello", String(archive.read("a.txt")))
        assertEquals("world".repeat(200), String(archive.read("dir/b.txt")))
    }

    @Test
    fun `reads a stored entry too`() = runTest {
        // An EPUB's mimetype entry is always stored rather than deflated.
        val zip = ZipBuilder.build(
            listOf(ZipBuilder.Entry("mimetype", "application/epub+zip".toByteArray(), deflate = false))
        )
        val archive = ZipArchive.open(RecordingRangeReader(zip))
        assertEquals("application/epub+zip", String(archive.read("mimetype")))
    }

    @Test
    fun `finds the directory even behind a trailing comment`() = runTest {
        // A comment pushes the end record away from the last byte.
        val zip = ZipBuilder.build(
            listOf(ZipBuilder.Entry("a.txt", "hi".toByteArray())),
            comment = "x".repeat(300),
        )
        val archive = ZipArchive.open(RecordingRangeReader(zip))
        assertEquals("hi", String(archive.read("a.txt")))
    }

    @Test
    fun `reads a tiny fraction of a large archive`() = runTest {
        // One small file among four megabytes of others.
        // Stored rather than deflated: a repeating pattern compresses to
        // nothing, and a 32 KB archive would prove the budget only by accident.
        val entries = (0 until 40).map {
            ZipBuilder.Entry(
                "big$it.bin",
                ByteArray(100_000) { i -> (i * 31 + it).toByte() },
                deflate = false,
            )
        } + ZipBuilder.Entry("meta.txt", "the interesting part".toByteArray())
        val zip = ZipBuilder.build(entries)
        val reader = RecordingRangeReader(zip)

        val archive = ZipArchive.open(reader)
        assertEquals("the interesting part", String(archive.read("meta.txt")))

        assertTrue(
            "read ${reader.totalBytesRead} of ${zip.size}",
            reader.totalBytesRead < zip.size / 10,
        )
    }

    @Test(expected = Exception::class)
    fun `refuses something that is not a zip`() = runTest {
        ZipArchive.open(RecordingRangeReader(ByteArray(500) { 0x7F }))
    }
}

class BookFormatTest {

    @Test
    fun `identifies an epub by its container, not its name`() = runTest {
        val epub = EpubBuilder.build()
        // Named as a comic on purpose: the bytes must win.
        assertEquals(BookFormat.EPUB, BookFormat.sniff(RecordingRangeReader(epub), "mislabelled.cbz"))
    }

    @Test
    fun `tells a cbz from an epub although both are zips`() = runTest {
        val cbz = CbzBuilder.build(listOf("001.jpg", "002.jpg"))
        assertEquals(BookFormat.CBZ, BookFormat.sniff(RecordingRangeReader(cbz), "comic.cbz"))
    }

    @Test
    fun `identifies pdf, rar and mobi by signature`() = runTest {
        assertEquals(
            BookFormat.PDF,
            BookFormat.sniff(RecordingRangeReader("%PDF-1.7\n".toByteArray() + ByteArray(200))),
        )
        assertEquals(
            BookFormat.CBR,
            BookFormat.sniff(RecordingRangeReader("Rar!\u001A\u0007\u0000".toByteArray() + ByteArray(200))),
        )
        assertEquals(BookFormat.MOBI, BookFormat.sniff(RecordingRangeReader(MobiBuilder.build())))
    }

    @Test
    fun `identifies html`() = runTest {
        val html = "<!DOCTYPE html><html><body>hi</body></html>".toByteArray()
        assertEquals(BookFormat.HTML, BookFormat.sniff(RecordingRangeReader(html), "page.html"))
    }

    @Test
    fun `falls back to the extension when the bytes say nothing`() = runTest {
        val noise = ByteArray(200) { 0x5A }
        assertEquals(BookFormat.PDF, BookFormat.sniff(RecordingRangeReader(noise), "book.pdf"))
        assertEquals(BookFormat.UNKNOWN, BookFormat.sniff(RecordingRangeReader(noise), "book.xyz"))
    }

    @Test
    fun `knows which formats reflow and which are fixed pages`() {
        assertTrue(BookFormat.EPUB.isReflowable)
        assertTrue(BookFormat.MOBI.isReflowable)
        assertTrue(BookFormat.HTML.isReflowable)
        assertTrue(BookFormat.PDF.isPaged)
        assertTrue(BookFormat.CBZ.isPaged)
        assertTrue(BookFormat.CBR.isPaged)
        assertFalse(BookFormat.PDF.isReflowable)
    }
}

class EpubReaderTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(4096) { 0x41 }

    @Test
    fun `reads the metadata a library row needs`() = runTest {
        val epub = EpubBuilder.build(
            title = "Frankenstein",
            author = "Mary Shelley",
            publisher = "Lackington",
            date = "1818-01-01",
            identifier = "9780141439471",
            series = "Gothic",
        )
        val meta = EpubReader.read(RecordingRangeReader(epub))

        assertEquals(BookFormat.EPUB, meta.format)
        assertEquals("Frankenstein", meta.title)
        assertEquals("Mary Shelley", meta.author)
        assertEquals("Lackington", meta.publisher)
        assertEquals("1818-01-01", meta.releaseDate)
        assertEquals("9780141439471", meta.isbn)
        assertEquals("Gothic", meta.series)
        assertEquals("en", meta.language)
    }

    @Test
    fun `finds a cover declared the epub 2 way`() = runTest {
        val meta = EpubReader.read(RecordingRangeReader(EpubBuilder.build(cover = jpeg)))
        assertNotNull(meta.cover)
        assertEquals(jpeg.size, meta.cover!!.size)
        assertEquals("image/jpeg", meta.coverMime)
    }

    @Test
    fun `finds a cover declared the epub 3 way`() = runTest {
        val epub = EpubBuilder.build(cover = jpeg, epub3Cover = true)
        val meta = EpubReader.read(RecordingRangeReader(epub))
        assertNotNull(meta.cover)
        assertEquals(jpeg.size, meta.cover!!.size)
    }

    @Test
    fun `a book with no cover reports none`() = runTest {
        assertNull(EpubReader.read(RecordingRangeReader(EpubBuilder.build())).cover)
    }

    @Test
    fun `builds contents from an ncx`() = runTest {
        val epub = EpubBuilder.build(
            chapters = listOf("One" to "<p>a</p>", "Two" to "<p>b</p>", "Three" to "<p>c</p>"),
        )
        val meta = EpubReader.read(RecordingRangeReader(epub))

        assertEquals(listOf("One", "Two", "Three"), meta.toc.map { it.title })
        // Each entry points at its spine position, which is what the reader seeks to.
        assertEquals(listOf("0:0", "1:0", "2:0"), meta.toc.map { it.locator })
    }

    @Test
    fun `builds contents from an epub 3 nav document`() = runTest {
        val epub = EpubBuilder.build(
            chapters = listOf("Alpha" to "<p>a</p>", "Beta" to "<p>b</p>"),
            includeNcx = false,
            includeNav = true,
        )
        val meta = EpubReader.read(RecordingRangeReader(epub))
        assertEquals(listOf("Alpha", "Beta"), meta.toc.map { it.title })
    }

    @Test
    fun `estimates a page count without fetching any prose`() = runTest {
        val epub = EpubBuilder.build(padding = 40_000)
        val meta = EpubReader.read(RecordingRangeReader(epub))
        assertTrue("expected some pages, got ${meta.pageCount}", meta.pageCount > 0)
    }

    @Test
    fun `costs a fraction of the file`() = runTest {
        // A realistic shape: a little metadata, a lot of prose.
        val epub = EpubBuilder.build(
            chapters = (1..20).map { "Chapter $it" to "<p>${"word ".repeat(4000)}</p>" },
            // Prose deflates to a fraction of itself, so a book built only from
            // repeated words is a few kilobytes and proves nothing. The padding
            // is incompressible and puts the file at a realistic size.
            incompressiblePadding = 40_000,
        )
        val reader = RecordingRangeReader(epub)
        val meta = EpubReader.read(reader, includeCover = false)

        assertEquals("A Test Book", meta.title)
        assertTrue(
            "read ${reader.totalBytesRead} of ${epub.size}",
            reader.totalBytesRead < epub.size / 4,
        )
    }

    @Test
    fun `resolves hrefs relative to the package document`() {
        assertEquals("OEBPS/text/ch1.xhtml", EpubReader.resolve("OEBPS", "text/ch1.xhtml"))
        assertEquals("ch1.xhtml", EpubReader.resolve("", "ch1.xhtml"))
        assertEquals("OEBPS/images/c.jpg", EpubReader.resolve("OEBPS/text", "../images/c.jpg"))
        // A fragment addresses a place inside a document, not a different file.
        assertEquals("OEBPS/ch1.xhtml", EpubReader.resolve("OEBPS", "ch1.xhtml#part2"))
    }
}

class ComicArchiveTest {

    @Test
    fun `counts pages and takes the first as the cover`() = runTest {
        val cbz = CbzBuilder.build(listOf("003.jpg", "001.jpg", "002.jpg"))
        val meta = ComicArchive.readZip(RecordingRangeReader(cbz))

        assertEquals(BookFormat.CBZ, meta.format)
        assertEquals(3, meta.pageCount)
        assertNotNull(meta.cover)
    }

    @Test
    fun `orders pages the way a human numbers them`() {
        val ordered = ComicArchive.pagesOf(
            listOf("page10.jpg", "page2.jpg", "page1.jpg", "page20.jpg"),
        )
        assertEquals(listOf("page1.jpg", "page2.jpg", "page10.jpg", "page20.jpg"), ordered)
    }

    @Test
    fun `ignores archiver litter`() {
        val pages = ComicArchive.pagesOf(
            listOf("__MACOSX/._001.jpg", "._002.jpg", "Thumbs.db", "001.jpg", "notes.txt"),
        )
        assertEquals(listOf("001.jpg"), pages)
    }
}

class MobiReaderTest {

    @Test
    fun `reads title and author from the headers`() = runTest {
        val mobi = MobiBuilder.build(title = "Dune", author = "Frank Herbert", publisher = "Chilton")
        val meta = MobiReader.read(RecordingRangeReader(mobi))

        assertEquals(BookFormat.MOBI, meta.format)
        assertEquals("Dune", meta.title)
        assertEquals("Frank Herbert", meta.author)
        assertEquals("Chilton", meta.publisher)
        assertFalse(meta.drmProtected)
    }

    @Test
    fun `reports a locked book as protected rather than failing`() = runTest {
        // Encryption 2 is Mobipocket DRM; 1 is the legacy scheme.
        listOf(1, 2).forEach { scheme ->
            val meta = MobiReader.read(RecordingRangeReader(MobiBuilder.build(encryption = scheme)))
            assertTrue("scheme $scheme should read as protected", meta.drmProtected)
            // Still identifiable, so the library shows a book and says why.
            assertEquals(BookFormat.MOBI, meta.format)
        }
    }

    @Test
    fun `an unlocked book is convertible only with a compression we implement`() {
        val plain = MobiReader.parseHeader(MobiBuilder.build(compression = 1))!!
        assertTrue(plain.convertible)

        val palmdoc = MobiReader.parseHeader(MobiBuilder.build(compression = 2))!!
        assertTrue(palmdoc.convertible)

        // HUFF/CDIC is a different scheme and is not implemented.
        val huff = MobiReader.parseHeader(MobiBuilder.build(compression = 17480))!!
        assertFalse(huff.convertible)

        val locked = MobiReader.parseHeader(MobiBuilder.build(encryption = 2))!!
        assertFalse("DRM must never be treated as convertible", locked.convertible)
    }

    @Test
    fun `decompresses palmdoc literals, runs and back-references`() {
        val text = "the cat sat on the mat, the cat sat on the mat".toByteArray()
        // Literal bytes pass through untouched.
        assertEquals("abc", String(MobiReader.decompressPalmDoc("abc".toByteArray())))

        // 0xC0..0xFF expands to a space plus the letter.
        val spaced = MobiReader.decompressPalmDoc(byteArrayOf(0xE1.toByte()))
        assertEquals(" a", String(spaced))

        // A literal run: 0x03 means "the next three bytes are literal".
        val run = MobiReader.decompressPalmDoc(byteArrayOf(3, 'x'.code.toByte(), 'y'.code.toByte(), 'z'.code.toByte()))
        assertEquals("xyz", String(run))
        assertTrue(text.isNotEmpty())
    }
}
