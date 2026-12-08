package com.techhurts.librisinfernem.data.book

import com.techhurts.librisinfernem.data.db.BookFileEntity
import com.techhurts.librisinfernem.data.drive.DriveClient
import com.techhurts.librisinfernem.data.drive.Lane
import com.techhurts.librisinfernem.data.drive.lane
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

/**
 * Fetches a whole book into the cache, reporting progress as it goes.
 *
 * Separate from `DownloadRepository` on purpose. That one is a queue with a
 * foreground service and a notification, because a download is a thing the user
 * asked for and expects to survive leaving the app. This is the opposite: it
 * runs only while the reader is open and waiting, and if the reader goes away
 * the fetch goes with it.
 *
 * Resumable, because a 100 MB comic on a phone connection will not always
 * arrive in one piece and starting again from zero each time is not an option.
 */
class BookFetcher(
    private val http: OkHttpClient,
    private val drive: DriveClient,
    private val cache: BookCache,
) {

    /** Bytes fetched so far, and the total when the server has said what it is. */
    data class Progress(val fetched: Long, val total: Long) {
        val fraction: Float get() = if (total > 0) (fetched.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    /**
     * Returns a local copy of [file], fetching it if the cache hasn't got one.
     *
     * @param onProgress called on the IO dispatcher as bytes arrive; the reader
     *   throttles its own updates, so this is not rate-limited here.
     */
    suspend fun fetch(
        bookKey: String,
        file: BookFileEntity,
        onProgress: (Progress) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        cache.existing(bookKey, file.name)?.let { cached ->
            // Already here: mark it read so eviction counts it as recent.
            cache.touch(cached)
            return@withContext cached
        }

        // The listing that reported this key may have been days ago; without it
        // Drive answers a legacy file with its sign-in page.
        drive.rememberResourceKey(file.fileId, file.resourceKey)

        val target = cache.fileFor(bookKey, file.name)
        val partial = File(target.parentFile, target.name + ".part")
        var have = if (partial.isFile) partial.length() else 0L
        val expected = file.sizeBytes

        // A partial larger than the file itself is a leftover from a different
        // version of the book; starting over is the only sound answer.
        if (expected > 0 && have >= expected) {
            partial.delete()
            have = 0
        }

        val request = Request.Builder()
            .url(drive.downloadUrl(file.fileId))
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            // Somebody is watching a progress bar. Untagged this would default
            // to the scanning lane, where it would queue behind background work
            // and stop dead for the length of a cooldown the scan provoked.
            .lane(Lane.READING)
            .build()

        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("couldn't fetch this book — the server said HTTP ${response.code}")
            }

            // Drive answers with a page rather than a file for anything it
            // won't serve anonymously, at HTTP 200. Saving that as the book is
            // how a "download" ends up as a megabyte of HTML no reader can open.
            val contentType = response.header("Content-Type").orEmpty()
            if (contentType.startsWith("text/html")) {
                partial.delete()
                throw IOException(
                    "Drive returned a web page instead of the file. The link may have expired, " +
                        "or the file may need to be opened once in a browser."
                )
            }

            // A 200 to a ranged request means the range was ignored, so
            // whatever is already on disk is meaningless.
            if (have > 0 && response.code == 200) {
                partial.delete()
                have = 0
            }

            val body = response.body ?: throw IOException("the server sent nothing")
            val total = when {
                expected > 0 -> expected
                else -> body.contentLength().takeIf { it > 0 }?.plus(have) ?: -1L
            }

            var written = have
            onProgress(Progress(written, total))

            body.byteStream().use { input ->
                java.io.FileOutputStream(partial, have > 0).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        // Leaving the reader cancels the fetch; the partial
                        // stays and the next attempt picks it up.
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        written += n
                        onProgress(Progress(written, total))
                    }
                    output.fd.sync()
                }
            }

            // A stream can end early — a dropped connection looks exactly like
            // a clean finish to `read`. Keeping the partial means the next
            // attempt resumes rather than starting again.
            if (total > 0 && written < total) {
                throw IOException("the connection dropped partway through; try again to resume")
            }
        }

        if (!partial.renameTo(target)) {
            partial.copyTo(target, overwrite = true)
            partial.delete()
        }
        cache.touch(target)

        // Making room happens after the fetch, not before: evicting to fit a
        // book that then fails to arrive would throw away a good copy for
        // nothing.
        cache.evict()
        target
    }

    private companion object {
        const val BUFFER_BYTES = 256 * 1024
    }
}
