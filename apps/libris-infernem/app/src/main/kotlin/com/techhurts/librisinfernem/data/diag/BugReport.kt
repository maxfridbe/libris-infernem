package com.techhurts.librisinfernem.data.diag

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.prefs.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPOutputStream

/** Context attached to a bug report so diagnostics explain what the user was doing. */
data class BugReportContext(
    val source: String,
    val errorSummary: String? = null,
    val bookTitle: String? = null,
    val bookFormat: String? = null,
    val unit: Int? = null,
    val unitCount: Int? = null,
)

/**
 * Builds a self-contained `bugreport_yymmddhhss.tar.gz` diagnostic archive that
 * the user can share right away or save for later.
 *
 * Writes standard POSIX ustar tar headers wrapped in gzip with zero external
 * dependencies, and excludes secrets (such as a custom Drive API key) and book
 * contents.
 */
object BugReport {

    const val GITHUB_NEW_ISSUE_URL = "https://github.com/maxfridbe/libris-infernem/issues/new"

    fun fileName(nowMs: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyMMddHHss", Locale.US)
        return "bugreport_${fmt.format(Date(nowMs))}.tar.gz"
    }

    fun githubIssueUrl(
        fileName: String,
        version: String,
        device: String,
        errorSummary: String? = null,
    ): String {
        val title = if (!errorSummary.isNullOrBlank()) {
            "Reader markup error ($version)"
        } else {
            "Bug report ($version)"
        }
        val body = buildString {
            appendLine("## Environment")
            appendLine("- App version: `$version`")
            appendLine("- Device: $device")
            appendLine("- Archive: `$fileName` *(please attach the saved `.tar.gz` file below)*")
            if (!errorSummary.isNullOrBlank()) {
                appendLine()
                appendLine("## Error")
                appendLine("```")
                appendLine(errorSummary.take(400))
                appendLine("```")
            }
            appendLine()
            appendLine("## What happened")
            appendLine("<!-- Describe what you were doing when the issue occurred -->")
        }
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return "$GITHUB_NEW_ISSUE_URL?title=${enc(title)}&body=${enc(body)}"
    }

    fun openGitHubIssue(context: Context, file: File, errorSummary: String? = null) {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        val device = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"
        val url = githubIssueUrl(file.name, version, device, errorSummary)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "No browser found to open GitHub.", Toast.LENGTH_LONG).show()
        }
    }

    suspend fun create(
        app: LibrisApp,
        settings: Settings,
        bugContext: BugReportContext,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(app.filesDir, "bugreports").apply { mkdirs() }
        val file = File(dir, fileName())

        val pkgInfo = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0)
        }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = pkgInfo?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
        } ?: 0L

        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val throttle = app.throttle.stats.value
        val scan = app.scanner.progress.value

        val reportText = buildString {
            appendLine("Libris Infernem Bug Report")
            appendLine("==========================")
            appendLine("Timestamp (UTC): ${isoFmt.format(Date())}")
            appendLine("Package: ${app.packageName}")
            appendLine("Version: $versionName ($versionCode)")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("Source: ${bugContext.source}")
            bugContext.bookTitle?.let { appendLine("Book: $it (${bugContext.bookFormat ?: "unknown"})") }
            if (bugContext.unit != null && bugContext.unitCount != null) {
                appendLine("Unit: ${bugContext.unit + 1} / ${bugContext.unitCount}")
            }
            bugContext.errorSummary?.takeIf { it.isNotBlank() }?.let {
                appendLine()
                appendLine("Error:")
                appendLine(it)
            }
            appendLine()
            appendLine("Drive activity:")
            appendLine("  requests=${throttle.requests} retries=${throttle.retries} rejections=${throttle.rejections} cooldownMs=${throttle.cooldownRemainingMs}")
            appendLine("Scanner:")
            appendLine("  done=${scan.done} bytesRead=${scan.bytesRead}")
        }

        val settingsText = buildString {
            appendLine("theme=${settings.theme.id}")
            appendLine("darkMode=${settings.darkMode.id}")
            appendLine("libraryGrid=${settings.libraryGrid}")
            appendLine("readerTheme=${settings.readerTheme.name}")
            appendLine("readerStyleMode=${settings.readerStyleMode.name}")
            appendLine("layout=${settings.readerTypography.layout.name}")
            appendLine("fontFamily=${settings.readerTypography.fontFamily.name}")
            appendLine("fontScale=${settings.readerTypography.fontScale}")
            appendLine("lineHeight=${settings.readerTypography.lineHeight}")
            appendLine("marginPercent=${settings.readerTypography.marginPercent}")
            appendLine("justify=${settings.readerTypography.justify}")
            appendLine("allowTextSelection=${settings.allowTextSelection}")
            appendLine("keepScreenOnWhileReading=${settings.keepScreenOnWhileReading}")
            appendLine("customDriveApiKeySet=${!settings.driveApiKey.isNullOrBlank()}")
        }

        val logcatText = captureLogcat()

        val entries = linkedMapOf(
            "report.txt" to reportText.toByteArray(Charsets.UTF_8),
            "settings.txt" to settingsText.toByteArray(Charsets.UTF_8),
            "logcat.txt" to logcatText.toByteArray(Charsets.UTF_8),
        )

        file.outputStream().buffered().use { out ->
            writeTarGz(entries, out)
        }
        file
    }

    fun share(context: Context, file: File) {
        val authority = "${context.packageName}.files"
        val uri = runCatching {
            FileProvider.getUriForFile(context, authority, file, file.name)
        }.getOrElse {
            Toast.makeText(context, "Could not prepare bug report for sharing.", Toast.LENGTH_LONG).show()
            return
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gzip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Libris Infernem bug report (${file.name})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        }

        context.startActivity(Intent.createChooser(intent, "Share bug report").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun captureLogcat(): String = runCatching {
        val process = ProcessBuilder("logcat", "-d", "-t", "500")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        output.ifBlank { "(logcat empty)" }
    }.getOrElse { "(logcat unavailable: ${it.message})" }

    /**
     * Writes [entries] as a standard POSIX ustar `.tar.gz` archive to [out].
     */
    internal fun writeTarGz(
        entries: Map<String, ByteArray>,
        out: OutputStream,
        mtimeSeconds: Long = System.currentTimeMillis() / 1000L,
    ) {
        GZIPOutputStream(out).use { gz ->
            entries.forEach { (name, data) ->
                val header = tarHeader(name, data.size.toLong(), mtimeSeconds)
                gz.write(header)
                gz.write(data)
                val remainder = data.size % 512
                if (remainder != 0) {
                    gz.write(ByteArray(512 - remainder))
                }
            }
            // End-of-archive marker: two 512-byte zero blocks.
            gz.write(ByteArray(1024))
        }
    }

    private fun tarHeader(name: String, size: Long, mtimeSeconds: Long): ByteArray {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))

        putAscii(header, 100, "0000644\u0000")
        putAscii(header, 108, "0000000\u0000")
        putAscii(header, 116, "0000000\u0000")
        putAscii(header, 124, String.format(Locale.US, "%011o\u0000", size))
        putAscii(header, 136, String.format(Locale.US, "%011o\u0000", mtimeSeconds))
        // Checksum field is filled with spaces while computing checksum.
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = '0'.code.toByte() // regular file
        putAscii(header, 257, "ustar\u0000")
        putAscii(header, 263, "00")

        var checksum = 0
        for (b in header) checksum += (b.toInt() and 0xFF)
        putAscii(header, 148, String.format(Locale.US, "%06o\u0000 ", checksum))
        return header
    }

    private fun putAscii(dest: ByteArray, offset: Int, text: String) {
        for (i in text.indices) {
            dest[offset + i] = text[i].code.toByte()
        }
    }
}
