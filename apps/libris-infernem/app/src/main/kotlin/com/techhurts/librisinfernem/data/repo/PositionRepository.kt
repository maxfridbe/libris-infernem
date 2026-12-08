package com.techhurts.librisinfernem.data.repo

import android.os.Build
import com.techhurts.librisinfernem.data.db.BookmarkEntity
import com.techhurts.librisinfernem.data.db.LibrisDatabase
import com.techhurts.librisinfernem.data.db.PositionHistoryEntity
import com.techhurts.librisinfernem.data.db.ProgressEntity
import com.techhurts.librisinfernem.data.format.BookFormat
import com.techhurts.librisinfernem.data.format.BookLocator
import com.techhurts.librisinfernem.data.format.TocEntry
import kotlinx.coroutines.flow.Flow

/** What the app offers when you open a book that has been listened to before. */
data class ResumeOptions(
    val bookKey: String,
    val current: ProgressEntity?,
    val history: List<PositionHistoryEntity>,
    val pageCount: Int,
    /**
     * Whether this book has real pages.
     *
     * Only PDFs and comics do. A reflowable book's page count is an estimate
     * from its character count, and it moves the moment the text size, the
     * margins or the screen change — so quoting a page number for one is
     * telling the reader something that will not be true tomorrow.
     */
    val isPaged: Boolean = false,
    /**
     * The section the saved position falls in.
     *
     * This is the part that *is* stable. The locator is a document and an
     * offset within it, neither of which reflowing can disturb, so naming the
     * chapter says where you were in a way that survives any change of layout.
     */
    val sectionTitle: String? = null,
) {
    val hasProgress: Boolean get() = current != null && current.progress > MIN_MEANINGFUL_PROGRESS
    val isEffectivelyFinished: Boolean
        get() = current != null && current.progress >= FINISH_THRESHOLD

    companion object {
        /** Below this the book was barely opened. */
        const val MIN_MEANINGFUL_PROGRESS = 0.005f
        const val FINISH_THRESHOLD = 0.98f
    }
}

/**
 * Listening positions, tracked per *book* rather than per file.
 *
 * Because a book's key is derived from its content, a position saved while
 * streaming from one Drive link is found again when the same book is opened
 * from a different link, or from a downloaded copy. History is kept as well as
 * the latest position, so "where was I before I lost my place" is answerable.
 */
class PositionRepository(private val db: LibrisDatabase) {


    private val deviceLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    suspend fun current(bookKey: String): ProgressEntity? = db.progress().get(bookKey)

    fun observe(bookKey: String): Flow<ProgressEntity?> = db.progress().observe(bookKey)

    suspend fun resumeOptions(bookKey: String): ResumeOptions {
        val book = db.books().get(bookKey)
        val current = db.progress().get(bookKey)
        val format = runCatching { BookFormat.valueOf(book?.format ?: "UNKNOWN") }
            .getOrDefault(BookFormat.UNKNOWN)

        return ResumeOptions(
            bookKey = bookKey,
            current = current,
            history = db.progress().history(bookKey),
            pageCount = book?.pageCount ?: 0,
            isPaged = format.isPaged,
            sectionTitle = current?.locator?.let { sectionFor(book?.tocJson, it, format.isPaged) },
        )
    }

    /** The high-frequency path: called while playing, writes only the latest position. */
    suspend fun save(bookKey: String, locator: String, progress: Float, pageCount: Int = 0) {
        db.progress().upsert(
            ProgressEntity(
                bookKey = bookKey,
                locator = locator,
                progress = progress.coerceIn(0f, 1f),
                pageCount = pageCount,
            )
        )
        db.books().touch(bookKey)
    }

    /**
     * Records a durable point in the history — on pause, on stop, and when
     * jumping somewhere new, so the list stays a set of places worth returning
     * to rather than a log of every second played.
     */
    suspend fun checkpoint(
        bookKey: String,
        locator: String,
        progress: Float,
        chapterTitle: String? = null,
        sourceLabel: String? = null,
    ) {
        if (progress < ResumeOptions.MIN_MEANINGFUL_PROGRESS) return

        val last = db.progress().history(bookKey, 1).firstOrNull()
        // Skip near-duplicates so scrubbing doesn't flood the list.
        if (last != null && kotlin.math.abs(last.progress - progress) < MIN_CHECKPOINT_GAP) {
            return
        }

        db.progress().addHistory(
            PositionHistoryEntity(
                bookKey = bookKey,
                locator = locator,
                progress = progress,
                chapterTitle = chapterTitle,
                sourceLabel = sourceLabel,
                deviceLabel = deviceLabel,
            )
        )
        db.progress().trimHistory(bookKey)
    }

    suspend fun startOver(bookKey: String, pageCount: Int) {
        // The old position becomes history rather than vanishing.
        current(bookKey)?.let {
            checkpoint(bookKey, it.locator, it.progress, sourceLabel = "before restart")
        }
        save(bookKey, locator = "", progress = 0f, pageCount = pageCount)
    }

    suspend fun clear(bookKey: String) = db.progress().clear(bookKey)

    suspend fun markFinished(bookKey: String, finished: Boolean) {
        db.books().setFinished(bookKey, if (finished) System.currentTimeMillis() else null)
    }

    // ---- bookmarks ---------------------------------------------------------

    fun bookmarks(bookKey: String): Flow<List<BookmarkEntity>> =
        db.bookmarks().observeForBook(bookKey)

    suspend fun addBookmark(bookKey: String, locator: String, progress: Float, note: String, chapter: String?) {
        db.bookmarks().add(
            BookmarkEntity(
                bookKey = bookKey,
                locator = locator,
                progress = progress,
                note = note,
                chapterTitle = chapter,
            )
        )
    }

    suspend fun updateBookmark(bookmark: BookmarkEntity) = db.bookmarks().upsert(bookmark)

    suspend fun deleteBookmark(bookmark: BookmarkEntity) = db.bookmarks().delete(bookmark)

    companion object {
        private const val MIN_CHECKPOINT_GAP = 0.01f

        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        /**
         * The table-of-contents entry a locator falls within.
         *
         * The contents are the one landmark that means the same thing however
         * the book is laid out. A locator is a document and an offset inside
         * it, and reflowing cannot disturb either — whereas a page number moves
         * the moment the text size, the margins or the screen do, so naming the
         * chapter is the only way to say where somebody was that will still be
         * true tomorrow.
         */
        internal fun sectionFor(tocJson: String?, locator: String, isPaged: Boolean): String? {
            val toc = tocJson
                ?.let { runCatching { json.decodeFromString<List<TocEntry>>(it) }.getOrNull() }
                ?.takeIf { it.isNotEmpty() }
                ?: return null

            val at = if (isPaged) BookLocator.pageOf(locator) else BookLocator.spineIndexOf(locator)
            return toc.lastOrNull { entry ->
                val entryAt = if (isPaged) {
                    BookLocator.pageOf(entry.locator)
                } else {
                    BookLocator.spineIndexOf(entry.locator)
                }
                entryAt <= at
            }?.title?.takeIf { it.isNotBlank() }
        }
    }
}
