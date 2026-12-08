package com.techhurts.librisinfernem.data.backup

import com.techhurts.librisinfernem.ui.reader.PageLayout
import com.techhurts.librisinfernem.ui.reader.ReaderFont
import com.techhurts.librisinfernem.ui.reader.ReaderStyleMode
import com.techhurts.librisinfernem.ui.reader.ReaderTheme
import com.techhurts.librisinfernem.ui.reader.ReaderTypography
import com.techhurts.librisinfernem.ui.reader.TouchGuard
import com.techhurts.librisinfernem.data.db.BookEntity
import com.techhurts.librisinfernem.data.db.BookmarkEntity
import com.techhurts.librisinfernem.data.db.LibrisDatabase
import com.techhurts.librisinfernem.data.db.MetaState
import com.techhurts.librisinfernem.data.db.PositionHistoryEntity
import com.techhurts.librisinfernem.data.db.ProgressEntity
import com.techhurts.librisinfernem.data.db.SourceEntity
import com.techhurts.librisinfernem.data.db.SourceKind
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.data.prefs.SettingsStore
import com.techhurts.librisinfernem.ui.theme.AppTheme
import com.techhurts.librisinfernem.ui.theme.DarkMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64

@Serializable
data class BackupSource(
    val id: String,
    val kind: Int,
    val url: String,
    val label: String,
)

@Serializable
data class BackupPosition(
    val bookKey: String,
    /** Opaque; only the reader for this book's format interprets it. */
    val locator: String,
    val progress: Float,
    val pageCount: Int = 0,
    val updatedAt: Long,
    /** Carried so a restored position can be shown against a recognisable book. */
    val title: String? = null,
    val author: String? = null,
)

@Serializable
data class BackupHistory(
    val bookKey: String,
    val locator: String,
    val progress: Float,
    val chapterTitle: String? = null,
    val sourceLabel: String? = null,
    val deviceLabel: String? = null,
    val createdAt: Long,
)

@Serializable
data class BackupBookmark(
    val bookKey: String,
    val locator: String,
    val progress: Float = 0f,
    val note: String,
    val chapterTitle: String? = null,
    val createdAt: Long,
)

/**
 * Everything Libris Infernem worked out about a book: the tags read out of the file,
 * the chapter list, and whatever the online lookup added.
 *
 * This is the expensive part of the library to rebuild — each book costs a
 * few hundred kilobytes of ranged reads against Drive — so carrying it in the
 * backup means a restored device gets a fully-populated library as soon as its
 * folders are listed, without scanning anything again.
 */
@Serializable
data class BackupBook(
    val bookKey: String,
    val title: String,
    val author: String? = null,
    val series: String? = null,
    val seriesIndex: String? = null,
    val description: String? = null,
    val publisher: String? = null,
    val releaseDate: String? = null,
    val genres: String? = null,
    val asin: String? = null,
    val isbn: String? = null,
    val pageCount: Int = 0,
    val format: String = "UNKNOWN",
    val drmProtected: Boolean = false,
    /** Serialized List<TocEntry>, exactly as stored. */
    val tocJson: String? = null,
    val metadataState: Int = MetaState.LISTING_ONLY,
    val coverColor: Int? = null,
    /** Base64 artwork, present only when the export included covers. */
    val coverBase64: String? = null,
    val finished: Boolean = false,
)

@Serializable
data class BackupSettings(
    val theme: String,
    val darkMode: String,
    val libraryGrid: Boolean,
    val libraryIgnoreLeadingArticles: Boolean = true,
    val readerTheme: String = "LIGHT",
    val readerStyleMode: String = "ENHANCED",
    val fontScale: Float = 1f,
    val lineHeight: Float = 1.6f,
    val marginPercent: Int = 8,
    val justify: Boolean = false,
    val readerFont: String = "SERIF",
    val layout: String = "PAGED",
    val paragraphIndentEm: Float = 0f,
    val paragraphSpacingEm: Float = 0.8f,
    val hyphenate: Boolean = true,
    val guardMinDwellMs: Long = 60,
    val guardMaxHoldMs: Long = 400,
    val guardSlopDp: Float = 12f,
    val guardEdgeDeadZoneDp: Float = 24f,
    val allowTextSelection: Boolean = true,
    val keepScreenOnWhileReading: Boolean = true,
    val wifiOnlyDownloads: Boolean,
    val autoDeleteFinished: Boolean,
    val driveMinRequestIntervalMs: Long,
    val driveMaxConcurrent: Int,
    val metadataScanEnabled: Boolean,
    val fetchOnlineMetadata: Boolean,
    val askResumeOnOpen: Boolean,
)

@Serializable
data class LibrisBackup(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: Long,
    val device: String? = null,
    val settings: BackupSettings? = null,
    val sources: List<BackupSource> = emptyList(),
    /** Scanned metadata, so a restore doesn't have to re-read every file. */
    val books: List<BackupBook> = emptyList(),
    val positions: List<BackupPosition> = emptyList(),
    val history: List<BackupHistory> = emptyList(),
    val bookmarks: List<BackupBookmark> = emptyList(),
    val finishedBooks: List<String> = emptyList(),
) {
    companion object {
        const val FORMAT = "libris-backup"

        /** 2 added the `books` array; 1 files still import fine. */
        /**
         * 3: positions became locators. A version-2 file is an audiobook backup
         * whose millisecond positions mean nothing to a book reader, so its
         * positions are refused while its books and settings still import.
         */
        const val VERSION = 3
    }
}

data class ExportOptions(
    val includeBooks: Boolean = true,
    /**
     * Artwork roughly triples the file size (~45 KB a book before encoding),
     * so it is opt-in — without it a restored library keeps every title,
     * chapter and description, and only the pictures are missing.
     */
    val includeCovers: Boolean = false,
)

/** How an imported position should resolve against one already on the device. */
enum class MergeMode(val label: String, val description: String) {
    KEEP_NEWEST("Keep newest", "Whichever position was updated most recently wins"),
    KEEP_FURTHEST("Keep furthest", "Whichever position is deeper into the book wins"),
    PREFER_IMPORTED("Prefer imported", "The backup overwrites what's on this device"),
    PREFER_LOCAL("Prefer local", "Only add books this device has no position for"),
    REPLACE_ALL("Replace everything", "Wipe local positions first, then restore the backup"),
}

data class ImportOptions(
    val mergeMode: MergeMode = MergeMode.KEEP_NEWEST,
    val importSettings: Boolean = true,
    val importSources: Boolean = true,
    val importBooks: Boolean = true,
    val importPositions: Boolean = true,
    val importHistory: Boolean = true,
    val importBookmarks: Boolean = true,
)

data class ImportReport(
    val sourcesAdded: Int = 0,
    val booksRestored: Int = 0,
    val coversRestored: Int = 0,
    val positionsApplied: Int = 0,
    val positionsSkipped: Int = 0,
    val historyAdded: Int = 0,
    val bookmarksAdded: Int = 0,
    val settingsApplied: Boolean = false,
    val error: String? = null,
)

/**
 * Export and restore, as plain JSON.
 *
 * Positions are keyed by content hash, so a backup restored onto a device whose
 * library came from a completely different set of links still lands on the
 * right books — the same property that makes cross-link resume work.
 */
class BackupManager(
    private val db: LibrisDatabase,
    private val settingsStore: SettingsStore,
    /** Where cover art lives, so artwork can be exported and restored. */
    private val coverFileFor: (String) -> File,
) {
    private companion object {
        /** Skip absurd artwork rather than produce an unusable backup. */
        const val MAX_COVER_BYTES = 3L * 1024 * 1024
    }

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun export(
        device: String? = null,
        options: ExportOptions = ExportOptions(),
    ): String = withContext(Dispatchers.IO) {
        val settings = settingsStore.settings.first()
        val books = db.progress().all()
        val titles = books.associate { p ->
            p.bookKey to db.books().get(p.bookKey)
        }

        val backup = LibrisBackup(
            exportedAt = System.currentTimeMillis(),
            device = device,
            settings = settings.toBackup(),
            sources = db.sources().all().map {
                BackupSource(it.id, it.kind, it.url, it.label)
            },
            books = if (options.includeBooks) exportBooks(options.includeCovers) else emptyList(),
            positions = books.map { p ->
                BackupPosition(
                    bookKey = p.bookKey,
                    locator = p.locator,
                    progress = p.progress,
                    pageCount = p.pageCount,
                    updatedAt = p.updatedAt,
                    title = titles[p.bookKey]?.title,
                    author = titles[p.bookKey]?.author,
                )
            },
            history = db.progress().allHistory().map {
                BackupHistory(
                    it.bookKey, it.locator, it.progress,
                    it.chapterTitle, it.sourceLabel, it.deviceLabel, it.createdAt,
                )
            },
            bookmarks = db.bookmarks().all().map {
                BackupBookmark(it.bookKey, it.locator, it.progress, it.note, it.chapterTitle, it.createdAt)
            },
            finishedBooks = db.progress().all().mapNotNull { p ->
                db.books().get(p.bookKey)?.takeIf { it.finishedAt != null }?.bookKey
            },
        )
        json.encodeToString(LibrisBackup.serializer(), backup)
    }

    /** Snapshots the metadata that scanning produced, optionally with artwork. */
    private suspend fun exportBooks(includeCovers: Boolean): List<BackupBook> =
        db.books().withMetadata(MetaState.EMBEDDED).map { book ->
            BackupBook(
                bookKey = book.bookKey,
                title = book.title,
                author = book.author,
                series = book.series,
                seriesIndex = book.seriesIndex,
                description = book.description,
                publisher = book.publisher,
                releaseDate = book.releaseDate,
                genres = book.genres,
                asin = book.asin,
                isbn = book.isbn,
                pageCount = book.pageCount,
                format = book.format,
                drmProtected = book.drmProtected,
                tocJson = book.tocJson,
                metadataState = book.metadataState,
                coverColor = book.coverColor,
                coverBase64 = if (includeCovers) readCover(book.coverPath) else null,
                finished = book.finishedAt != null,
            )
        }

    private fun readCover(path: String?): String? {
        val file = path?.let { File(it) } ?: return null
        if (!file.exists() || file.length() > MAX_COVER_BYTES) return null
        return runCatching {
            Base64.getEncoder().encodeToString(file.readBytes())
        }.getOrNull()
    }

    fun parse(text: String): Result<LibrisBackup> = runCatching {
        val backup = json.decodeFromString(LibrisBackup.serializer(), text)
        require(backup.format == LibrisBackup.FORMAT) { "not a Libris Infernem backup" }
        backup
    }

    suspend fun import(backup: LibrisBackup, options: ImportOptions): ImportReport =
        withContext(Dispatchers.IO) {
            try {
                var report = ImportReport()

                if (options.importSettings && backup.settings != null) {
                    applySettings(backup.settings)
                    report = report.copy(settingsApplied = true)
                }

                if (options.importSources) {
                    var added = 0
                    backup.sources.forEach { s ->
                        if (db.sources().get(s.id) == null) {
                            db.sources().upsert(
                                SourceEntity(
                                    id = s.id,
                                    kind = s.kind.takeIf { it == SourceKind.LOCAL } ?: SourceKind.DRIVE,
                                    url = s.url,
                                    label = s.label,
                                )
                            )
                            added++
                        }
                    }
                    report = report.copy(sourcesAdded = added)
                }

                if (options.importBooks) {
                    val (restored, covers) = importBooks(backup.books)
                    report = report.copy(booksRestored = restored, coversRestored = covers)
                }

                if (options.importPositions) {
                    if (options.mergeMode == MergeMode.REPLACE_ALL) {
                        db.progress().all().forEach { db.progress().clear(it.bookKey) }
                    }
                    var applied = 0
                    var skipped = 0
                    backup.positions.forEach { p ->
                        if (applyPosition(p, options.mergeMode)) applied++ else skipped++
                    }
                    report = report.copy(positionsApplied = applied, positionsSkipped = skipped)
                }

                if (options.importHistory) {
                    // Existing rows are matched on their natural key so a repeated
                    // import doesn't duplicate the history.
                    val existing = db.progress().allHistory()
                        .map { it.bookKey to it.createdAt }.toHashSet()
                    val fresh = backup.history
                        .filterNot { (it.bookKey to it.createdAt) in existing }
                        .map {
                            PositionHistoryEntity(
                                bookKey = it.bookKey,
                                locator = it.locator,
                                progress = it.progress,
                                chapterTitle = it.chapterTitle,
                                sourceLabel = it.sourceLabel,
                                deviceLabel = it.deviceLabel,
                                createdAt = it.createdAt,
                            )
                        }
                    db.progress().insertHistoryAll(fresh)
                    report = report.copy(historyAdded = fresh.size)
                }

                if (options.importBookmarks) {
                    val existing = db.bookmarks().all()
                        .map { Triple(it.bookKey, it.locator, it.createdAt) }.toHashSet()
                    val fresh = backup.bookmarks
                        .filterNot { Triple(it.bookKey, it.locator, it.createdAt) in existing }
                        .map {
                            BookmarkEntity(
                                bookKey = it.bookKey,
                                locator = it.locator,
                                progress = it.progress,
                                note = it.note,
                                chapterTitle = it.chapterTitle,
                                createdAt = it.createdAt,
                            )
                        }
                    db.bookmarks().insertAll(fresh)
                    report = report.copy(bookmarksAdded = fresh.size)
                }

                backup.finishedBooks.forEach { key ->
                    db.books().get(key)?.let {
                        if (it.finishedAt == null) {
                            db.books().setFinished(key, System.currentTimeMillis())
                        }
                    }
                }

                report
            } catch (e: Exception) {
                ImportReport(error = e.message ?: e::class.simpleName)
            }
        }

    /**
     * Restores scanned metadata, returning how many books and covers landed.
     *
     * A book is only overwritten when the backup actually knows more than this
     * device does — restoring an enriched entry over a freshly-scanned one is
     * an improvement, but the reverse would throw away work. Books not yet in
     * the library are written anyway: the next folder sync attaches files to
     * them, and because the scanner skips anything already scanned, a restored
     * library never re-reads a single byte from Drive.
     */
    private suspend fun importBooks(books: List<BackupBook>): Pair<Int, Int> {
        var restored = 0
        var covers = 0

        for (b in books) {
            val local = db.books().get(b.bookKey)
            if (local != null && local.metadataState >= b.metadataState) continue

            var coverPath = local?.coverPath
            if (b.coverBase64 != null) {
                val written = runCatching {
                    val bytes = Base64.getDecoder().decode(b.coverBase64)
                    coverFileFor(b.bookKey).apply { parentFile?.mkdirs() }.also {
                        it.writeBytes(bytes)
                    }
                }.getOrNull()
                if (written != null) {
                    coverPath = written.absolutePath
                    covers++
                }
            }

            db.books().upsert(
                BookEntity(
                    bookKey = b.bookKey,
                    title = b.title,
                    author = b.author,
                    series = b.series,
                    seriesIndex = b.seriesIndex,
                    description = b.description,
                    publisher = b.publisher,
                    releaseDate = b.releaseDate,
                    genres = b.genres,
                    asin = b.asin,
                    isbn = b.isbn,
                    pageCount = b.pageCount,
                    format = b.format,
                    drmProtected = b.drmProtected,
                    tocJson = b.tocJson,
                    coverPath = coverPath,
                    coverColor = b.coverColor ?: local?.coverColor,
                    metadataState = b.metadataState,
                    // Local history of use is the device's own, not the backup's.
                    addedAt = local?.addedAt ?: System.currentTimeMillis(),
                    lastPlayedAt = local?.lastPlayedAt,
                    finishedAt = local?.finishedAt
                        ?: if (b.finished) System.currentTimeMillis() else null,
                )
            )
            restored++
        }
        return restored to covers
    }

    /** Returns true when the imported position was written. */
    private suspend fun applyPosition(p: BackupPosition, mode: MergeMode): Boolean {
        val local = db.progress().get(p.bookKey)
        val write = MergeDecision.shouldWrite(
            local = local?.let { MergeDecision.Candidate(it.progress, it.updatedAt) },
            imported = MergeDecision.Candidate(p.progress, p.updatedAt),
            mode = mode,
        )
        if (!write) return false

        // A position that loses the merge still deserves to survive as history.
        if (local != null) {
            db.progress().addHistory(
                PositionHistoryEntity(
                    bookKey = local.bookKey,
                    locator = local.locator,
                    progress = local.progress,
                    sourceLabel = "replaced by import",
                    createdAt = local.updatedAt,
                )
            )
        }

        db.progress().upsert(
            ProgressEntity(
                bookKey = p.bookKey,
                locator = p.locator,
                progress = p.progress,
                pageCount = p.pageCount,
                updatedAt = p.updatedAt,
            )
        )
        return true
    }

    private suspend fun applySettings(s: BackupSettings) {
        settingsStore.setTheme(AppTheme.from(s.theme))
        settingsStore.setDarkMode(DarkMode.from(s.darkMode))
        settingsStore.setLibraryGrid(s.libraryGrid)
        settingsStore.setIgnoreLeadingArticles(s.libraryIgnoreLeadingArticles)
        settingsStore.setReaderTheme(ReaderTheme.from(s.readerTheme))
        settingsStore.setStyleMode(ReaderStyleMode.from(s.readerStyleMode))
        settingsStore.setTypography(
            ReaderTypography(
                fontScale = s.fontScale,
                lineHeight = s.lineHeight,
                marginPercent = s.marginPercent,
                justify = s.justify,
                fontFamily = ReaderFont.entries.firstOrNull { it.name == s.readerFont }
                    ?: ReaderFont.SERIF,
                layout = PageLayout.from(s.layout),
                paragraphIndentEm = s.paragraphIndentEm,
                paragraphSpacingEm = s.paragraphSpacingEm,
                hyphenate = s.hyphenate,
            )
        )
        settingsStore.setTouchGuard(
            TouchGuard.Settings(
                minDwellMs = s.guardMinDwellMs,
                maxHoldMs = s.guardMaxHoldMs,
                slopDp = s.guardSlopDp,
                edgeDeadZoneDp = s.guardEdgeDeadZoneDp,
            )
        )
        settingsStore.setAllowTextSelection(s.allowTextSelection)
        settingsStore.setKeepScreenOn(s.keepScreenOnWhileReading)
        settingsStore.setWifiOnly(s.wifiOnlyDownloads)
        settingsStore.setAutoDeleteFinished(s.autoDeleteFinished)
        settingsStore.setThrottleMs(s.driveMinRequestIntervalMs)
        settingsStore.setConcurrent(s.driveMaxConcurrent)
        settingsStore.setScanEnabled(s.metadataScanEnabled)
        settingsStore.setOnlineMetadata(s.fetchOnlineMetadata)
        settingsStore.setAskResume(s.askResumeOnOpen)
    }
}

private fun Settings.toBackup() = BackupSettings(
    theme = theme.id,
    darkMode = darkMode.id,
    libraryGrid = libraryGrid,
    libraryIgnoreLeadingArticles = libraryIgnoreLeadingArticles,
    readerTheme = readerTheme.name,
    readerStyleMode = readerStyleMode.name,
    fontScale = readerTypography.fontScale,
    lineHeight = readerTypography.lineHeight,
    marginPercent = readerTypography.marginPercent,
    justify = readerTypography.justify,
    readerFont = readerTypography.fontFamily.name,
    layout = readerTypography.layout.name,
    paragraphIndentEm = readerTypography.paragraphIndentEm,
    paragraphSpacingEm = readerTypography.paragraphSpacingEm,
    hyphenate = readerTypography.hyphenate,
    guardMinDwellMs = touchGuard.minDwellMs,
    guardMaxHoldMs = touchGuard.maxHoldMs,
    guardSlopDp = touchGuard.slopDp,
    guardEdgeDeadZoneDp = touchGuard.edgeDeadZoneDp,
    allowTextSelection = allowTextSelection,
    keepScreenOnWhileReading = keepScreenOnWhileReading,
    wifiOnlyDownloads = wifiOnlyDownloads,
    autoDeleteFinished = autoDeleteFinished,
    driveMinRequestIntervalMs = driveMinRequestIntervalMs,
    driveMaxConcurrent = driveMaxConcurrent,
    metadataScanEnabled = metadataScanEnabled,
    fetchOnlineMetadata = fetchOnlineMetadata,
    askResumeOnOpen = askResumeOnOpen,
)
