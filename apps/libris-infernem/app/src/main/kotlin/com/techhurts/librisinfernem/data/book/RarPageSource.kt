package com.techhurts.librisinfernem.data.book

import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import com.techhurts.librisinfernem.data.format.ComicArchive
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Pages read out of a CBR.
 *
 * RAR keeps no directory that can be read from the tail, so unlike every other
 * format here a CBR has to be downloaded whole before anything can be learned
 * about it — including how many pages it has.
 */
class RarPageSource private constructor(
    private val archive: Archive,
    private val headers: List<FileHeader>,
) : PageSource {

    /** junrar's Archive is not safe to use from two coroutines at once. */
    private val lock = Mutex()

    override val pageCount: Int get() = headers.size

    override suspend fun page(index: Int, widthPx: Int): ByteArray? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val header = headers.getOrNull(index) ?: return@withLock null
                runCatching {
                    ByteArrayOutputStream(header.fullUnpackSize.toInt().coerceAtLeast(1024)).use {
                        archive.extractFile(header, it)
                        it.toByteArray()
                    }
                }.getOrNull()
            }
        }

    override fun close() {
        runCatching { archive.close() }
    }

    companion object {
        fun open(file: File): RarPageSource {
            val archive = Archive(file)
            val byName = archive.fileHeaders
                .filter { !it.isDirectory }
                .associateBy { it.fileName.replace('\\', '/') }
            // Reuse the comic reader's natural ordering, so "page10" lands after
            // "page2" in a CBR exactly as it does in a CBZ.
            val ordered = ComicArchive.pagesOf(byName.keys.toList()).mapNotNull { byName[it] }
            return RarPageSource(archive, ordered)
        }
    }
}
