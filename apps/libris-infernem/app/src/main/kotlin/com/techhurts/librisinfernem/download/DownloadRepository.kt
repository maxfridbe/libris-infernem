package com.techhurts.librisinfernem.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.techhurts.librisinfernem.data.db.BookEntity
import com.techhurts.librisinfernem.data.db.BookFileEntity
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.LibrisDatabase
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.data.db.SourceEntity
import com.techhurts.librisinfernem.data.db.SourceKind
import com.techhurts.librisinfernem.data.drive.DriveClient
import com.techhurts.librisinfernem.data.drive.Lane
import com.techhurts.librisinfernem.data.drive.lane
import com.techhurts.librisinfernem.data.prefs.SettingsStore
import com.techhurts.librisinfernem.data.repo.BookIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class DownloadProgress(
    val bookKey: String,
    val title: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val state: Int,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * Whole-book downloads, and the local folder they live in.
 *
 * Downloads land as ordinary `.m4b` files in a folder the user picks, not in an
 * opaque cache — so they can be copied off, backed up, or deleted from a file
 * manager. The flip side is that files can disappear behind the app's back,
 * which [verifyLocalFiles] reconciles, and that any book already sitting in
 * that folder can be adopted into the library by [scanStorageFolder].
 */
class DownloadRepository(
    private val context: Context,
    private val db: LibrisDatabase,
    private val drive: DriveClient,
    private val http: OkHttpClient,
    private val settings: SettingsStore,
) {
    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress

    private val queue = ArrayDeque<String>()
    private val queueLock = Any()

    @Volatile
    private var cancelled = mutableSetOf<String>()

    // ---- queue -------------------------------------------------------------

    fun enqueue(bookKey: String) {
        synchronized(queueLock) {
            if (!queue.contains(bookKey)) queue.addLast(bookKey)
            cancelled.remove(bookKey)
        }
        BookDownloadService.start(context)
    }

    fun cancel(bookKey: String) {
        synchronized(queueLock) {
            queue.remove(bookKey)
            cancelled.add(bookKey)
        }
        _progress.value = _progress.value - bookKey
    }

    fun nextInQueue(): String? = synchronized(queueLock) { queue.removeFirstOrNull() }

    fun queueSize(): Int = synchronized(queueLock) { queue.size }

    fun isCancelled(bookKey: String): Boolean = synchronized(queueLock) { bookKey in cancelled }

    // ---- storage location --------------------------------------------------

    /**
     * App-private external storage by default; the SAF tree the user chose in
     * Settings when they've set one.
     */
    suspend fun storageTreeUri(): Uri? =
        settings.settings.first().storageFolderUri?.let { runCatching { Uri.parse(it) }.getOrNull() }

    fun privateDownloadDir(): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "books").apply { mkdirs() }

    private fun tempFile(bookKey: String): File =
        File(context.cacheDir, "downloads").apply { mkdirs() }
            .let { File(it, bookKey.replace(Regex("[^A-Za-z0-9]"), "_") + ".part") }

    // ---- the download itself -----------------------------------------------

    suspend fun download(
        bookKey: String,
        onProgress: (DownloadProgress) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val book = db.books().get(bookKey)
            ?: return@withContext Result.failure(IllegalStateException("unknown book"))
        val file = db.files().forBook(bookKey).firstOrNull()
            ?: return@withContext Result.failure(IllegalStateException("no file for book"))

        if (settingsRequireWifi() && !onUnmeteredNetwork()) {
            return@withContext Result.failure(IllegalStateException("waiting for Wi-Fi"))
        }

        // The listing that reported this key may have been days ago, in another
        // process; the client's own map is empty until something puts it back.
        drive.rememberResourceKey(file.fileId, file.resourceKey)

        val temp = tempFile(bookKey)
        var downloaded = if (temp.exists()) temp.length() else 0L
        val total = file.sizeBytes.takeIf { it > 0 } ?: drive.contentLength(file.fileId)

        db.files().setDownloadState(file.sourceId, file.fileId, DownloadState.RUNNING, downloaded)
        publish(bookKey, book.title, downloaded, total, DownloadState.RUNNING, onProgress)

        try {
            // Resume from whatever the temp file already holds rather than
            // starting a 600 MB transfer again.
            val request = Request.Builder()
                .url(drive.downloadUrl(file.fileId))
                .apply { if (downloaded > 0) header("Range", "bytes=$downloaded-") }
                // A download was asked for, so it outranks the scan and is not
            // held back by a cooldown the scan provoked.
            .lane(Lane.READING)
                .build()

            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                // A 200 to a ranged request means the server ignored it, so the
                // partial file is meaningless and must be discarded.
                if (downloaded > 0 && response.code == 200) {
                    temp.delete()
                    downloaded = 0
                }

                // Drive answers with a page rather than a file for anything it
                // won't serve anonymously — a legacy item missing its resource
                // key lands on the sign-in form. Saving that as the book is how
                // a "download" ends up as a megabyte of HTML that no reader can
                // open, so it is refused here where the reason is still known.
                val contentType = response.header("Content-Type").orEmpty()
                if (contentType.startsWith("text/html")) {
                    temp.delete()
                    throw IOException(
                        "Drive returned a web page instead of the file. It may need to be " +
                            "opened once in a browser, or the link may have expired."
                    )
                }

                val body = response.body ?: throw IllegalStateException("empty body")
                body.byteStream().use { input ->
                    java.io.FileOutputStream(temp, downloaded > 0).use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var lastPublish = 0L
                        while (true) {
                            if (isCancelled(bookKey)) {
                                throw InterruptedException("cancelled")
                            }
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            downloaded += n

                            if (downloaded - lastPublish > PUBLISH_EVERY_BYTES) {
                                lastPublish = downloaded
                                db.files().setDownloadState(
                                    file.sourceId, file.fileId, DownloadState.RUNNING, downloaded,
                                )
                                publish(
                                    bookKey, book.title, downloaded, total,
                                    DownloadState.RUNNING, onProgress,
                                )
                            }
                        }
                    }
                }
            }

            // A stream can end early — a dropped connection, or Drive closing
            // the socket — and `read` returning -1 looks exactly like a clean
            // finish. Without this check a truncated file is stored as a
            // complete download, and the book then fails to open with nothing
            // to explain why.
            if (total > 0 && downloaded < total) {
                temp.delete()
                throw IOException(
                    "download ended early: got ${Format.bytes(downloaded)} of ${Format.bytes(total)}"
                )
            }

            val destination = finalise(temp, file, book)
            db.files().setDownloaded(
                file.sourceId, file.fileId, DownloadState.DONE, destination, downloaded,
            )
            publish(bookKey, book.title, downloaded, total, DownloadState.DONE, onProgress)
            Result.success(Unit)
        } catch (e: InterruptedException) {
            db.files().setDownloadState(file.sourceId, file.fileId, DownloadState.NONE, downloaded)
            _progress.value = _progress.value - bookKey
            Result.failure(e)
        } catch (e: Exception) {
            Log.w(TAG, "download failed for $bookKey", e)
            db.files().setDownloadState(file.sourceId, file.fileId, DownloadState.FAILED, downloaded)
            publish(
                bookKey, book.title, downloaded, total, DownloadState.FAILED, onProgress, e.message,
            )
            Result.failure(e)
        }
    }

    /** Moves the completed temp file to its final home and returns the path. */
    private fun finalise(temp: File, file: BookFileEntity, book: BookEntity): String {
        val treeUri = runCatching {
            kotlinx.coroutines.runBlocking { storageTreeUri() }
        }.getOrNull()

        if (treeUri == null) {
            val target = File(privateDownloadDir(), safeName(file.name))
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            return target.absolutePath
        }

        // SAF can't be renamed into, so the bytes are copied across and the
        // temp file dropped.
        val tree = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("storage folder unavailable")
        tree.findFile(safeName(file.name))?.delete()
        val doc = tree.createFile("audio/x-m4b", safeName(file.name))
            ?: throw IllegalStateException("cannot create file in storage folder")

        context.contentResolver.openOutputStream(doc.uri)?.use { out ->
            temp.inputStream().use { it.copyTo(out, 256 * 1024) }
        } ?: throw IllegalStateException("cannot write to storage folder")
        temp.delete()
        return doc.uri.toString()
    }

    private fun publish(
        bookKey: String,
        title: String,
        downloaded: Long,
        total: Long,
        state: Int,
        onProgress: (DownloadProgress) -> Unit,
        error: String? = null,
    ) {
        val p = DownloadProgress(bookKey, title, downloaded, total, state, error)
        _progress.value = _progress.value + (bookKey to p)
        onProgress(p)
    }

    // ---- local files -------------------------------------------------------

    /** Drops a book's downloaded copies, leaving position history untouched. */
    suspend fun deleteLocalCopies(bookKey: String) = withContext(Dispatchers.IO) {
        db.files().forBook(bookKey).forEach { f ->
            val path = f.localPath ?: return@forEach
            runCatching {
                if (path.startsWith("content://")) {
                    DocumentFile.fromSingleUri(context, Uri.parse(path))?.delete()
                } else {
                    File(path).delete()
                }
            }
            db.files().setDownloaded(f.sourceId, f.fileId, DownloadState.NONE, null, 0)
        }
    }

    /**
     * Reconciles the database with reality: a file the user deleted from the
     * folder reverts the book to streaming instead of failing at play time.
     */
    suspend fun verifyLocalFiles(): Int = withContext(Dispatchers.IO) {
        var lost = 0
        db.files().downloaded().forEach { f ->
            val path = f.localPath
            val exists = when {
                path == null -> false
                path.startsWith("content://") ->
                    DocumentFile.fromSingleUri(context, Uri.parse(path))?.exists() == true

                else -> File(path).let { it.exists() && it.length() > 0 }
            }
            if (!exists) {
                db.files().setDownloaded(f.sourceId, f.fileId, DownloadState.MISSING, null, 0)
                lost++
            }
        }
        lost
    }

    /**
     * Adopts audiobooks already present in the storage folder.
     *
     * Files are matched to known books by md5 where that's affordable, so a
     * book copied in by hand lines up with the Drive entry for the same book
     * and inherits its position rather than appearing twice.
     */
    suspend fun scanStorageFolder(computeHashes: Boolean = true): Int = withContext(Dispatchers.IO) {
        val treeUri = storageTreeUri()
        val candidates: List<Pair<String, Long>> = if (treeUri != null) {
            val tree = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
            tree.listFiles()
                .filter { it.isFile && it.name?.substringAfterLast('.', "")?.lowercase() in AUDIO_EXT }
                .map { it.uri.toString() to it.length() }
        } else {
            privateDownloadDir().listFiles().orEmpty()
                .filter { it.isFile && it.extension.lowercase() in AUDIO_EXT }
                .map { it.absolutePath to it.length() }
        }
        if (candidates.isEmpty()) return@withContext 0

        val sourceId = LOCAL_SOURCE_ID
        if (db.sources().get(sourceId) == null) {
            db.sources().upsert(
                SourceEntity(
                    id = sourceId,
                    kind = SourceKind.LOCAL,
                    url = treeUri?.toString() ?: privateDownloadDir().absolutePath,
                    label = "Local folder",
                )
            )
        }

        var adopted = 0
        val rows = mutableListOf<BookFileEntity>()

        for ((path, size) in candidates) {
            val name = displayName(path)
            val md5 = if (computeHashes) md5Of(path) else null

            val existingByMd5 = md5?.let { db.files().byMd5(it) }
            val bookKey = existingByMd5?.bookKey ?: BookIdentity.best(
                md5 = md5,
                title = null,
                author = null,
                lengthHint = 0,
                name = name,
                sizeBytes = size,
            )

            if (db.books().get(bookKey) == null) {
                db.books().upsert(
                    BookEntity(
                        bookKey = bookKey,
                        title = BookIdentity.titleFromFilename(name),
                        asin = BookIdentity.extractAsin(name),
                        isbn = BookIdentity.extractIsbn(name),
                    )
                )
                adopted++
            }

            rows += BookFileEntity(
                sourceId = sourceId,
                fileId = path,
                bookKey = bookKey,
                name = name,
                sizeBytes = size,
                md5 = md5,
                mimeType = "audio/x-m4b",
                localPath = path,
                downloadState = DownloadState.DONE,
                downloadedBytes = size,
            )
        }

        db.files().upsertAll(rows)
        db.sources().markSynced(sourceId, System.currentTimeMillis(), rows.size, false, null)
        adopted
    }

    private fun displayName(path: String): String =
        if (path.startsWith("content://")) {
            DocumentFile.fromSingleUri(context, Uri.parse(path))?.name ?: path.substringAfterLast('/')
        } else {
            File(path).name
        }

    /** Hashing 600 MB is not free, so this is only used to resolve identity. */
    private fun md5Of(path: String): String? = runCatching {
        val digest = MessageDigest.getInstance("MD5")
        val stream = if (path.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(path))
        } else {
            File(path).inputStream()
        } ?: return null

        stream.use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private suspend fun settingsRequireWifi(): Boolean = settings.settings.first().wifiOnlyDownloads

    fun onUnmeteredNetwork(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun safeName(name: String): String =
        name.replace(Regex("""[/\\:*?"<>|]"""), "_").take(180)

    companion object {
        private const val TAG = "DownloadRepository"
        private const val PUBLISH_EVERY_BYTES = 2L * 1024 * 1024
        const val LOCAL_SOURCE_ID = "local:storage"
        private val AUDIO_EXT = setOf("m4b", "m4a", "mp3", "mp4", "ogg", "opus")
    }
}
