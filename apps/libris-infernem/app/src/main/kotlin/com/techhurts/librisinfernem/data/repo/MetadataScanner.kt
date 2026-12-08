package com.techhurts.librisinfernem.data.repo

import android.graphics.BitmapFactory
import android.util.Log
import androidx.palette.graphics.Palette
import com.techhurts.librisinfernem.data.db.BookEntity
import com.techhurts.librisinfernem.data.format.TocEntry
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.LibrisDatabase
import com.techhurts.librisinfernem.data.db.MetaState
import com.techhurts.librisinfernem.data.drive.DriveClient
import com.techhurts.librisinfernem.data.io.DriveRangeReader
import com.techhurts.librisinfernem.data.io.LocalFileRangeReader
import com.techhurts.librisinfernem.data.format.BookProbe
import com.techhurts.librisinfernem.data.io.RangeReader
import com.techhurts.librisinfernem.data.meta.MetadataCandidate
import com.techhurts.librisinfernem.data.meta.MetadataClient
import com.techhurts.librisinfernem.data.meta.OnlineMetadata
import com.techhurts.librisinfernem.data.prefs.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class ScanProgress(
    val running: Boolean = false,
    val current: String? = null,
    val remaining: Int = 0,
    val done: Long = 0,
    val failed: Long = 0,
    val bytesRead: Long = 0,
)

/**
 * Fills in book metadata in the background, a little at a time.
 *
 * The library is usable the moment a folder is listed, so this never blocks the
 * UI: it works through the unscanned books slowly, and jumps the queue for any
 * book the user is actually looking at. Every read goes through the Drive
 * throttle, and each book costs roughly a quarter-megabyte — the cover art
 * being most of it — rather than the hundreds of megabytes the file occupies.
 */
class MetadataScanner(
    private val db: LibrisDatabase,
    private val drive: DriveClient,
    private val online: MetadataClient,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val priority = LinkedHashSet<String>()
    private val failures = mutableMapOf<String, Int>()

    private val _progress = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = _progress

    @Volatile
    var settings: Settings = Settings()

    private var worker: Job? = null

    fun start() {
        if (worker?.isActive == true) return
        worker = scope.launch { loop() }
    }

    fun stop() {
        worker?.cancel()
        worker = null
        _progress.value = _progress.value.copy(running = false)
    }

    /** Called as rows scroll into view, so what you're looking at fills in first. */
    fun requestPriority(bookKey: String) {
        scope.launch {
            lock.withLock {
                if (failures.getOrDefault(bookKey, 0) < MAX_FAILURES) priority.add(bookKey)
            }
            start()
        }
    }

    private suspend fun loop() {
        while (scope.isActive) {
            val key = nextKey()
            if (key == null) {
                _progress.value = _progress.value.copy(running = false, current = null)
                delay(IDLE_DELAY_MS)
                continue
            }

            _progress.value = _progress.value.copy(running = true, current = key)
            val ok = runCatching { scanBook(key) }.getOrElse {
                Log.w(TAG, "scan failed for $key", it)
                false
            }

            lock.withLock {
                if (!ok) failures[key] = (failures[key] ?: 0) + 1
            }
            _progress.value = _progress.value.let {
                if (ok) it.copy(done = it.done + 1) else it.copy(failed = it.failed + 1)
            }

            // A gentle extra pause between books; the throttle already spaces
            // individual requests, this keeps a full-library scan unhurried.
            if (!settings.metadataScanEnabled) delay(IDLE_DELAY_MS)
        }
    }

    private suspend fun nextKey(): String? {
        lock.withLock {
            // Newest request first. Scrubbing the index rail past twenty
            // letters enqueues hundreds of keys; FIFO would serve the place
            // the user actually stopped last of all. Helps ordinary scrolling
            // for the same reason.
            priority.lastOrNull()?.let { priority.remove(it); return it }
        }
        if (!settings.metadataScanEnabled) return null

        val pending = db.books().byState(MetaState.LISTING_ONLY, 1)
        val key = pending.firstOrNull()?.bookKey ?: return null
        return if ((failures[key] ?: 0) >= MAX_FAILURES) {
            // Stop retrying a book that keeps failing, but leave it visible.
            db.books().get(key)?.let { db.books().upsert(it.copy(metadataState = MetaState.FAILED)) }
            null
        } else key
    }

    /** Reads the embedded metadata, then layers online detail on top. */
    suspend fun scanBook(bookKey: String): Boolean {
        val book = db.books().get(bookKey) ?: return false
        if (book.metadataState >= MetaState.EMBEDDED) {
            if (settings.fetchOnlineMetadata && book.metadataState < MetaState.ENRICHED) {
                enrich(bookKey)
            }
            return true
        }

        val reader = readerFor(bookKey) ?: return false
        val fileName = db.files().forBook(bookKey).firstOrNull()?.name.orEmpty()
        val meta = BookProbe.probe(reader, fileName)
        _progress.value = _progress.value.copy(
            bytesRead = _progress.value.bytesRead + meta.bytesRead,
        )

        val coverInfo = meta.cover?.let { saveCover(bookKey, it) }
        val asin = book.asin ?: BookIdentity.extractAsin(book.title)
        val isbn = meta.isbn ?: book.isbn

        db.books().upsert(
            book.copy(
                title = meta.title?.takeIf { it.isNotBlank() } ?: book.title,
                author = meta.author ?: book.author,
                publisher = meta.publisher ?: book.publisher,
                description = meta.description ?: book.description,
                genres = meta.subjects.joinToString(", ").ifBlank { null } ?: book.genres,
                releaseDate = meta.releaseDate ?: book.releaseDate,
                pageCount = meta.pageCount.takeIf { it > 0 } ?: book.pageCount,
                format = meta.format.name,
                drmProtected = meta.drmProtected,
                tocJson = meta.toc.takeIf { it.isNotEmpty() }
                    ?.let { json.encodeToString(it) } ?: book.tocJson,
                coverPath = coverInfo?.first ?: book.coverPath,
                coverColor = coverInfo?.second ?: book.coverColor,
                asin = asin,
                isbn = isbn,
                metadataState = MetaState.EMBEDDED,
            )
        )

        if (settings.fetchOnlineMetadata) enrich(bookKey)
        return true
    }

    /**
     * Online data fills gaps rather than overwriting: the file's own tags
     * describe the file, and are trusted over a database match.
     */
    private suspend fun enrich(bookKey: String) {
        val book = db.books().get(bookKey) ?: return
        val meta = online.lookup(book.asin, book.isbn)
            // Most ebook filenames carry no identifier at all, so an
            // identifier-only lookup would leave a whole shelf unenriched.
            // Searching by what the filename did say is the fallback — but only
            // a result that really is the same book is accepted.
            ?: bestSearchMatch(book)
            ?: run {
                db.books().upsert(book.copy(metadataState = MetaState.ENRICHED))
                return
            }

        var coverPath = book.coverPath
        var coverColor = book.coverColor
        if (coverPath == null && meta.coverUrl != null) {
            online.fetchImage(meta.coverUrl)?.let { bytes ->
                saveCover(bookKey, bytes)?.let { coverPath = it.first; coverColor = it.second }
            }
        }

        val toc = book.tocJson

        db.books().upsert(
            book.copy(
                title = book.title.takeIf { it.isNotBlank() && book.metadataState >= MetaState.EMBEDDED }
                    ?: meta.title ?: book.title,
                author = book.author ?: meta.authors.firstOrNull(),
                series = book.series ?: meta.series,
                seriesIndex = book.seriesIndex ?: meta.seriesPosition,
                description = book.description ?: meta.description,
                publisher = book.publisher ?: meta.publisher,
                releaseDate = book.releaseDate ?: meta.releaseDate,
                genres = book.genres ?: meta.genres.joinToString(", ").ifBlank { null },
                isbn = book.isbn ?: meta.isbn,
                tocJson = toc,
                coverPath = coverPath,
                coverColor = coverColor,
                metadataState = MetaState.ENRICHED,
            )
        )
    }

    /**
     * Applies a match the user picked by hand.
     *
     * Unlike the automatic pass, this overwrites rather than fills gaps —
     * including title and author. The point of correcting a match is that what
     * is on screen is wrong, so deferring to the file's own tags here would
     * defeat the exercise. Chapters read from the file are kept, since those
     * describe this recording and a database can't improve on them.
     */
    suspend fun applyMatch(bookKey: String, candidate: MetadataCandidate): Boolean {
        val book = db.books().get(bookKey) ?: return false
        val meta = online.resolve(candidate) ?: return false

        var coverPath = book.coverPath
        var coverColor = book.coverColor
        meta.coverUrl?.let { url ->
            online.fetchImage(url)?.let { bytes ->
                saveCover(bookKey, bytes)?.let { coverPath = it.first; coverColor = it.second }
            }
        }

        db.books().upsert(
            book.copy(
                title = meta.title?.takeIf { it.isNotBlank() } ?: book.title,
                author = meta.authors.firstOrNull() ?: book.author,
                series = meta.series,
                seriesIndex = meta.seriesPosition,
                description = meta.description ?: book.description,
                publisher = meta.publisher,
                releaseDate = meta.releaseDate,
                genres = meta.genres.joinToString(", ").ifBlank { null },
                asin = meta.asin ?: candidate.asin,
                isbn = meta.isbn ?: candidate.isbn,
                tocJson = book.tocJson,
                coverPath = coverPath,
                coverColor = coverColor,
                metadataState = MetaState.ENRICHED,
            )
        )
        return true
    }

    suspend fun search(query: String): List<MetadataCandidate> = online.search(query)

    /**
     * Finds a book by what its filename said, when it carried no identifier.
     *
     * Deliberately conservative. A search always returns *something*, and
     * accepting the first result would quietly relabel books with the wrong
     * cover, author and description — far worse than leaving them as they are.
     * So a candidate is only used when its title genuinely matches, and when
     * the filename offered an author, that has to agree too.
     */
    private suspend fun bestSearchMatch(book: BookEntity): OnlineMetadata? {
        val query = listOfNotNull(book.title, book.author).joinToString(" ").trim()
        if (query.length < MIN_SEARCH_QUERY) return null

        val candidates = runCatching { online.search(query, limit = 5) }.getOrNull().orEmpty()
        val match = candidates.firstOrNull { candidate ->
            val titlesAgree = titleSimilarity(book.title, candidate.title) >= TITLE_MATCH_THRESHOLD
            val authorsAgree = book.author == null || candidate.authors.any { author ->
                titleSimilarity(book.author, author) >= AUTHOR_MATCH_THRESHOLD
            }
            titlesAgree && authorsAgree
        } ?: return null

        return online.resolve(match)
    }

    /**
     * How much two titles overlap, 0-1, by significant word.
     *
     * Word overlap rather than edit distance: "Ancillary Justice" and
     * "Ancillary Justice: Imperial Radch Book 1" are the same book and are
     * nowhere near each other character by character.
     */


    private suspend fun readerFor(bookKey: String): RangeReader? {
        val files = db.files().forBook(bookKey)
        // A downloaded copy costs nothing to read, so always prefer it.
        files.firstOrNull { it.downloadState == DownloadState.DONE && it.localPath != null }
            ?.let { f ->
                val file = File(f.localPath!!)
                if (file.exists()) return LocalFileRangeReader(file)
            }
        val remote = files.firstOrNull() ?: return null
        drive.rememberResourceKey(remote.fileId, remote.resourceKey)
        return DriveRangeReader(drive, remote.fileId, remote.sizeBytes)
    }

    /** Writes the artwork and pulls a dominant colour for the immersive view. */
    private fun saveCover(bookKey: String, bytes: ByteArray): Pair<String, Int?>? = try {
        val file = library.coverFile(bookKey)
        file.writeBytes(bytes)
        val colour = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                // Vibrant first: it is the colour a person would name if asked
                // what colour the cover is. The dark variants come last because
                // a dark cover reduces them to near-black, which makes a
                // useless accent — the UI normalises what it gets, but starting
                // from the liveliest swatch gives it something to work with.
                val p = Palette.from(bmp).clearFilters().generate()
                listOf(
                    p.getVibrantColor(0),
                    p.getLightVibrantColor(0),
                    p.getMutedColor(0),
                    p.getDarkVibrantColor(0),
                    p.getDominantColor(0),
                ).firstOrNull { it != 0 }
            }
        }.getOrNull()
        file.absolutePath to colour
    } catch (e: Exception) {
        Log.w(TAG, "could not save cover for $bookKey", e)
        null
    }

    fun tocOf(book: BookEntity): List<TocEntry> =
        book.tocJson?.let {
            runCatching { json.decodeFromString<List<TocEntry>>(it) }.getOrNull()
        } ?: emptyList()

    companion object {
        private const val TAG = "MetadataScanner"
        private const val IDLE_DELAY_MS = 1500L
        private const val MAX_FAILURES = 3

        /** Below this a query is too vague to trust any result from. */
        private const val MIN_SEARCH_QUERY = 6

        /**
         * How much of the shorter title has to match. Two thirds tolerates a
         * subtitle or a dropped article while still rejecting a different book
         * by the same author.
         */
        internal const val TITLE_MATCH_THRESHOLD = 0.67f

        /** Author names are short, so agreement has to be near-total. */
        internal const val AUTHOR_MATCH_THRESHOLD = 0.5f

        /**
         * How much two titles overlap, 0-1, by significant word.
         *
         * Word overlap rather than edit distance: "Ancillary Justice" and
         * "Ancillary Justice: Imperial Radch Book 1" are the same book and are
         * nowhere near each other character by character.
         */
        internal fun titleSimilarity(a: String?, b: String?): Float {
            val left = significantWords(a)
            val right = significantWords(b)
            if (left.isEmpty() || right.isEmpty()) return 0f
            val shared = left.count { it in right }
            // Measured against the shorter side, so a long subtitle on one of
            // them can't drag an otherwise perfect match below the threshold.
            return shared.toFloat() / minOf(left.size, right.size)
        }

        private fun significantWords(text: String?): Set<String> =
            text.orEmpty().lowercase(java.util.Locale.ROOT)
                .replace(Regex("[^a-z0-9 ]"), " ")
                .split(' ')
                .filter { it.length > 2 && it !in STOP_WORDS }
                .toSet()

        private val STOP_WORDS = setOf("the", "and", "for", "with", "from", "book", "novel")
    }
}
