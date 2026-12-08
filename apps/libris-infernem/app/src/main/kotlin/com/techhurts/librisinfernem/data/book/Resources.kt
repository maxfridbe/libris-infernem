package com.techhurts.librisinfernem.data.book

import com.techhurts.librisinfernem.data.format.ZipArchive

/**
 * Serves an EPUB's or CBZ's entries out of the archive, inflating each one once.
 *
 * A rendered chapter asks for the same stylesheet, the same fonts and often the
 * same images over and over — every page turn re-requests them, and a font can
 * be a megabyte and a half. Inflating that on each request is pure waste, and it
 * happens on the WebView's own thread while it waits.
 *
 * So decompressed entries are kept until they add up to [maxCacheBytes], with
 * the least recently used dropped first. Bounded because a comic is a hundred
 * megabytes of images and holding all of it would be worse than the problem.
 */
class ZipResourceServer(
    private val archive: ZipArchive,
    private val maxCacheBytes: Long = 24L * 1024 * 1024,
) : ResourceServer {

    /** Access-ordered, so iteration yields least-recently-used first. */
    private val cache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var cachedBytes = 0L

    /** Entries served and how many of those never touched the archive. */
    @Volatile var requests: Int = 0
        private set

    @Volatile var hits: Int = 0
        private set

    override suspend fun open(path: String): ByteArray? {
        val name = normalise(path)
        synchronized(cache) {
            requests++
            cache[name]?.let {
                hits++
                return it
            }
        }

        val bytes = readFromArchive(name) ?: return null

        synchronized(cache) {
            // An entry larger than the whole budget is served but not kept;
            // caching it would evict everything else to hold one thing.
            if (bytes.size <= maxCacheBytes) {
                cache[name] = bytes
                cachedBytes += bytes.size
                val iterator = cache.entries.iterator()
                while (cachedBytes > maxCacheBytes && iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key == name) continue
                    cachedBytes -= entry.value.size
                    iterator.remove()
                }
            }
        }
        return bytes
    }

    private suspend fun readFromArchive(name: String): ByteArray? {
        if (archive.contains(name)) return runCatching { archive.read(name) }.getOrNull()
        // Archives are inconsistent about leading paths, so a miss falls back to
        // matching on the file's own name — enough to rescue most stray hrefs.
        val leaf = name.substringAfterLast('/')
        val match = archive.names { it.substringAfterLast('/') == leaf }.firstOrNull() ?: return null
        return runCatching { archive.read(match) }.getOrNull()
    }

    override fun mimeTypeOf(path: String): String = MimeTypes.of(path)

    override fun close() {
        synchronized(cache) {
            cache.clear()
            cachedBytes = 0
        }
    }
}

/** A single in-memory document, for a bare HTML file. */
class SingleDocumentServer(private val bytes: ByteArray) : ResourceServer {
    override suspend fun open(path: String): ByteArray? =
        if (normalise(path) == BookOpener.SINGLE_DOCUMENT) bytes else null

    override fun mimeTypeOf(path: String): String = "text/html"
}

/** Documents already converted into memory, as MOBI produces. */
class MemoryResourceServer(private val entries: Map<String, ByteArray>) : ResourceServer {
    override suspend fun open(path: String): ByteArray? = entries[normalise(path)]
    override fun mimeTypeOf(path: String): String = MimeTypes.of(path)
}

/** Pages read out of a CBZ. */
class ZipPageSource(private val archive: ZipArchive) : PageSource {

    private val pages: List<String> =
        com.techhurts.librisinfernem.data.format.ComicArchive.pagesOf(archive.names())

    override val pageCount: Int get() = pages.size

    /** Comics already hold encoded images, so width is irrelevant here. */
    override suspend fun page(index: Int, widthPx: Int): ByteArray? {
        val name = pages.getOrNull(index) ?: return null
        return runCatching { archive.read(name) }.getOrNull()
    }
}

/**
 * Resolves `..` and `.` in an href without pulling in a URI parser.
 *
 * EPUB hrefs are relative to the document that contains them, and the ones that
 * climb out of a subdirectory are common enough that ignoring them would break
 * real books.
 */
internal fun normalise(path: String): String {
    val cleaned = path.substringBefore('#').substringBefore('?').trimStart('/')
    if (".." !in cleaned && "./" !in cleaned) return cleaned
    val out = ArrayDeque<String>()
    cleaned.split('/').forEach { part ->
        when (part) {
            "", "." -> Unit
            ".." -> out.removeLastOrNull()
            else -> out.addLast(part)
        }
    }
    return out.joinToString("/")
}

/**
 * Decides how a book's own documents should be parsed.
 *
 * EPUB chapters are XHTML, and the two parsers are not interchangeable:
 *
 * - The **XML parser** understands namespace prefixes, which matter: a cover
 *   page written as `<svg:svg><svg:path/></svg:svg>` is valid XHTML and renders
 *   as nothing at all under the HTML parser, which reads `svg:svg` as an
 *   unknown element and draws a blank page.
 * - The **HTML parser** recovers from malformed markup, which also matters:
 *   under XML a single unescaped ampersand anywhere in a chapter is a fatal
 *   parse error, and again the reader shows a blank page.
 *
 * Neither is right for everything, and the file extension does not decide it —
 * plenty of EPUBs name XHTML documents `.html`. So the content does: a document
 * that declares an XML prolog or an XHTML namespace is treated as XHTML,
 * because it was written to be, and everything else gets the forgiving parser.
 */
object DocumentType {

    /** Enough of the head to find a prolog or the root element's namespace. */
    private const val SNIFF_BYTES = 1024

    fun of(path: String, content: ByteArray): String {
        val kind = MimeTypes.of(path)
        if (kind != "application/xhtml+xml" && kind != "text/html") return kind
        return if (isXhtml(content)) "application/xhtml+xml" else "text/html"
    }

    internal fun isXhtml(content: ByteArray): Boolean {
        val head = String(
            content, 0, minOf(SNIFF_BYTES, content.size), Charsets.ISO_8859_1,
        ).lowercase()
        if (head.trimStart().startsWith("<?xml")) return true
        // Only a namespace on the root element counts. An `xmlns` deeper in the
        // document — on an inline <svg>, say — is ordinary HTML5 and says
        // nothing about how the document as a whole should be parsed.
        val htmlAt = head.indexOf("<html")
        if (htmlAt < 0) return false
        val tagEnd = head.indexOf('>', htmlAt).takeIf { it > 0 } ?: return false
        return "xmlns" in head.substring(htmlAt, tagEnd)
    }
}

/** The few content types a book actually references. */
object MimeTypes {
    fun of(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "xhtml", "xht" -> "application/xhtml+xml"
        "css" -> "text/css"
        "js" -> "application/javascript"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "svg" -> "image/svg+xml"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "pdf" -> "application/pdf"
        "epub" -> "application/epub+zip"
        "cbz" -> "application/vnd.comicbook+zip"
        "cbr" -> "application/vnd.comicbook-rar"
        "mobi", "azw", "azw3", "prc" -> "application/x-mobipocket-ebook"
        "xml", "opf", "ncx" -> "application/xml"
        else -> "application/octet-stream"
    }
}
