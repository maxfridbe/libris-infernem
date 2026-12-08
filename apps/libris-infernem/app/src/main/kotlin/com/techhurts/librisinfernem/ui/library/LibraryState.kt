package com.techhurts.librisinfernem.ui.library

import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.db.LibraryRow
import com.techhurts.librisinfernem.data.db.SourceEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Backing state for the library screen.
 *
 * Sorting and filtering happen here over the single stream the DAO exposes, so
 * a 400-book library re-renders from one query rather than a per-row lookup —
 * which is what keeps scrolling smooth while the scanner is still filling
 * covers in behind it.
 */
class LibraryState(
    private val app: LibrisApp,
    private val scope: CoroutineScope,
) {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _filter = MutableStateFlow(LibraryFilter.ALL)
    val filter: StateFlow<LibraryFilter> = _filter

    private val _sort = MutableStateFlow(LibrarySort.RECENT)
    val sort: StateFlow<LibrarySort> = _sort

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    val sources: StateFlow<List<SourceEntity>> = app.library.sources
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncing = app.library.syncing
    val scanProgress = app.scanner.progress
    val throttleStats = app.throttle.stats
    val downloadProgress = app.downloads.progress

    private val allRows: StateFlow<List<LibraryRow>> = app.library.library
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Distinct on purpose: without it every unrelated settings write — playback
     * speed, sleep timer, cache size — would re-sort the whole library.
     */
    private val ignoreArticles: StateFlow<Boolean> = app.settingsStore.settings
        .map { it.libraryIgnoreLeadingArticles }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), true)

    /** Covers are looked up by key for the mini player, which has no row. */
    private var coverIndex: Map<String, String?> = emptyMap()

    val rows: StateFlow<List<LibraryRow>> =
        combine(allRows, _query, _filter, _sort, ignoreArticles) { rows, query, filter, sort, strip ->
            coverIndex = rows.associate { it.bookKey to it.coverPath }
            LibraryFiltering.apply(rows, query, filter, sort, strip)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun coverPathFor(bookKey: String?): String? = bookKey?.let { coverIndex[it] }

    // ---- actions -----------------------------------------------------------

    fun setQuery(value: String) {
        _query.value = value
    }

    fun setFilter(value: LibraryFilter) {
        _filter.value = value
    }

    fun setSort(value: LibrarySort) {
        _sort.value = value
    }

    fun dismissMessage() {
        _message.value = null
    }

    /** Persisted, so the library toolbar and the Settings switch agree. */
    fun setLibraryGrid(value: Boolean) {
        scope.launch { app.settingsStore.setLibraryGrid(value) }
    }

    /** Called as a row scrolls into view so what's on screen fills in first. */
    fun onRowVisible(bookKey: String) = app.scanner.requestPriority(bookKey)

    fun syncAll() {
        scope.launch {
            val results = app.library.syncAll()
            val failed = results.count { it.error != null }
            val truncated = results.count { it.truncated }
            _message.value = when {
                results.isEmpty() -> "Add a Drive folder link first"
                failed > 0 -> "$failed source(s) failed to sync"
                truncated > 0 -> "Only the first 50 files were visible in $truncated folder(s)"
                else -> "Synced ${results.sumOf { it.filesSeen }} files"
            }
        }
    }

    fun sync(sourceId: String) {
        scope.launch { app.library.sync(sourceId) }
    }

    fun addLinks(text: String, onDone: (Int) -> Unit = {}) {
        scope.launch {
            val links = app.library.parseLinks(text)
            if (links.isEmpty()) {
                _message.value = "No Drive folder links found in that text"
                onDone(0)
                return@launch
            }
            links.forEach { link ->
                // The pasted link is stored as-is: anything after the id may be
                // a resource key, and a legacy folder is unreadable without it.
                app.library.addDriveSource(link.url)
                app.library.sync(link.id)
            }
            _message.value = "Added ${links.size} folder(s)"
            onDone(links.size)
        }
    }

    fun removeSource(sourceId: String) {
        scope.launch { app.library.removeSource(sourceId) }
    }

    fun renameSource(sourceId: String, label: String) {
        scope.launch { app.library.renameSource(sourceId, label) }
    }

    fun download(bookKey: String) = app.downloads.enqueue(bookKey)

    fun cancelDownload(bookKey: String) = app.downloads.cancel(bookKey)

    fun deleteDownload(bookKey: String) {
        scope.launch { app.downloads.deleteLocalCopies(bookKey) }
    }

    /**
     * Retries the online lookup for books it previously came up empty on —
     * needed after a matching fix, since those books are already marked
     * enriched and the scanner would otherwise never revisit them.
     */
    fun refetchOnlineMetadata() {
        scope.launch {
            val requeued = app.db.books().requeueThinEnrichment()
            _message.value = if (requeued > 0) {
                app.scanner.start()
                "Re-checking online details for $requeued book(s)"
            } else {
                "Nothing to re-check"
            }
        }
    }

    fun scanStorageFolder() {
        scope.launch {
            val adopted = app.downloads.scanStorageFolder()
            _message.value =
                if (adopted > 0) "Added $adopted book(s) from your storage folder"
                else "No new books found in the storage folder"
        }
    }

}
