package com.techhurts.librisinfernem.data.book

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.techhurts.librisinfernem.data.format.BookFormat
import com.techhurts.librisinfernem.data.format.BookMetadata
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Optional fast path for [PageSource] implementations that already rasterise
 * directly to a [Bitmap], avoiding a wasteful PNG compress/decompress round
 * trip on every page turn.
 */
interface BitmapPageSource : PageSource {
    suspend fun bitmap(index: Int, widthPx: Int): Bitmap?
}

/**
 * PDF rendering, via the renderer built into Android.
 *
 * No third-party engine: `PdfRenderer` has been in the platform since API 21 and
 * does the one thing needed here. The cost is that it wants a real seekable file
 * descriptor, so a PDF has to be downloaded before it can be opened at all —
 * which is why the reader shows download progress for PDFs instead of streaming.
 */
class PdfPageSource private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
) : BitmapPageSource {

    /** PdfRenderer allows exactly one open page at a time, across all threads. */
    private val lock = Mutex()

    override val pageCount: Int get() = renderer.pageCount

    override suspend fun bitmap(index: Int, widthPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            if (index !in 0 until pageCount) return@withContext null
            lock.withLock {
                runCatching {
                    renderer.openPage(index).use { page ->
                        val scale = widthPx.toFloat() / page.width.coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(
                            widthPx.coerceAtLeast(1), height, Bitmap.Config.ARGB_8888,
                        )
                        // Pages are transparent where nothing is drawn; without
                        // this, a page renders as text on black in every theme.
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }.getOrNull()
            }
        }

    override suspend fun page(index: Int, widthPx: Int): ByteArray? =
        withContext(Dispatchers.IO) {
            val rendered = bitmap(index, widthPx) ?: return@withContext null
            try {
                val out = ByteArrayOutputStream()
                rendered.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            } finally {
                rendered.recycle()
            }
        }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
    }

    companion object {
        fun open(file: File): PdfPageSource {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            return PdfPageSource(fd, PdfRenderer(fd))
        }
    }
}

object PdfDocument {

    /**
     * Opens a downloaded PDF, or reports it locked.
     *
     * `PdfRenderer` throws a `SecurityException` for password-protected files,
     * which is the one case worth naming — every other failure is a broken file
     * and is reported as such.
     */
    fun open(file: File, metadata: BookMetadata): OpenBook = try {
        val source = PdfPageSource.open(file)
        OpenBook.Paged(
            metadata = metadata.copy(pageCount = source.pageCount),
            toc = metadata.toc,
            pages = source,
        )
    } catch (e: SecurityException) {
        OpenBook.Locked(metadata, "This PDF is password-protected, so it can't be opened here.")
    } catch (e: Exception) {
        OpenBook.Locked(
            metadata,
            "This PDF couldn't be opened — it may be damaged or only partly downloaded.",
        )
    }

    /**
     * Page count and metadata for a downloaded PDF.
     *
     * The scanner uses this instead of a ranged probe: a PDF keeps its trailer
     * at the end but its object graph anywhere, so there is no cheap read that
     * gives a reliable page count. Local files get the real answer; remote ones
     * stay at zero pages until downloaded, which the library shows honestly.
     */
    fun probeLocal(file: File): BookMetadata? = runCatching {
        PdfPageSource.open(file).use { source ->
            BookMetadata(
                format = BookFormat.PDF,
                pageCount = source.pageCount,
                bytesRead = 0,
            )
        }
    }.getOrNull()

    private inline fun <T> PdfPageSource.use(block: (PdfPageSource) -> T): T =
        try { block(this) } finally { close() }
}
