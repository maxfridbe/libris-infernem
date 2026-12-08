package com.techhurts.librisinfernem.data.book

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Whole books, kept on disk so they open at the speed of a file rather than a
 * network.
 *
 * The reader originally streamed: every image, stylesheet and chapter a book
 * referenced became a ranged request to Drive, dispatched through the throttle
 * and waited on from the WebView's own thread. That is correct and it is very
 * nearly unusable — a chapter with twenty images is twenty round trips before
 * anything appears. Reading a book is not the same problem as *scanning* one:
 * the scanner still reads a few kilobytes of four hundred books, and that is
 * where ranged reads earn their keep. Opening one book means wanting all of it.
 *
 * So a book is fetched once, in a single sequential request, and everything
 * afterwards is local. The cost is a wait before the first page instead of a
 * stutter on every page, and a wait can at least show progress.
 *
 * This is not the downloads folder. Downloads are the user's — named, in a
 * folder they chose, kept until deleted. The cache is the app's: private,
 * capped, and cleared behind their back when it gets old or large. A book that
 * has been properly downloaded is never cached, because the download already is
 * the local copy.
 */
class BookCache(private val context: Context) {

    /**
     * How long an untouched book survives.
     *
     * Long enough that going back to something a few weeks later still opens
     * instantly, short enough that a shelf browsed once doesn't sit on the
     * device for ever.
     */
    val maxAgeMs: Long = TimeUnit.DAYS.toMillis(30)

    /** The ceiling, above which the least recently read books are dropped. */
    val maxBytes: Long = 2L * 1024 * 1024 * 1024

    private val directory: File
        get() = File(context.cacheDir, "books").apply { mkdirs() }

    /**
     * Where a book's cached copy lives.
     *
     * Keyed by book rather than by filename: two links to the same book share a
     * key, so the second one opens instantly having never been fetched.
     */
    fun fileFor(bookKey: String, name: String): File =
        File(directory, safeName(bookKey) + "." + extensionOf(name))

    /** An existing, non-empty cached copy, or null. */
    fun existing(bookKey: String, name: String): File? =
        fileFor(bookKey, name).takeIf { it.isFile && it.length() > 0 }

    /**
     * Marks a book as read now, so eviction sees it as recent.
     *
     * Last-modified is the only timestamp a file reliably has, so it doubles as
     * the last-read time. That means touching it on open, which is a write —
     * but one write per book opened is nothing against what it saves.
     */
    fun touch(file: File) {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
    }

    suspend fun usedBytes(): Long = withContext(Dispatchers.IO) {
        directory.listFiles()?.sumOf { it.length() } ?: 0L
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        directory.listFiles()?.size ?: 0
    }

    suspend fun clear(): Long = withContext(Dispatchers.IO) {
        val files = directory.listFiles().orEmpty()
        val freed = files.sumOf { it.length() }
        files.forEach { it.delete() }
        freed
    }

    suspend fun remove(bookKey: String, name: String): Boolean = withContext(Dispatchers.IO) {
        fileFor(bookKey, name).delete()
    }

    /**
     * Drops what is too old, then what is too much.
     *
     * Age first and size second on purpose: a book untouched for a month is
     * gone regardless of how much room there is, and only then does the cap
     * decide anything. Reversing them would keep stale books alive purely
     * because the cache happened to be small.
     */
    suspend fun evict(now: Long = System.currentTimeMillis()): Eviction = withContext(Dispatchers.IO) {
        val files = directory.listFiles()?.toMutableList() ?: return@withContext Eviction()
        var expired = 0
        var freed = 0L

        files.toList().forEach { file ->
            if (now - file.lastModified() > maxAgeMs) {
                freed += file.length()
                if (file.delete()) expired++
                files.remove(file)
            }
        }

        var total = files.sumOf { it.length() }
        var evicted = 0
        // Oldest first, which with the touch-on-open above means least
        // recently read first.
        files.sortBy { it.lastModified() }
        for (file in files) {
            if (total <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                total -= size
                freed += size
                evicted++
            }
        }

        Eviction(expiredFiles = expired, evictedFiles = evicted, freedBytes = freed)
    }

    data class Eviction(
        val expiredFiles: Int = 0,
        val evictedFiles: Int = 0,
        val freedBytes: Long = 0,
    ) {
        val isEmpty: Boolean get() = expiredFiles == 0 && evictedFiles == 0
    }

    internal companion object {
        /**
         * The extension is kept because format sniffing falls back to it, and
         * because a stray file in a cache directory is easier to recognise for
         * what it is.
         */
        fun extensionOf(name: String): String =
            name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }
                .take(8).ifBlank { "book" }

        /** A book key contains a colon and may contain anything else. */
        fun safeName(bookKey: String): String =
            bookKey.map { if (it.isLetterOrDigit() || it == '-') it else '_' }
                .joinToString("")
                .take(120)
    }
}
