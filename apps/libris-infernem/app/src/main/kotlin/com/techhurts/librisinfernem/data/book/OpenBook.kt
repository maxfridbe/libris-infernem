package com.techhurts.librisinfernem.data.book

import com.techhurts.librisinfernem.data.format.BookFormat
import com.techhurts.librisinfernem.data.format.BookMetadata
import com.techhurts.librisinfernem.data.format.EpubReader
import com.techhurts.librisinfernem.data.format.MobiReader
import com.techhurts.librisinfernem.data.format.TocEntry
import com.techhurts.librisinfernem.data.format.ZipArchive
import com.techhurts.librisinfernem.data.io.RangeReader
import java.io.File

/**
 * A book opened far enough to render.
 *
 * The probe that fills the library reads a few kilobytes and stops; this reads
 * the parts a reader actually needs — the spine, the page count, the archive
 * handle that serves images. Split from the probe on purpose, so browsing a
 * 400-book library never pays for the work of opening one.
 */
sealed interface OpenBook {

    val metadata: BookMetadata
    val toc: List<TocEntry>

    /** Total addressable positions: spine documents, or pages. */
    val unitCount: Int

    /**
     * Flowing text: EPUB, HTML and converted MOBI. The reader renders these in a
     * WebView, which is what makes themes and font scaling a matter of CSS.
     */
    class Reflowable(
        override val metadata: BookMetadata,
        override val toc: List<TocEntry>,
        /** Document hrefs, in reading order, relative to [resources]. */
        val spine: List<String>,
        val resources: ResourceServer,
        /**
         * The text divided into windows small enough to lay out quickly.
         *
         * A chapter rendered whole becomes a multi-column strip as wide as the
         * chapter, and all of it is laid out before the first page appears.
         * Reading a window at a time keeps that bounded — the renderer's unit
         * of work is tens of pages rather than hundreds.
         */
        val paged: WindowedBook,
    ) : OpenBook {
        override val unitCount: Int get() = paged.size
    }

    /**
     * Fixed pages: PDF and comics. Nothing to reflow, so the theme can only
     * filter the rendered image and scaling means zoom.
     */
    class Paged(
        override val metadata: BookMetadata,
        override val toc: List<TocEntry>,
        val pages: PageSource,
    ) : OpenBook {
        override val unitCount: Int get() = maxOf(pages.pageCount, 1)
    }

    /**
     * The file is a book, and is locked. A first-class state rather than an
     * error: the library should show a DRM-protected book as a book, and say
     * plainly why it won't open.
     */
    class Locked(
        override val metadata: BookMetadata,
        val reason: String,
    ) : OpenBook {
        override val toc: List<TocEntry> get() = emptyList()
        override val unitCount: Int get() = 1
    }
}

/** Supplies the documents and images a reflowable book references. */
interface ResourceServer {
    /** Bytes for a path relative to the book's root, or null if absent. */
    suspend fun open(path: String): ByteArray?
    fun mimeTypeOf(path: String): String
    fun close() {}
}

/** Supplies rendered pages for a fixed-layout book. */
interface PageSource {
    val pageCount: Int

    /**
     * Renders one page at roughly [widthPx] wide.
     *
     * Returns encoded image bytes rather than a Bitmap so the same interface
     * covers comics (which already hold JPEGs) and PDFs (which must rasterise),
     * and so the caller decides how to decode and cache.
     */
    suspend fun page(index: Int, widthPx: Int): ByteArray?
    fun close() {}
}

/**
 * Opens whatever the format layer identified.
 *
 * [localFile] is required for the formats whose libraries insist on a seekable
 * file — PDF and CBR. Everything else opens straight off a [RangeReader], so a
 * streamed EPUB starts on the first page without waiting for the whole file.
 */
object BookOpener {

    /** Formats that cannot be streamed and must be downloaded first. */
    val REQUIRES_LOCAL_FILE = setOf(BookFormat.PDF, BookFormat.CBR)

    fun requiresDownload(format: BookFormat): Boolean = format in REQUIRES_LOCAL_FILE

    suspend fun open(
        format: BookFormat,
        metadata: BookMetadata,
        reader: RangeReader?,
        localFile: File?,
    ): OpenBook {
        if (metadata.drmProtected) {
            return OpenBook.Locked(
                metadata,
                "This file is protected by DRM, so it can only be opened in the app it was " +
                    "bought from. Its details are still shown here.",
            )
        }
        return when (format) {
            BookFormat.EPUB -> openEpub(metadata, requireReader(reader))
            BookFormat.HTML -> openHtml(metadata, requireReader(reader))
            BookFormat.MOBI -> openMobi(metadata, requireReader(reader))
            BookFormat.CBZ -> openCbz(metadata, requireReader(reader))
            BookFormat.CBR -> OpenBook.Paged(
                metadata,
                metadata.toc,
                RarPageSource.open(requireFile(localFile, format)),
            )
            BookFormat.PDF -> PdfDocument.open(requireFile(localFile, format), metadata)
            BookFormat.UNKNOWN -> OpenBook.Locked(
                metadata,
                "This file isn't in a format the reader recognises.",
            )
        }
    }

    private fun requireReader(reader: RangeReader?): RangeReader =
        reader ?: error("no reader for a streamable format")

    private fun requireFile(file: File?, format: BookFormat): File =
        file ?: error("${format.label} must be downloaded before it can be opened")

    private suspend fun openEpub(metadata: BookMetadata, reader: RangeReader): OpenBook {
        val archive = ZipArchive.open(reader)
        val spine = EpubReader.spine(reader)
        val resources = ZipResourceServer(archive)
        return OpenBook.Reflowable(
            metadata = metadata,
            toc = metadata.toc,
            spine = spine,
            resources = resources,
            paged = WindowedBook.build(spine) { resources.open(it) },
        )
    }

    private suspend fun openHtml(metadata: BookMetadata, reader: RangeReader): OpenBook {
        // A lone HTML file is its own single-document spine. Images that point
        // outside the file simply won't resolve, which is the honest outcome.
        val bytes = reader.read(0, reader.size() - 1)
        val resources = SingleDocumentServer(bytes)
        return OpenBook.Reflowable(
            metadata = metadata,
            toc = metadata.toc,
            spine = listOf(SINGLE_DOCUMENT),
            resources = resources,
            paged = WindowedBook.build(listOf(SINGLE_DOCUMENT)) { resources.open(it) },
        )
    }

    private suspend fun openMobi(metadata: BookMetadata, reader: RangeReader): OpenBook {
        val html = MobiReader.extractHtml(reader)
            ?: return OpenBook.Locked(
                metadata,
                "This MOBI uses a layout the converter doesn't handle. Converting it with " +
                    "Calibre to EPUB will open fine.",
            )
        // The converted HTML is one long document; splitting it at the anchors
        // the TOC already points to gives the reader real page boundaries.
        val documents = MobiReader.splitSections(html)
        val spine = documents.indices.map { "section$it.html" }
        val resources = MemoryResourceServer(
            documents.mapIndexed { i, doc -> "section$i.html" to doc.toByteArray() }.toMap()
        )
        return OpenBook.Reflowable(
            metadata = metadata,
            toc = metadata.toc,
            spine = spine,
            resources = resources,
            paged = WindowedBook.build(spine) { resources.open(it) },
        )
    }

    private suspend fun openCbz(metadata: BookMetadata, reader: RangeReader): OpenBook {
        val archive = ZipArchive.open(reader)
        return OpenBook.Paged(metadata, emptyList(), ZipPageSource(archive))
    }

    const val SINGLE_DOCUMENT = "index.html"
}

/**
 * Holds the most recently opened book so it need not be opened twice.
 *
 * Leaving the reader and coming back is the commonest thing a person does with
 * it — to check the contents, to change the text size, to look something up.
 * Every one of those used to re-read the archive directory, re-resolve the
 * spine and re-inflate the stylesheet.
 *
 * Exactly one book is kept. A second is a comic's worth of images too many, and
 * the one book that matters is the one being read.
 */
object OpenBooks {

    private var key: String? = null
    private var book: OpenBook? = null

    @Synchronized
    fun take(bookKey: String): OpenBook? =
        if (key == bookKey) book else null

    @Synchronized
    fun keep(bookKey: String, opened: OpenBook) {
        if (key == bookKey && book === opened) return
        close()
        key = bookKey
        book = opened
    }

    /** Releases whatever is held — file handles included. */
    @Synchronized
    fun close() {
        when (val held = book) {
            is OpenBook.Paged -> held.pages.close()
            is OpenBook.Reflowable -> held.resources.close()
            else -> Unit
        }
        key = null
        book = null
    }
}
