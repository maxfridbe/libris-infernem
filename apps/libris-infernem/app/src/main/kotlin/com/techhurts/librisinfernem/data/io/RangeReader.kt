package com.techhurts.librisinfernem.data.io

import android.content.ContentResolver
import android.net.Uri
import com.techhurts.librisinfernem.data.drive.DriveClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Random access to a file's bytes, wherever it lives. The M4B parser only ever
 * talks to this, so identical parsing code serves a 600 MB file on Drive and a
 * downloaded copy on disk.
 */
interface RangeReader {
    /** Inclusive of both ends, mirroring HTTP Range semantics. */
    suspend fun read(from: Long, to: Long): ByteArray
    suspend fun size(): Long
}

class DriveRangeReader(
    private val client: DriveClient,
    private val fileId: String,
    private val knownSize: Long = -1,
) : RangeReader {
    private var cachedSize = knownSize

    override suspend fun read(from: Long, to: Long): ByteArray = client.readRange(fileId, from, to)

    override suspend fun size(): Long {
        if (cachedSize <= 0) cachedSize = client.contentLength(fileId)
        return cachedSize
    }
}

class LocalFileRangeReader(private val file: File) : RangeReader {
    override suspend fun read(from: Long, to: Long): ByteArray = withContext(Dispatchers.IO) {
        RandomAccessFile(file, "r").use { raf ->
            val len = (to - from + 1).toInt().coerceAtMost(MAX_CHUNK)
            val buf = ByteArray(len)
            raf.seek(from)
            raf.readFully(buf)
            buf
        }
    }

    override suspend fun size(): Long = file.length()
}

/** For files the user picked through the storage-access framework. */
class UriRangeReader(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : RangeReader {
    override suspend fun read(from: Long, to: Long): ByteArray = withContext(Dispatchers.IO) {
        resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            android.system.Os.lseek(pfd.fileDescriptor, from, android.system.OsConstants.SEEK_SET)
            val len = (to - from + 1).toInt().coerceAtMost(MAX_CHUNK)
            val buf = ByteArray(len)
            var read = 0
            java.io.FileInputStream(pfd.fileDescriptor).use { fis ->
                while (read < len) {
                    val n = fis.read(buf, read, len - read)
                    if (n <= 0) break
                    read += n
                }
            }
            if (read == len) buf else buf.copyOf(read)
        } ?: throw IOException("cannot open $uri")
    }

    override suspend fun size(): Long = withContext(Dispatchers.IO) {
        resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    }
}

private const val MAX_CHUNK = 8 * 1024 * 1024
