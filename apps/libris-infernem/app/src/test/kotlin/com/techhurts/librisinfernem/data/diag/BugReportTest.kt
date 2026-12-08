package com.techhurts.librisinfernem.data.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream

class BugReportTest {

    @Test
    fun `filename follows bugreport_yymmddhhss tar gz format`() {
        val name = BugReport.fileName(nowMs = 1_765_200_000_000L)
        assertTrue(
            "unexpected filename: $name",
            Regex("""^bugreport_\d{10}\.tar\.gz$""").matches(name),
        )
    }

    @Test
    fun `writeTarGz produces a valid ustar tar archive inside gzip`() {
        val entries = linkedMapOf(
            "report.txt" to "hello world\n".toByteArray(Charsets.UTF_8),
            "logcat.txt" to ("line\n".repeat(200)).toByteArray(Charsets.UTF_8),
        )
        val out = ByteArrayOutputStream()
        BugReport.writeTarGz(entries, out, mtimeSeconds = 1_700_000_000L)

        val tar = GZIPInputStream(ByteArrayInputStream(out.toByteArray())).use { it.readBytes() }
        assertEquals("tar must be a multiple of 512 bytes", 0, tar.size % 512)

        val extracted = linkedMapOf<String, String>()
        var offset = 0
        while (offset + 512 <= tar.size) {
            val header = tar.copyOfRange(offset, offset + 512)
            if (header.all { it == 0.toByte() }) break

            // Verify ustar magic and header checksum.
            assertEquals("ustar", String(header, 257, 5, Charsets.US_ASCII))
            val storedChecksum = String(header, 148, 8, Charsets.US_ASCII).trim('\u0000', ' ').toInt(8)
            var computed = 0
            for (i in 0 until 512) {
                computed += if (i in 148 until 156) ' '.code else (header[i].toInt() and 0xFF)
            }
            assertEquals("invalid tar header checksum", computed, storedChecksum)

            val name = String(header, 0, 100, Charsets.UTF_8).trimEnd('\u0000')
            val size = String(header, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ').toInt(8)
            offset += 512

            val content = String(tar, offset, size, Charsets.UTF_8)
            extracted[name] = content
            val padded = ((size + 511) / 512) * 512
            offset += padded
        }

        assertEquals(entries.keys, extracted.keys)
        entries.forEach { (name, bytes) ->
            assertEquals(String(bytes, Charsets.UTF_8), extracted[name])
        }
    }

    @Test
    fun `githubIssueUrl points to repository issues with encoded metadata`() {
        val url = BugReport.githubIssueUrl(
            fileName = "bugreport_2612081129.tar.gz",
            version = "26.1208.05",
            device = "Google Pixel",
            errorSummary = "Opening and ending tag mismatch",
        )
        assertTrue(url.startsWith("${BugReport.GITHUB_NEW_ISSUE_URL}?title="))
        assertTrue(url.contains("bugreport_2612081129.tar.gz"))
        assertTrue(url.contains("26.1208.05"))
        assertTrue(url.contains("Opening+and+ending+tag+mismatch"))
    }
}
