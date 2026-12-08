package com.techhurts.librisinfernem.data.repo

import java.security.MessageDigest
import java.util.Locale

/**
 * Decides when two files are "the same book".
 *
 * This is what makes a position recorded against one Drive link resume
 * correctly from a different link, or from a local copy. Drive hands us an
 * md5 for every file, so identical uploads collapse to one key for free. When
 * there is no md5 — the HTML fallback doesn't provide one — we fall back to a
 * fingerprint over the content-derived facts we do have, in decreasing order of
 * trustworthiness.
 */
object BookIdentity {

    /** Exact: the same bytes anywhere in the world produce this key. */
    fun fromMd5(md5: String): String = "md5:${md5.lowercase(Locale.ROOT)}"

    /**
     * Best-effort: derived from the embedded tags plus a length, which survive
     * re-uploads and renames but not re-conversion.
     *
     * @param lengthHint any monotonic measure of how long the book is — pages
     *   for a fixed format, an estimate from character count otherwise. Its
     *   unit is deliberately unspecified, because the audiobook original used
     *   milliseconds here and the bucketing below is what makes both work.
     */
    fun fromMetadata(title: String?, author: String?, lengthHint: Long): String? {
        val t = normalise(title) ?: return null
        val a = normalise(author).orEmpty()
        return "meta:" + sha1("$t|$a|${bucket(lengthHint)}")
    }

    /**
     * Rounds a length into a tolerance band, so trivial differences don't split
     * one book into two.
     *
     * Proportional rather than absolute on purpose: the same rule has to cover a
     * 58-million-millisecond audiobook and a 432-page novel, and any fixed
     * bucket that suits one is absurd for the other.
     *
     * The width comes from the *magnitude* of the value rather than the value
     * itself — dividing by a hundredth of each input separately would give two
     * different lengths two different rulers, and land them both on the same
     * bucket number, which is the opposite of what this is for.
     */
    internal fun bucket(lengthHint: Long): Long {
        if (lengthHint <= 0) return 0
        var width = 1L
        while (width * 100 <= lengthHint) width *= 10
        return lengthHint / width
    }

    /** Last resort, when nothing but the file itself is known. */
    fun fromFile(name: String, sizeBytes: Long): String =
        "file:" + sha1("${normaliseFilename(name)}|$sizeBytes")

    /**
     * Picks the strongest key available. Order matters: a weaker key must never
     * win over a stronger one, or two copies of a book would stop sharing
     * progress.
     */
    fun best(
        md5: String?,
        title: String?,
        author: String?,
        lengthHint: Long,
        name: String,
        sizeBytes: Long,
    ): String = md5?.takeIf { it.isNotBlank() }?.let { fromMd5(it) }
        ?: fromMetadata(title, author, lengthHint)
        ?: fromFile(name, sizeBytes)

    // ---- filename mining ---------------------------------------------------

    private val ASIN = Regex("""(?<![A-Za-z0-9])(B0[A-Z0-9]{8})(?![A-Za-z0-9])""")
    private val ISBN13 = Regex("""(?<!\d)(97[89]\d{10})(?!\d)""")
    private val ISBN10 = Regex("""(?<![A-Za-z0-9])(\d{9}[\dXx])(?![A-Za-z0-9])""")

    /** Audible ASINs are what these filenames actually carry. */
    fun extractAsin(name: String): String? = ASIN.find(name)?.groupValues?.get(1)

    fun extractIsbn(name: String): String? =
        ISBN13.find(name)?.groupValues?.get(1) ?: ISBN10.find(name)?.groupValues?.get(1)

    /**
     * A readable title for the instant the library first appears, before any
     * bytes of the book have been read. Strips the extension and the trailing
     * identifier, then un-snake-cases what's left.
     */
    fun titleFromFilename(name: String): String {
        var s = name.substringBeforeLast('.', name)
        extractAsin(s)?.let { s = s.replace(it, "") }
        extractIsbn(s)?.let { s = s.replace(it, "") }
        s = s.replace('_', ' ').replace('.', ' ')
        return s.replace(Regex("""\s+"""), " ").trim(' ', '-', '–').ifBlank { name }
    }

    // ---- helpers -----------------------------------------------------------

    private fun normalise(s: String?): String? {
        if (s.isNullOrBlank()) return null
        val cleaned = s.lowercase(Locale.ROOT)
            .replace(Regex("""\b(unabridged|abridged|audiobook|a novel)\b"""), "")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
        return cleaned.ifBlank { null }
    }

    private fun normaliseFilename(name: String): String =
        name.substringBeforeLast('.', name).lowercase(Locale.ROOT)
            .replace(Regex("""[^a-z0-9]+"""), "")

    private fun sha1(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
