package com.techhurts.librisinfernem.data.repo

import android.content.Context
import android.util.Log
import com.techhurts.librisinfernem.data.db.BookEntity
import com.techhurts.librisinfernem.data.db.BookFileEntity
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.LibrisDatabase
import com.techhurts.librisinfernem.data.db.SourceEntity
import com.techhurts.librisinfernem.data.db.SourceKind
import com.techhurts.librisinfernem.data.drive.DriveClient
import com.techhurts.librisinfernem.data.drive.DriveFile
import com.techhurts.librisinfernem.data.format.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class SyncResult(
    val sourceId: String,
    val filesSeen: Int,
    val booksAdded: Int,
    val truncated: Boolean,
    val error: String? = null,
)

/**
 * Owns the library: which sources exist, which files they contain, and which
 * logical books those files add up to.
 *
 * Syncing deliberately stops at the listing — names, sizes and md5s only. That
 * is one request per folder, so 400 books appear in about a second; the
 * expensive per-book metadata reads are left to [MetadataScanner] to do lazily.
 */
class LibraryRepository(
    private val context: Context,
    private val db: LibrisDatabase,
    private val drive: DriveClient,
) {
    private val _syncing = MutableStateFlow<Set<String>>(emptySet())
    val syncing: StateFlow<Set<String>> = _syncing

    val sources: Flow<List<SourceEntity>> = db.sources().observeAll()
    val library = db.books().observeLibrary()

    val coverDir: File by lazy {
        File(context.filesDir, "covers").apply { mkdirs() }
    }

    fun coverFile(bookKey: String): File =
        File(coverDir, bookKey.replace(Regex("[^A-Za-z0-9]"), "_") + ".img")

    // ---- sources -----------------------------------------------------------

    /** Accepts one link or a whole pasted block of them. */
    /**
     * Pulls folder links out of pasted text, keeping each link whole.
     *
     * Returning the *link* rather than just the id matters: a legacy folder's
     * resource key lives in the query string, and rebuilding a tidy URL from
     * the id alone silently drops it — which turns a readable folder into one
     * that lists zero files with no error to explain why.
     */
    fun parseLinks(text: String): List<DriveLink> =
        text.split('\n', ',', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { link ->
                drive.parseFolderId(link)?.let { DriveLink(id = it, url = link) }
            }
            .distinctBy { it.id }

    suspend fun addDriveSource(url: String, label: String? = null): String? {
        val folderId = drive.parseFolderId(url) ?: return null
        drive.rememberResourceKey(folderId, drive.parseResourceKey(url))
        val existing = db.sources().get(folderId)
        if (existing == null) {
            db.sources().upsert(
                SourceEntity(
                    id = folderId,
                    kind = SourceKind.DRIVE,
                    url = url.trim(),
                    label = label?.takeIf { it.isNotBlank() } ?: "Drive folder",
                )
            )
        }
        return folderId
    }

    suspend fun removeSource(sourceId: String) {
        db.files().deleteSource(sourceId)
        db.sources().delete(sourceId)
        db.books().pruneOrphans()
    }

    suspend fun renameSource(sourceId: String, label: String) {
        db.sources().get(sourceId)?.let { db.sources().upsert(it.copy(label = label)) }
    }

    // ---- sync --------------------------------------------------------------

    suspend fun syncAll(): List<SyncResult> =
        db.sources().all().filter { it.kind == SourceKind.DRIVE }.map { sync(it.id) }

    suspend fun sync(sourceId: String): SyncResult = withContext(Dispatchers.IO) {
        val source = db.sources().get(sourceId)
            ?: return@withContext SyncResult(sourceId, 0, 0, false, "unknown source")

        // Legacy folders shared before 2021 need the resource key from their
        // link; without it Drive answers with an empty listing rather than an
        // error, which is indistinguishable from an empty folder.
        drive.rememberResourceKey(sourceId, drive.parseResourceKey(source.url))

        _syncing.value = _syncing.value + sourceId
        try {
            // Bounded so a wedged request surfaces as an error the user can see
            // and retry, rather than a spinner that never stops.
            val listing = kotlinx.coroutines.withTimeout(SYNC_TIMEOUT_MS) {
                drive.listFolder(sourceId)
            }
            val books = listing.files.filter { it.isReadableBook() }
            val added = ingest(source, books)

            db.sources().markSynced(
                id = sourceId,
                at = System.currentTimeMillis(),
                count = books.size,
                truncated = listing.truncated,
                error = null,
            )
            SyncResult(sourceId, books.size, added, listing.truncated)
        } catch (e: Exception) {
            Log.w(TAG, "sync failed for $sourceId", e)
            db.sources().markSynced(
                sourceId, System.currentTimeMillis(), 0, false, e.message ?: e::class.simpleName,
            )
            SyncResult(sourceId, 0, 0, false, e.message)
        } finally {
            _syncing.value = _syncing.value - sourceId
        }
    }

    /**
     * Turns a folder listing into books and files.
     *
     * Files sharing an md5 collapse onto one book — which happens inside a
     * single folder more often than you'd guess, when the same book has been
     * uploaded twice under different names.
     */
    private suspend fun ingest(source: SourceEntity, files: List<DriveFile>): Int {
        var added = 0
        val fileRows = mutableListOf<BookFileEntity>()

        // Parsed as a folder rather than one name at a time: `Title - Author`
        // and `Author - Title` are indistinguishable in isolation, and the
        // fragment that recurs across the listing is what settles it.
        val parsedNames = FilenameParser.parseAll(files.map { it.name })

        files.forEachIndexed { index, f ->
            val parsed = parsedNames[index]
            val key = BookIdentity.best(
                md5 = f.md5,
                title = null,
                author = null,
                lengthHint = 0,
                name = f.name,
                sizeBytes = f.sizeBytes,
            )

            if (db.books().get(key) == null) {
                // Placeholder row so the book is visible immediately; the real
                // title/cover/chapters arrive when the scanner gets to it.
                db.books().upsert(
                    BookEntity(
                        bookKey = key,
                        title = parsed.title,
                        // Only stated when the name really said so. A guessed
                        // author would file the book under the wrong letter in
                        // the A-Z index, which is worse than leaving it blank
                        // until the file itself is read.
                        author = parsed.author
                            ?.takeIf { parsed.confidence == ParsedFilename.Confidence.HIGH },
                        series = parsed.series,
                        seriesIndex = parsed.seriesIndex,
                        releaseDate = parsed.year,
                        format = BookFormat.fromExtension(f.name).name,
                        asin = parsed.asin,
                        isbn = parsed.isbn,
                    )
                )
                added++
            }

            fileRows += BookFileEntity(
                sourceId = source.id,
                fileId = f.id,
                bookKey = key,
                name = f.name,
                sizeBytes = f.sizeBytes,
                md5 = f.md5,
                mimeType = f.mimeType,
                resourceKey = f.resourceKey,
            )
        }

        // Preserve download state for files we already had.
        val existing = db.files().forSource(source.id).associateBy { it.fileId }
        val merged = fileRows.map { row ->
            existing[row.fileId]?.let {
                row.copy(
                    localPath = it.localPath,
                    downloadState = it.downloadState,
                    downloadedBytes = it.downloadedBytes,
                )
            } ?: row
        }

        db.files().upsertAll(merged)
        db.files().deleteMissing(source.id, merged.map { it.fileId })
        db.books().pruneOrphans()
        return added
    }

    // ---- playback sources --------------------------------------------------

    /**
     * Where to actually read a book's audio from, preferring a complete local
     * copy over the network.
     */
    suspend fun playbackSource(bookKey: String): PlaybackSource? {
        val files = db.files().forBook(bookKey)
        if (files.isEmpty()) return null

        files.firstOrNull { it.downloadState == DownloadState.DONE && it.localPath != null }
            ?.let { f ->
                val file = File(f.localPath!!)
                if (file.exists() && file.length() > 0) {
                    return PlaybackSource.Local(file, f.sourceId, f.fileId)
                }
                // The user deleted it out from under us; fall back to streaming
                // and record that the local copy is gone.
                db.files().setDownloaded(f.sourceId, f.fileId, DownloadState.MISSING, null, 0)
            }

        val remote = files.firstOrNull { it.sizeBytes > 0 } ?: files.first()
        return PlaybackSource.Remote(
            url = drive.downloadUrl(remote.fileId),
            sourceId = remote.sourceId,
            fileId = remote.fileId,
            sizeBytes = remote.sizeBytes,
        )
    }

    suspend fun filesFor(bookKey: String) = db.files().forBook(bookKey)

    suspend fun book(bookKey: String) = db.books().get(bookKey)

    fun observeBook(bookKey: String) = db.books().observe(bookKey)

    fun observeFiles(bookKey: String) = db.files().observeForBook(bookKey)

    companion object {
        private const val TAG = "LibraryRepository"
        private const val SYNC_TIMEOUT_MS = 120_000L


        /**
         * Whether a listed file is something the reader can open.
         *
         * Extension first, because it is free and right nearly always; the MIME
         * type Drive reports is the fallback, and it is often just
         * `application/octet-stream` for anything it doesn't recognise.
         */
        fun DriveFile.isReadableBook(): Boolean {
            if (BookFormat.fromExtension(name) != BookFormat.UNKNOWN) return true
            return when (mimeType) {
                "application/pdf",
                "application/epub+zip",
                "application/x-mobipocket-ebook",
                "application/vnd.comicbook+zip",
                "application/vnd.comicbook-rar",
                -> true

                else -> mimeType?.startsWith("text/html") == true
            }
        }
    }
}

sealed interface PlaybackSource {
    val sourceId: String
    val fileId: String

    data class Local(
        val file: File,
        override val sourceId: String,
        override val fileId: String,
    ) : PlaybackSource

    data class Remote(
        val url: String,
        override val sourceId: String,
        override val fileId: String,
        val sizeBytes: Long,
    ) : PlaybackSource
}

/** A folder link, kept whole so its resource key survives. */
data class DriveLink(val id: String, val url: String)
