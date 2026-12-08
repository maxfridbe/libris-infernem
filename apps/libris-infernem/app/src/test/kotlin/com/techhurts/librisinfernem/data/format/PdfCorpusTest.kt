package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.LocalFileRangeReader
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The PDF probe against a corpus of real files.
 *
 * Hand-built fixtures agree with whatever the parser happens to do. These are
 * thirty-odd PDFs written by LaTeX, LibreOffice, ImageMagick, ReportLab and
 * Word — the exact variety that makes "read the page count from the tail" hard,
 * and the only way to find out whether it actually holds.
 *
 * The corpus is a git submodule, so a plain clone doesn't have it and these
 * skip rather than fail. `git submodule update --init` turns them on.
 */
class PdfCorpusTest {

    /**
     * Where the corpus is mounted in the build container, and where it sits
     * relative to the module when the tests are run from an IDE on the host.
     */
    private val corpus = listOf(File("/test-docs/pdf"), File("../../test-docs/pdf"))
        .firstOrNull { it.isDirectory }
        ?: File("/test-docs/pdf")

    private fun pdfs(): List<File> =
        corpus.walkTopDown().filter { it.isFile && it.extension.equals("pdf", true) }.toList()

    private fun requireCorpus(): List<File> {
        val files = if (corpus.isDirectory) pdfs() else emptyList()
        assumeTrue(
            "test-docs/pdf is not checked out; run: git submodule update --init",
            files.isNotEmpty(),
        )
        return files
    }

    @Test
    fun `every file in the corpus is identified as a PDF`() = runTest {
        requireCorpus().forEach { file ->
            assertEquals(
                file.name,
                BookFormat.PDF,
                BookFormat.sniff(LocalFileRangeReader(file), file.name),
            )
        }
    }

    @Test
    fun `no real file makes the probe throw`() = runTest {
        // The bar every corpus test starts at: whatever the structure turns out
        // to be, a book must never take the library down with it.
        requireCorpus().forEach { file ->
            val meta = PdfProbe.read(LocalFileRangeReader(file))
            assertEquals(file.name, BookFormat.PDF, meta.format)
            assertTrue("${file.name} reported ${meta.pageCount} pages", meta.pageCount >= 0)
        }
    }

    @Test
    fun `nearly the whole corpus yields a page count`() = runTest {
        val files = requireCorpus()
        val counted = files.count { PdfProbe.read(LocalFileRangeReader(it)).pageCount > 0 }

        // 32 of 34 at the time of writing: both cross-reference forms and the
        // object streams the newer one uses. The two hold-outs are large files
        // whose catalogue sits beyond the window the walk is willing to read,
        // and they report nothing rather than guessing. A regression that
        // silently drops back to table-only support would fail here.
        assertTrue(
            "only $counted of ${files.size} yielded a page count",
            counted >= files.size - 3,
        )
    }

    @Test
    fun `page counts come from both cross-reference forms`() = runTest {
        val files = requireCorpus()

        // pdflatex emits compressed cross-reference streams exclusively, so
        // these files are unreadable without that support — and are the reason
        // it exists.
        val latex = files.filter { it.name.startsWith("pdflatex") }
        assumeTrue("no pdflatex samples in the corpus", latex.isNotEmpty())
        latex.forEach { file ->
            val meta = PdfProbe.read(LocalFileRangeReader(file))
            assertTrue("${file.name} yielded no page count", meta.pageCount > 0)
        }
    }

    @Test
    fun `the page count is right where it is known`() = runTest {
        // Files whose names state their own length are the only ones that can
        // check the number rather than merely its plausibility.
        val known = mapOf(
            "004-pdflatex-4-pages" to 4,
            "001-trivial" to 1,
        )
        val files = requireCorpus()

        known.forEach { (stem, pages) ->
            val file = files.firstOrNull { it.parentFile.name == stem || it.nameWithoutExtension == stem }
            if (file != null) {
                val meta = PdfProbe.read(LocalFileRangeReader(file))
                if (meta.pageCount > 0) {
                    assertEquals(file.name, pages, meta.pageCount)
                }
            }
        }
    }

    @Test
    fun `the probe reads a fraction of each file`() = runTest {
        val files = requireCorpus()
        val big = files.filter { it.length() > 200_000 }
        assumeTrue("no large files in the corpus", big.isNotEmpty())

        big.forEach { file ->
            val meta = PdfProbe.read(LocalFileRangeReader(file))
            // The whole point: metadata costs a few reads, not a download.
            assertTrue(
                "${file.name}: read ${meta.bytesRead} of ${file.length()}",
                meta.bytesRead < file.length() / 2,
            )
        }
    }

    @Test
    fun `a password-protected file is not mistaken for a broken one`() = runTest {
        val files = requireCorpus()
        val encrypted = files.firstOrNull { it.parentFile.name.contains("password") }
        assumeTrue("no encrypted sample in the corpus", encrypted != null)

        // Its structure is still readable even though its content is not, so
        // the probe should come back with a format and no drama.
        val meta = PdfProbe.read(LocalFileRangeReader(encrypted!!))
        assertEquals(BookFormat.PDF, meta.format)
    }
}
