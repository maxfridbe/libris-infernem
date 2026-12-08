package com.techhurts.librisinfernem.testing

import com.techhurts.librisinfernem.data.io.RangeReader

/**
 * A [RangeReader] over a byte array that records every range it served.
 *
 * The record is the point: it lets a test assert that reading a book's
 * metadata touches a few hundred bytes of a large file rather than all of it,
 * which is the property the whole streaming design rests on.
 */
class RecordingRangeReader(private val bytes: ByteArray) : RangeReader {

    val requests = mutableListOf<LongRange>()

    val totalBytesRead: Long
        get() = requests.sumOf { it.last - it.first + 1 }

    override suspend fun read(from: Long, to: Long): ByteArray {
        require(from >= 0) { "negative range start: $from" }
        require(to >= from) { "inverted range: $from..$to" }
        val end = minOf(to, bytes.size - 1L)
        requests += from..end
        return bytes.copyOfRange(from.toInt(), (end + 1).toInt())
    }

    override suspend fun size(): Long = bytes.size.toLong()
}
