package com.techhurts.librisinfernem.data.db

import com.techhurts.librisinfernem.data.format.BookFormat
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A book joined with the things the library rows need to draw. */
data class LibraryRow(
    val bookKey: String,
    val title: String,
    val author: String?,
    val series: String?,
    val releaseDate: String?,
    val coverPath: String?,
    val coverColor: Int?,
    val pageCount: Int,
    val format: String,
    val drmProtected: Boolean,
    val metadataState: Int,
    val addedAt: Long,
    val lastPlayedAt: Long?,
    val finishedAt: Long?,
    val progress: Float?,
    val downloadState: Int?,
    val sizeBytes: Long?,
    val sourceCount: Int,
) {
    /** Fixed pages, so a page number means something. */
    val isPaged: Boolean
        get() = runCatching { BookFormat.valueOf(format) }.getOrNull()?.isPaged == true
}

@Dao
interface BookDao {
    @Upsert
    suspend fun upsert(book: BookEntity)

    @Upsert
    suspend fun upsertAll(books: List<BookEntity>)

    @Query("SELECT * FROM books WHERE bookKey = :key")
    suspend fun get(key: String): BookEntity?

    @Query("SELECT * FROM books WHERE bookKey = :key")
    fun observe(key: String): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE metadataState = :state LIMIT :limit")
    suspend fun byState(state: Int, limit: Int): List<BookEntity>

    @Query("SELECT * FROM books")
    suspend fun all(): List<BookEntity>

    /** Only the books worth backing up: the ones we actually learned something about. */
    @Query("SELECT * FROM books WHERE metadataState >= :minState")
    suspend fun withMetadata(minState: Int = 1): List<BookEntity>

    /**
     * The library list. Progress and download state are folded in here so the
     * UI renders from a single stream instead of N per-row queries.
     */
    @Transaction
    @Query(
        """
        SELECT b.bookKey, b.title, b.author, b.series, b.releaseDate, b.coverPath,
               b.coverColor, b.pageCount, b.format, b.drmProtected, b.metadataState, b.addedAt,
               b.lastPlayedAt, b.finishedAt,
               p.progress AS progress,
               (SELECT MAX(f.downloadState) FROM book_files f WHERE f.bookKey = b.bookKey) AS downloadState,
               (SELECT MAX(f.sizeBytes) FROM book_files f WHERE f.bookKey = b.bookKey) AS sizeBytes,
               (SELECT COUNT(DISTINCT f.sourceId) FROM book_files f WHERE f.bookKey = b.bookKey) AS sourceCount
        FROM books b
        LEFT JOIN progress p ON p.bookKey = b.bookKey
        WHERE EXISTS (SELECT 1 FROM book_files f WHERE f.bookKey = b.bookKey)
        """
    )
    fun observeLibrary(): Flow<List<LibraryRow>>

    /**
     * Books that were enriched but came back with nothing useful, and still
     * carry an identifier worth another try. Resetting them to EMBEDDED puts
     * them back in the scanner's queue without re-reading a single byte of
     * audio — only the online lookup is redone.
     */
    @Query(
        """
        UPDATE books SET metadataState = 1
        WHERE metadataState = 2 AND publisher IS NULL
          AND (asin IS NOT NULL OR isbn IS NOT NULL)
        """
    )
    suspend fun requeueThinEnrichment(): Int

    @Query("UPDATE books SET lastPlayedAt = :at WHERE bookKey = :key")
    suspend fun touch(key: String, at: Long = System.currentTimeMillis())

    @Query("UPDATE books SET finishedAt = :at WHERE bookKey = :key")
    suspend fun setFinished(key: String, at: Long?)

    /** Books no source can supply any more, e.g. after removing a link. */
    @Query("DELETE FROM books WHERE NOT EXISTS (SELECT 1 FROM book_files f WHERE f.bookKey = books.bookKey)")
    suspend fun pruneOrphans(): Int
}

@Dao
interface SourceDao {
    @Upsert
    suspend fun upsert(source: SourceEntity)

    @Query("SELECT * FROM sources ORDER BY addedAt")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY addedAt")
    suspend fun all(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun get(id: String): SourceEntity?

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE sources SET lastSyncAt = :at, fileCount = :count, truncated = :truncated, lastError = :error WHERE id = :id")
    suspend fun markSynced(id: String, at: Long, count: Int, truncated: Boolean, error: String?)
}

@Dao
interface BookFileDao {
    @Upsert
    suspend fun upsertAll(files: List<BookFileEntity>)

    @Upsert
    suspend fun upsert(file: BookFileEntity)

    @Query("SELECT * FROM book_files WHERE bookKey = :key")
    suspend fun forBook(key: String): List<BookFileEntity>

    @Query("SELECT * FROM book_files WHERE bookKey = :key")
    fun observeForBook(key: String): Flow<List<BookFileEntity>>

    @Query("SELECT * FROM book_files WHERE md5 = :md5 LIMIT 1")
    suspend fun byMd5(md5: String): BookFileEntity?

    @Query("SELECT * FROM book_files WHERE sourceId = :sourceId")
    suspend fun forSource(sourceId: String): List<BookFileEntity>

    @Query("DELETE FROM book_files WHERE sourceId = :sourceId")
    suspend fun deleteSource(sourceId: String)

    @Query("DELETE FROM book_files WHERE sourceId = :sourceId AND fileId NOT IN (:keepIds)")
    suspend fun deleteMissing(sourceId: String, keepIds: List<String>)

    @Query("SELECT * FROM book_files WHERE downloadState IN (1, 2)")
    fun observeActiveDownloads(): Flow<List<BookFileEntity>>

    @Query("SELECT * FROM book_files WHERE downloadState = 3")
    suspend fun downloaded(): List<BookFileEntity>

    @Query("UPDATE book_files SET downloadState = :state, downloadedBytes = :bytes WHERE sourceId = :sourceId AND fileId = :fileId")
    suspend fun setDownloadState(sourceId: String, fileId: String, state: Int, bytes: Long)

    @Query("UPDATE book_files SET downloadState = :state, localPath = :path, downloadedBytes = :bytes WHERE sourceId = :sourceId AND fileId = :fileId")
    suspend fun setDownloaded(sourceId: String, fileId: String, state: Int, path: String?, bytes: Long)

    @Delete
    suspend fun delete(file: BookFileEntity)
}

@Dao
interface ProgressDao {
    @Upsert
    suspend fun upsert(progress: ProgressEntity)

    @Query("SELECT * FROM progress WHERE bookKey = :key")
    suspend fun get(key: String): ProgressEntity?

    @Query("SELECT * FROM progress WHERE bookKey = :key")
    fun observe(key: String): Flow<ProgressEntity?>

    @Query("SELECT * FROM progress")
    suspend fun all(): List<ProgressEntity>

    /**
     * What to offer when playback is resumed after the service was killed —
     * the car's play button, a Bluetooth remote, or the app coming back.
     */
    @Query("SELECT * FROM progress ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun mostRecent(limit: Int = 5): List<ProgressEntity>

    @Query("DELETE FROM progress WHERE bookKey = :key")
    suspend fun clear(key: String)

    @Insert
    suspend fun addHistory(entry: PositionHistoryEntity)

    @Query("SELECT * FROM position_history WHERE bookKey = :key ORDER BY createdAt DESC LIMIT :limit")
    suspend fun history(key: String, limit: Int = 50): List<PositionHistoryEntity>

    @Query("SELECT * FROM position_history WHERE bookKey = :key ORDER BY createdAt DESC LIMIT :limit")
    fun observeHistory(key: String, limit: Int = 50): Flow<List<PositionHistoryEntity>>

    @Query("SELECT * FROM position_history")
    suspend fun allHistory(): List<PositionHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertHistoryAll(entries: List<PositionHistoryEntity>)

    /** Keeps history from growing without bound on a heavily-listened book. */
    @Query(
        """
        DELETE FROM position_history WHERE bookKey = :key AND id NOT IN
        (SELECT id FROM position_history WHERE bookKey = :key ORDER BY createdAt DESC LIMIT :keep)
        """
    )
    suspend fun trimHistory(key: String, keep: Int = 40)
}

@Dao
interface BookmarkDao {
    @Insert
    suspend fun add(bookmark: BookmarkEntity): Long

    @Upsert
    suspend fun upsert(bookmark: BookmarkEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(bookmarks: List<BookmarkEntity>)

    @Query("SELECT * FROM bookmarks WHERE bookKey = :key ORDER BY progress")
    fun observeForBook(key: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks")
    suspend fun all(): List<BookmarkEntity>

    @Delete
    suspend fun delete(bookmark: BookmarkEntity)
}
