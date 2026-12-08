package com.techhurts.librisinfernem.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** How much we know about a book, which drives what the metadata scanner does next. */
object MetaState {
    const val LISTING_ONLY = 0   // name + size + md5 from the folder listing
    const val EMBEDDED = 1       // moov atom parsed: title, author, chapters, cover
    const val ENRICHED = 2       // Audnexus/OpenLibrary lookup applied on top
    const val FAILED = 3
}

object DownloadState {
    const val NONE = 0
    const val QUEUED = 1
    const val RUNNING = 2
    const val DONE = 3
    const val FAILED = 4
    const val MISSING = 5        // was downloaded, file has since disappeared
}

object SourceKind {
    const val DRIVE = 0
    const val LOCAL = 1
}

/**
 * One logical audiobook, identified by content rather than by location — which
 * is what lets the same book behind two different Drive links share a position.
 */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val bookKey: String,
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
    /** Pages for fixed formats, an estimate for reflowable ones. */
    val pageCount: Int = 0,
    /** Which of the readable formats this file is, as [BookFormat.name]. */
    val format: String = "UNKNOWN",
    /** Readable, but locked by DRM — shown in the library with the reason. */
    val drmProtected: Boolean = false,
    /** Serialized List<TocEntry>. */
    val tocJson: String? = null,
    /** Cover art written to the app cache dir. */
    val coverPath: String? = null,
    /** Dominant colour extracted from the cover, for the immersive view. */
    val coverColor: Int? = null,
    val metadataState: Int = MetaState.LISTING_ONLY,
    val addedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long? = null,
    val finishedAt: Long? = null,
)

/** A configured library source: a Drive folder link, or a local folder. */
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey val id: String,
    val kind: Int,
    val url: String,
    val label: String,
    val addedAt: Long = System.currentTimeMillis(),
    val lastSyncAt: Long? = null,
    val fileCount: Int = 0,
    /** True when we could only see the first page (HTML fallback hit its cap). */
    val truncated: Boolean = false,
    val lastError: String? = null,
)

/**
 * A concrete file that can supply a book. One book may have several: the same
 * title in two Drive folders plus a downloaded local copy.
 */
@Entity(
    tableName = "book_files",
    primaryKeys = ["sourceId", "fileId"],
    indices = [Index("bookKey"), Index("md5")],
)
data class BookFileEntity(
    val sourceId: String,
    val fileId: String,
    val bookKey: String,
    val name: String,
    val sizeBytes: Long,
    val md5: String? = null,
    val mimeType: String? = null,
    /**
     * Drive's per-file resource key, for anything shared before 2021. Held on
     * the row rather than in memory because a download or a ranged read happens
     * long after the listing that reported it — and without it both come back
     * with a sign-in page instead of a book.
     */
    val resourceKey: String? = null,
    /** Set once fully downloaded; a real .m4b the user can see and manage. */
    val localPath: String? = null,
    val downloadState: Int = DownloadState.NONE,
    val downloadedBytes: Long = 0,
    val lastSeenAt: Long = System.currentTimeMillis(),
)

/** Where the user currently is in a book. One row per book. */
@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val bookKey: String,
    /** Opaque; only the reader for this book's format interprets it. */
    val locator: String,
    /** 0-1, carried alongside so the library can draw a bar without parsing. */
    val progress: Float,
    val pageCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * Append-only checkpoints, so "show list of all previous positions" can offer
 * real history — including positions recorded against a different source link.
 */
@Entity(tableName = "position_history", indices = [Index("bookKey")])
data class PositionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookKey: String,
    val locator: String,
    val progress: Float,
    val chapterTitle: String? = null,
    val sourceLabel: String? = null,
    val deviceLabel: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "bookmarks", indices = [Index("bookKey")])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookKey: String,
    val locator: String,
    /** Kept so bookmarks sort without the reader having to resolve them. */
    val progress: Float = 0f,
    val note: String = "",
    val chapterTitle: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)
