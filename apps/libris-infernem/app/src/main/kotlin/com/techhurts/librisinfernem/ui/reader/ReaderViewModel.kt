package com.techhurts.librisinfernem.ui.reader

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.book.OpenBook
import com.techhurts.librisinfernem.data.book.OpenBooks
import com.techhurts.librisinfernem.data.book.BookOpener
import com.techhurts.librisinfernem.data.db.BookEntity
import com.techhurts.librisinfernem.data.db.BookFileEntity
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.format.BookFormat
import com.techhurts.librisinfernem.data.format.BookLocator
import com.techhurts.librisinfernem.data.format.BookMetadata
import com.techhurts.librisinfernem.data.format.TocEntry
import com.techhurts.librisinfernem.data.io.LocalFileRangeReader
import com.techhurts.librisinfernem.data.io.RangeReader
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Everything the reader screen draws. */
data class ReaderState(
    val bookKey: String = "",
    val title: String = "",
    val author: String? = null,
    val format: BookFormat = BookFormat.UNKNOWN,
    val loading: Boolean = true,
    /** Set when the book can't be opened at all; shown instead of a blank page. */
    val error: String? = null,
    /** Set when the book is fine but locked — a different, calmer message. */
    val locked: String? = null,
    val book: OpenBook? = null,
    val toc: List<TocEntry> = emptyList(),
    /** Window of text, or page, depending on the format. */
    val unit: Int = 0,
    val unitCount: Int = 1,
    /** How far into the current unit, 0-1. */
    val unitFraction: Float = 0f,
    /** Whole-book progress, 0-1 — what the library shows. */
    val progress: Float = 0f,
    /** Non-null while the book is being pulled down; null once it is here. */
    val fetching: FetchState? = null,
    /** The local file, when there is one — the share button needs it. */
    val localFile: File? = null,
    val fileName: String? = null,
) {
    val isReflowable: Boolean get() = book is OpenBook.Reflowable
    val isPaged: Boolean get() = book is OpenBook.Paged

    /**
     * A restored position, expressed as this format's locator.
     *
     * For reflowable books this is deliberately *not* the window index. A
     * window is a rendering detail — how the text is cut up varies with the
     * window size, and how many pages one holds varies with the text size — so
     * the position is stored as the document and the character offset inside
     * it, which mean the same thing however the book is later laid out.
     */
    fun locator(): String = when (book) {
        is OpenBook.Reflowable -> book.paged.locatorFor(unit, unitFraction)
        else -> BookLocator.page(unit)
    }
}

/** How far along the fetch is, for the pane shown before the first page. */
data class FetchState(val fraction: Float, val fetched: Long, val total: Long)

/**
 * Opens a book and keeps track of where you are in it.
 *
 * Position saving is throttled rather than immediate: turning pages quickly
 * would otherwise write to the database on every tap. The same shape the
 * audiobook original used for playback progress, which it inherited for the
 * same reason.
 */
class ReaderViewModel(app: Application) : AndroidViewModel(app) {

    private val application = app as LibrisApp
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var saveJob: Job? = null
    private var opened: OpenBook? = null

    fun open(bookKey: String, startLocator: String?) {
        if (_state.value.bookKey == bookKey && _state.value.book != null) return
        _state.value = ReaderState(bookKey = bookKey, loading = true)

        viewModelScope.launch {
            val book = application.db.books().get(bookKey)
            if (book == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = "This book is no longer in the library.",
                )
                return@launch
            }
            val format = runCatching { BookFormat.valueOf(book.format) }
                .getOrDefault(BookFormat.UNKNOWN)
            _state.value = _state.value.copy(
                title = book.title,
                author = book.author,
                format = format,
                toc = tocOf(book),
            )

            val file = application.db.files().forBook(bookKey).firstOrNull()
            if (file == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = "This book has no file attached any more.",
                )
                return@launch
            }
            _state.value = _state.value.copy(fileName = file.name)

            // A book the user downloaded on purpose is already the local copy;
            // there is nothing to fetch and nothing to cache.
            val downloaded = file.localPath
                ?.takeIf { file.downloadState == DownloadState.DONE }
                ?.let(::File)
                ?.takeIf { it.exists() && it.length() > 0 }

            val local = downloaded ?: runCatching { fetchIntoCache(bookKey, file) }
                .getOrElse { e ->
                    _state.value = _state.value.copy(
                        loading = false,
                        fetching = null,
                        error = e.message ?: "This book couldn't be fetched.",
                    )
                    return@launch
                }

            _state.value = _state.value.copy(localFile = local, fetching = null)

            // Reopening the book that is already open costs nothing: the
            // archive's directory is parsed, the spine resolved and the
            // stylesheet inflated exactly once per book rather than once per
            // visit to the reader.
            OpenBooks.take(bookKey)?.let { reopened ->
                adopt(reopened, startLocator)
                return@launch
            }
            openWith(book, format, LocalFileRangeReader(local), local, startLocator)
        }
    }

    /**
     * Pulls the whole book down before opening it.
     *
     * The reader used to stream, which meant every image and stylesheet a
     * chapter referenced became its own ranged request through the throttle —
     * correct, and slow enough to be unusable. Scanning four hundred books is
     * what ranged reads are for; opening one means wanting all of it.
     */
    private suspend fun fetchIntoCache(bookKey: String, file: BookFileEntity): File {
        _state.value = _state.value.copy(fetching = FetchState(0f, 0, file.sizeBytes))

        var lastPublished = 0L
        return application.bookFetcher.fetch(bookKey, file) { progress ->
            // The UI cannot use sixty updates a second and recomposing on each
            // one is most of the cost of a fetch.
            val now = System.currentTimeMillis()
            if (now - lastPublished < PROGRESS_INTERVAL_MS && progress.fraction < 1f) return@fetch
            lastPublished = now
            _state.value = _state.value.copy(
                fetching = FetchState(progress.fraction, progress.fetched, progress.total),
            )
        }
    }

    private suspend fun openWith(
        book: BookEntity,
        format: BookFormat,
        reader: RangeReader,
        local: File?,
        startLocator: String?,
    ) {
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                BookOpener.open(
                    format = format,
                    metadata = BookMetadata(
                        format = format,
                        title = book.title,
                        author = book.author,
                        pageCount = book.pageCount,
                        toc = tocOf(book),
                        drmProtected = book.drmProtected,
                    ),
                    reader = reader,
                    localFile = local,
                )
            }
        }

        opened.onFailure { e ->
            _state.value = _state.value.copy(
                loading = false,
                error = e.message ?: "This book couldn't be opened.",
            )
        }

        val result = opened.getOrNull() ?: return
        this.opened = result

        if (result is OpenBook.Locked) {
            _state.value = _state.value.copy(loading = false, book = result, locked = result.reason)
            return
        }

        // A PDF's page count is only known once it has been opened — the probe
        // reads it from the file's structure when it can, and not every file
        // says. Writing the real number back means the library and the resume
        // dialog can quote a page instead of a percentage, which for a format
        // that genuinely has pages is the more useful thing to say.
        if (format.isPaged && result is OpenBook.Paged && result.unitCount != book.pageCount) {
            application.db.books().upsert(book.copy(pageCount = result.unitCount))
        }

        val (unit, fraction) = startingUnit(result, startLocator)

        _state.value = _state.value.copy(
            loading = false,
            book = result,
            toc = result.toc.ifEmpty { _state.value.toc },
            unit = unit,
            unitCount = result.unitCount,
            unitFraction = fraction,
            progress = wholeBookProgress(unit, fraction, result.unitCount),
        )
    }

    /** Puts an already-opened book back on screen without touching the file. */
    private fun adopt(book: OpenBook, startLocator: String?) {
        opened = book
        if (book is OpenBook.Locked) {
            _state.value = _state.value.copy(loading = false, book = book, locked = book.reason)
            return
        }
        val (unit, fraction) = startingUnit(book, startLocator)

        _state.value = _state.value.copy(
            loading = false,
            book = book,
            toc = book.toc.ifEmpty { _state.value.toc },
            unit = unit,
            unitCount = book.unitCount,
            unitFraction = fraction,
            progress = wholeBookProgress(unit, fraction, book.unitCount),
        )
    }

    /**
     * Where a saved locator lands in the book as it is laid out right now.
     *
     * The stored position knows nothing about windows, so resolving it is a
     * lookup rather than a read: which window currently contains that character
     * of that document, and how far into it that character falls.
     */
    private fun startingUnit(book: OpenBook, locator: String?): Pair<Int, Float> =
        when (book) {
            is OpenBook.Reflowable -> book.paged.locate(
                BookLocator.spineIndexOf(locator),
                BookLocator.charOffsetOf(locator),
            )
            else -> BookLocator.pageOf(locator).coerceIn(0, book.unitCount - 1) to 0f
        }

    // ---- navigation --------------------------------------------------------

    fun goToUnit(index: Int, fraction: Float = 0f) {
        val state = _state.value
        val target = index.coerceIn(0, state.unitCount - 1)
        _state.value = state.copy(
            unit = target,
            unitFraction = fraction,
            progress = wholeBookProgress(target, fraction, state.unitCount),
        )
        scheduleSave()
    }

    fun nextUnit() = goToUnit(_state.value.unit + 1)

    /**
     * Seeks to a fraction of the whole book.
     *
     * The slider used to call [goToUnit] with the fraction scaled to the spine,
     * which threw away where in the document you were and dropped you at the
     * start of it — so dragging forward within a section moved you *backwards*,
     * to that section's first page.
     *
     * A whole-book fraction is a document index and a position inside it, and
     * both halves have to be kept.
     */
    fun seekTo(fraction: Float) {
        val state = _state.value
        val count = state.unitCount.coerceAtLeast(1)
        val exact = (fraction.coerceIn(0f, 1f) * count)
        val unit = exact.toInt().coerceIn(0, count - 1)
        val within = (exact - unit).coerceIn(0f, 1f)

        if (unit == state.unit && state.isReflowable) {
            // Same document: move inside it rather than reloading, which would
            // lose the rendered page and flash.
            _state.value = state.copy(
                unitFraction = within,
                progress = wholeBookProgress(unit, within, count),
            )
            ReaderPageTurns.seekWithin(within)
            scheduleSave()
            return
        }
        goToUnit(unit, within)
    }

    fun previousUnit() {
        // Landing at the *end* of the previous document is what a reader
        // expects when turning back past the first page.
        val state = _state.value
        if (state.unit == 0) return
        goToUnit(state.unit - 1, fraction = if (state.isReflowable) 1f else 0f)
    }

    /**
     * Where a locator sits in the units the reader is currently drawing.
     *
     * The contents sheet needs this to open on the chapter you are in: its
     * entries name documents, and what is on screen is a window.
     */
    fun unitOf(locator: String): Int =
        _state.value.book?.let { startingUnit(it, locator).first } ?: 0

    /** Jumps to a contents entry, which names a document rather than a window. */
    fun goToLocator(locator: String) {
        val book = _state.value.book ?: return
        val (unit, fraction) = startingUnit(book, locator)
        goToUnit(unit, fraction)
    }

    /** Reported continuously by the rendering engine as the page scrolls. */
    fun reportFraction(fraction: Float) {
        val state = _state.value
        val clamped = fraction.coerceIn(0f, 1f)
        _state.value = state.copy(
            unitFraction = clamped,
            progress = wholeBookProgress(state.unit, clamped, state.unitCount),
        )
        scheduleSave()
    }

    /**
     * Progress across the whole book.
     *
     * Documents in a spine are not equal in length, so this is an approximation
     * — but it is monotonic and it agrees with the page count on fixed formats,
     * which is what the library's progress bar needs it to be.
     */
    private fun wholeBookProgress(unit: Int, fraction: Float, unitCount: Int): Float =
        ((unit + fraction) / unitCount.coerceAtLeast(1)).coerceIn(0f, 1f)

    // ---- persistence -------------------------------------------------------

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            saveNow()
        }
    }

    /** Called on leaving the reader, where debouncing would lose the position. */
    fun saveAndCheckpoint() {
        saveJob?.cancel()
        viewModelScope.launch {
            saveNow()
            val state = _state.value
            if (state.bookKey.isNotBlank() && state.book != null) {
                application.positions.checkpoint(
                    bookKey = state.bookKey,
                    locator = state.locator(),
                    progress = state.progress,
                    chapterTitle = currentTocTitle(),
                )
            }
        }
    }

    private suspend fun saveNow() {
        val state = _state.value
        if (state.bookKey.isBlank() || state.book == null || state.locked != null) return
        application.positions.save(
            bookKey = state.bookKey,
            locator = state.locator(),
            progress = state.progress,
            pageCount = state.unitCount,
        )
    }

    fun addBookmark(note: String) {
        val state = _state.value
        viewModelScope.launch {
            application.positions.addBookmark(
                bookKey = state.bookKey,
                locator = state.locator(),
                progress = state.progress,
                note = note,
                chapter = currentTocTitle(),
            )
        }
    }

    /** The TOC entry covering the current position, for bookmarks and chrome. */
    fun currentTocTitle(): String? {
        val state = _state.value
        val book = state.book ?: return null
        val target = state.unit
        // Entries are compared in windows, not documents: several chapters can
        // share one window, and one long chapter can span several.
        return state.toc.lastOrNull { entry ->
            startingUnit(book, entry.locator).first <= target
        }?.title
    }

    private fun tocOf(book: BookEntity): List<TocEntry> =
        book.tocJson?.let { runCatching { json.decodeFromString<List<TocEntry>>(it) }.getOrNull() }
            .orEmpty()

    override fun onCleared() {
        super.onCleared()
        // Kept rather than closed, so coming back to the same book — which is
        // what happens every time the reader is left and re-entered — does not
        // re-read the archive. The keeper closes whatever it displaces.
        opened?.let { OpenBooks.keep(_state.value.bookKey, it) }
    }

    private companion object {
        /** Long enough to coalesce a run of page turns, short enough to be safe. */
        const val SAVE_DEBOUNCE_MS = 1_200L

        /** How often a fetch is allowed to redraw the progress pane. */
        const val PROGRESS_INTERVAL_MS = 120L
    }
}
