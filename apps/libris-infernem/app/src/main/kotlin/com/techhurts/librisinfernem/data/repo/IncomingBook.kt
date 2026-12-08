package com.techhurts.librisinfernem.data.repo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.IntentCompat
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.book.MimeTypes
import com.techhurts.librisinfernem.data.db.BookEntity
import com.techhurts.librisinfernem.data.db.BookFileEntity
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.SourceEntity
import com.techhurts.librisinfernem.data.db.SourceKind
import com.techhurts.librisinfernem.data.format.BookFormat
import com.techhurts.librisinfernem.data.io.LocalFileRangeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Imports a book delivered by an Android VIEW or SEND intent.
 *
 * Content URIs from other apps carry temporary permissions that expire once the
 * activity is gone, so the bytes are copied into an app-owned directory under
 * `filesDir/imported` (which is also covered by `file_paths.xml`, letting an
 * imported book be shared back out again). MD5 hashing during the copy means a
 * file that already exists in a Drive folder collapses onto the same book key
 * and shares its reading position.
 */
object IncomingBook {

    private const val TAG = "IncomingBook"
    private const val IMPORTED_SOURCE_ID = "local:imported"

    /** Extracts the incoming book URI from a VIEW or SEND intent, if any. */
    fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
    }

    /**
     * Copies [uri] into local storage, identifies its format from its bytes,
     * registers it in the library, and returns its book key — or null if the
     * file is unreadable or not a supported format.
     */
    suspend fun import(app: LibrisApp, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = queryDisplayName(app, uri)
                ?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "book"

            val importedDir = File(app.filesDir, "imported").apply { mkdirs() }
            val tempFile = File.createTempFile("incoming-", ".tmp", importedDir)

            val md5: String
            val sizeBytes: Long
            try {
                val digest = MessageDigest.getInstance("MD5")
                var total = 0L
                val input = app.contentResolver.openInputStream(uri)
                    ?: error("Could not read the selected file.")
                input.use { src ->
                    tempFile.outputStream().use { dst ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = src.read(buffer)
                            if (read <= 0) break
                            dst.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            total += read
                        }
                    }
                }
                if (total <= 0L) error("The selected file is empty.")
                sizeBytes = total
                md5 = digest.digest().joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                tempFile.delete()
                throw e
            }

            val format = BookFormat.sniff(LocalFileRangeReader(tempFile), rawName)
            if (format == BookFormat.UNKNOWN) {
                tempFile.delete()
                error("This file isn't in a format Libris Infernem supports.")
            }

            val ext = rawName.substringAfterLast('.', "").lowercase()
                .takeIf { it in format.extensions }
                ?: format.extensions.first()
            val displayName = if (rawName.substringAfterLast('.', "").lowercase() in format.extensions) {
                rawName
            } else {
                "$rawName.$ext"
            }

            val destFile = File(importedDir, "$md5.$ext")
            if (destFile.exists() && destFile.length() == sizeBytes) {
                tempFile.delete()
            } else if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }

            val existingByMd5 = app.db.files().byMd5(md5)
            val bookKey = existingByMd5?.bookKey ?: BookIdentity.best(
                md5 = md5,
                title = null,
                author = null,
                lengthHint = 0,
                name = displayName,
                sizeBytes = sizeBytes,
            )

            if (app.db.sources().get(IMPORTED_SOURCE_ID) == null) {
                app.db.sources().upsert(
                    SourceEntity(
                        id = IMPORTED_SOURCE_ID,
                        kind = SourceKind.LOCAL,
                        url = importedDir.absolutePath,
                        label = "Opened files",
                    )
                )
            }

            if (app.db.books().get(bookKey) == null) {
                val parsed = FilenameParser.parse(displayName)
                app.db.books().upsert(
                    BookEntity(
                        bookKey = bookKey,
                        title = parsed.title,
                        author = parsed.author
                            ?.takeIf { parsed.confidence == ParsedFilename.Confidence.HIGH },
                        series = parsed.series,
                        seriesIndex = parsed.seriesIndex,
                        releaseDate = parsed.year,
                        format = format.name,
                        asin = parsed.asin,
                        isbn = parsed.isbn,
                    )
                )
            }

            app.db.files().upsertAll(
                listOf(
                    BookFileEntity(
                        sourceId = IMPORTED_SOURCE_ID,
                        fileId = destFile.absolutePath,
                        bookKey = bookKey,
                        name = displayName,
                        sizeBytes = sizeBytes,
                        md5 = md5,
                        mimeType = MimeTypes.of(displayName),
                        localPath = destFile.absolutePath,
                        downloadState = DownloadState.DONE,
                        downloadedBytes = sizeBytes,
                    )
                )
            )

            app.scanner.requestPriority(bookKey)
            Log.i(TAG, "imported $displayName ($format, $sizeBytes bytes) as $bookKey")
            bookKey
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
}
