package com.techhurts.librisinfernem.data.format

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * Reads an EPUB's metadata, spine and cover through ranged reads.
 *
 * An EPUB is a ZIP holding an OPF package document: `META-INF/container.xml`
 * says where the OPF is, the OPF carries Dublin Core metadata plus a manifest
 * and a reading order, and a nav document or NCX carries the contents. All of
 * it is a few kilobytes, so a book can be listed in a library without ever
 * downloading the prose.
 *
 * Deliberately hand-rolled rather than XML-parsed: the fields wanted here are
 * shallow and well-known, EPUBs in the wild are frequently malformed enough to
 * make a strict parser throw, and a regex that misses simply yields a null
 * field instead of failing the whole scan.
 */
object EpubReader {

    private const val CONTAINER = "META-INF/container.xml"

    /** Roughly a paperback page, for turning a character count into pages. */
    private const val CHARS_PER_PAGE = 1800

    suspend fun read(reader: RangeReader, includeCover: Boolean = true): BookMetadata {
        val zip = ZipArchive.open(reader)
        var bytes = zip.bytesRead

        val container = String(zip.read(CONTAINER), Charsets.UTF_8)
        bytes += container.length
        val opfPath = attribute(container, "rootfile", "full-path")
            ?: throw IllegalStateException("epub has no rootfile")

        val opfBytes = zip.read(opfPath)
        bytes += opfBytes.size
        val opf = String(opfBytes, Charsets.UTF_8)
        val base = opfPath.substringBeforeLast('/', "")

        val manifest = manifestOf(opf)
        val spine = spineOf(opf, manifest)

        var cover: ByteArray? = null
        var coverMime: String? = null
        if (includeCover) {
            coverHref(opf, manifest, zip, base)?.let { href ->
                runCatching { zip.read(href) }.getOrNull()?.let {
                    cover = it
                    bytes += it.size
                    coverMime = mimeOf(href)
                }
            }
        }

        val toc = tableOfContents(zip, opf, manifest, base, spine)

        return BookMetadata(
            format = BookFormat.EPUB,
            title = dublinCore(opf, "title"),
            author = dublinCore(opf, "creator"),
            publisher = dublinCore(opf, "publisher"),
            description = dublinCore(opf, "description")?.stripTags(),
            language = dublinCore(opf, "language"),
            releaseDate = dublinCore(opf, "date")?.take(10),
            isbn = identifiers(opf).firstOrNull { it.isIsbn() }?.digitsAndX(),
            series = meta(opf, "calibre:series") ?: meta(opf, "belongs-to-collection"),
            seriesIndex = meta(opf, "calibre:series_index") ?: meta(opf, "group-position"),
            subjects = allDublinCore(opf, "subject"),
            // Real page count needs the whole text; the spine length is a
            // stand-in that at least orders books sensibly by size.
            pageCount = estimatePages(spine, zip),
            toc = toc,
            cover = cover,
            coverMime = coverMime,
            bytesRead = bytes,
        )
    }

    /** Spine hrefs in reading order — what the reader pages through. */
    suspend fun spine(reader: RangeReader): List<String> {
        val zip = ZipArchive.open(reader)
        val container = String(zip.read(CONTAINER), Charsets.UTF_8)
        val opfPath = attribute(container, "rootfile", "full-path") ?: return emptyList()
        val opf = String(zip.read(opfPath), Charsets.UTF_8)
        return spineOf(opf, manifestOf(opf)).map { resolve(opfPath.substringBeforeLast('/', ""), it) }
    }

    // ---- OPF pieces --------------------------------------------------------

    /** manifest id -> href, unresolved. */
    internal fun manifestOf(opf: String): Map<String, ManifestItem> =
        ITEM.findAll(opf).mapNotNull { m ->
            val tag = m.value
            val id = attr(tag, "id") ?: return@mapNotNull null
            val href = attr(tag, "href") ?: return@mapNotNull null
            id to ManifestItem(id, href, attr(tag, "media-type"), attr(tag, "properties"))
        }.toMap()

    internal fun spineOf(opf: String, manifest: Map<String, ManifestItem>): List<String> =
        ITEMREF.findAll(opf).mapNotNull { attr(it.value, "idref") }
            .mapNotNull { manifest[it]?.href }
            .toList()

    data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String?,
        val properties: String?,
    )

    /**
     * Finds the cover, which EPUB specifies two different ways depending on
     * version — and which plenty of files specify neither way.
     */
    internal fun coverHref(
        opf: String,
        manifest: Map<String, ManifestItem>,
        zip: ZipArchive,
        base: String,
    ): String? {
        // EPUB 3: an item flagged properties="cover-image".
        manifest.values.firstOrNull { it.properties?.contains("cover-image") == true }
            ?.let { return resolveIfPresent(base, it.href, zip) }

        // EPUB 2: <meta name="cover" content="<manifest id>">.
        META.findAll(opf).forEach { m ->
            val tag = m.value
            if (attr(tag, "name") == "cover") {
                val id = attr(tag, "content")
                manifest[id]?.let { return resolveIfPresent(base, it.href, zip) }
            }
        }

        // Neither: fall back to an image that calls itself a cover.
        val guess = manifest.values.firstOrNull {
            it.mediaType?.startsWith("image/") == true && it.href.contains("cover", ignoreCase = true)
        } ?: manifest.values.firstOrNull { it.mediaType?.startsWith("image/") == true }
        return guess?.let { resolveIfPresent(base, it.href, zip) }
    }

    private fun resolveIfPresent(base: String, href: String, zip: ZipArchive): String? {
        val full = resolve(base, href)
        return if (zip.contains(full)) full else href.takeIf { zip.contains(it) }
    }

    /** Hrefs in an OPF are relative to the OPF, not to the archive root. */
    internal fun resolve(base: String, href: String): String {
        val clean = href.substringBefore('#')
        if (base.isEmpty() || clean.startsWith('/')) return clean.trimStart('/')
        val parts = ArrayDeque(base.split('/').filter { it.isNotEmpty() })
        clean.split('/').forEach {
            when (it) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(it)
            }
        }
        return parts.joinToString("/")
    }

    // ---- contents ----------------------------------------------------------

    private suspend fun tableOfContents(
        zip: ZipArchive,
        opf: String,
        manifest: Map<String, ManifestItem>,
        base: String,
        spine: List<String>,
    ): List<TocEntry> {
        val navItem = manifest.values.firstOrNull { it.properties?.contains("nav") == true }
        val ncxItem = manifest.values.firstOrNull {
            it.mediaType == "application/x-dtbncx+xml" || it.href.endsWith(".ncx")
        }

        val doc = navItem ?: ncxItem ?: return emptyList()
        val path = resolve(base, doc.href)
        val text = runCatching { String(zip.read(path), Charsets.UTF_8) }.getOrNull()
            ?: return emptyList()

        val entries = if (doc === navItem) parseNav(text) else parseNcx(text)
        // A contents entry points at a document; the reader needs the spine
        // position it corresponds to.
        return entries.mapNotNull { (title, href) ->
            val target = resolve(base, href)
            val index = spine.indexOfFirst { resolve(base, it) == target }
            if (index < 0) null else TocEntry(title, BookLocator.reflowable(index, 0))
        }
    }

    internal fun parseNcx(ncx: String): List<Pair<String, String>> =
        NAVPOINT.findAll(ncx).mapNotNull { m ->
            val block = m.value
            val label = TEXT.find(block)?.groupValues?.get(1)?.stripTags()?.trim()
            val src = CONTENT_SRC.find(block)?.groupValues?.get(1)
            if (label.isNullOrBlank() || src.isNullOrBlank()) null else label to src
        }.toList()

    internal fun parseNav(nav: String): List<Pair<String, String>> {
        // The toc nav, not the landmarks or page list.
        val toc = NAV_TOC.find(nav)?.value ?: nav
        return ANCHOR.findAll(toc).mapNotNull { m ->
            val href = m.groupValues[1]
            val label = m.groupValues[2].stripTags().trim()
            if (label.isBlank()) null else label to href
        }.toList()
    }

    private suspend fun estimatePages(spine: List<String>, zip: ZipArchive): Int {
        // Uncompressed sizes are already in the directory, so this costs
        // nothing — no spine document is actually fetched.
        val chars = spine.sumOf { href ->
            zip.entries.values.firstOrNull { it.name.endsWith(href) }?.uncompressedSize ?: 0L
        }
        return if (chars <= 0) 0 else (chars / CHARS_PER_PAGE).toInt().coerceAtLeast(1)
    }

    // ---- tiny XML helpers --------------------------------------------------

    internal fun dublinCore(opf: String, tag: String): String? =
        Regex("""<dc:$tag\b[^>]*>(.*?)</dc:$tag>""", RegexOption.DOT_MATCHES_ALL)
            .find(opf)?.groupValues?.get(1)?.stripTags()?.trim()?.takeIf { it.isNotBlank() }

    internal fun allDublinCore(opf: String, tag: String): List<String> =
        Regex("""<dc:$tag\b[^>]*>(.*?)</dc:$tag>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(opf).map { it.groupValues[1].stripTags().trim() }
            .filter { it.isNotBlank() }.distinct().toList()

    internal fun identifiers(opf: String): List<String> = allDublinCore(opf, "identifier")

    internal fun meta(opf: String, name: String): String? =
        META.findAll(opf).firstOrNull { attr(it.value, "name") == name || attr(it.value, "property") == name }
            ?.let { attr(it.value, "content") ?: it.value.substringAfter('>', "").substringBefore('<') }
            ?.trim()?.takeIf { it.isNotBlank() }

    private fun attribute(xml: String, tag: String, attribute: String): String? =
        Regex("""<$tag\b[^>]*>""").findAll(xml)
            .mapNotNull { attr(it.value, attribute) }.firstOrNull()

    internal fun attr(tag: String, name: String): String? =
        Regex("""\b$name\s*=\s*["']([^"']*)["']""").find(tag)?.groupValues?.get(1)

    private fun String.stripTags(): String =
        replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
            .replace("&nbsp;", " ")

    private fun String.isIsbn(): Boolean {
        val d = digitsAndX()
        return contains("isbn", ignoreCase = true) || d.length == 13 || d.length == 10
    }

    private fun String.digitsAndX(): String = filter { it.isDigit() || it == 'X' || it == 'x' }

    private fun mimeOf(href: String): String = when (href.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    private val ITEM = Regex("""<item\b[^>]*/?>""")
    private val ITEMREF = Regex("""<itemref\b[^>]*/?>""")
    private val META = Regex("""<meta\b[^>]*/?>""")
    private val NAVPOINT = Regex("""<navPoint\b.*?</navPoint>""", RegexOption.DOT_MATCHES_ALL)
    private val TEXT = Regex("""<text>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL)
    private val CONTENT_SRC = Regex("""<content\b[^>]*\bsrc\s*=\s*["']([^"']*)["']""")
    private val NAV_TOC = Regex("""<nav\b[^>]*epub:type\s*=\s*["']toc["'].*?</nav>""", RegexOption.DOT_MATCHES_ALL)
    private val ANCHOR = Regex("""<a\b[^>]*href\s*=\s*["']([^"']*)["'][^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
}
