package com.techhurts.librisinfernem.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.MetaState
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.data.repo.ResumeOptions
import com.techhurts.librisinfernem.data.format.BookFormat
import com.techhurts.librisinfernem.ui.common.CoverImage
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.reader.ShareBook
import java.io.File
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailScreen(
    app: LibrisApp,
    bookKey: String,
    settings: Settings,
    onBack: () -> Unit,
    /** Opens the reader; the argument is the locator to start at, if any. */
    onRead: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val book by remember(bookKey) { app.db.books().observe(bookKey) }
        .collectAsState(initial = null)
    val files by remember(bookKey) { app.library.observeFiles(bookKey) }
        .collectAsState(initial = emptyList())
    val progress by remember(bookKey) { app.positions.observe(bookKey) }
        .collectAsState(initial = null)
    val downloads by app.downloads.progress.collectAsState()

    val toc = remember(book?.tocJson) {
        book?.let { app.scanner.tocOf(it) }.orEmpty()
    }
    val format = remember(book?.format) {
        runCatching { BookFormat.valueOf(book?.format ?: "UNKNOWN") }.getOrDefault(BookFormat.UNKNOWN)
    }
    val localFile = remember(files) {
        files.firstOrNull { it.downloadState == DownloadState.DONE && it.localPath != null }
            ?.localPath?.let { File(it) }?.takeIf { it.exists() }
    }

    var resumeOptions by remember { mutableStateOf<ResumeOptions?>(null) }
    var fixingMatch by remember { mutableStateOf(false) }

    // Opening a book is a good moment to make sure its details are filled in.
    LaunchedEffect(bookKey) {
        if (book?.metadataState == MetaState.LISTING_ONLY) app.scanner.requestPriority(bookKey)
    }

    fun start(locator: String?) {
        resumeOptions = null
        onRead(locator?.takeIf { it.isNotBlank() })
    }

    fun onReadPressed() {
        scope.launch {
            val options = app.positions.resumeOptions(bookKey)
            // The three-way choice is the whole point: never silently guess
            // between picking up where you were and starting again.
            if (settings.askResumeOnOpen && options.hasProgress) {
                resumeOptions = options
            } else {
                start(options.current?.locator)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(book?.title.orEmpty(), maxLines = 1) },
                navigationIcon = {
                    NfIcon(
                        Nf.BACK,
                        size = 20.dp,
                        modifier = Modifier.size(44.dp).clickable(onClick = onBack).padding(12.dp),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(8.dp))

            CoverImage(
                coverPath = book?.coverPath,
                bookKey = bookKey,
                modifier = Modifier.fillMaxWidth(0.55f).aspectRatio(1f),
                cornerRadius = 14.dp,
                glyphSize = 56.dp,
            )

            Spacer(Modifier.height(16.dp))

            Text(
                text = book?.title.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            book?.author?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            book?.series?.let { series ->
                Text(
                    text = series + (book?.seriesIndex?.let { ", book $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
            }
            listOfNotNull(book?.releaseDate, book?.publisher).takeIf { it.isNotEmpty() }?.let {
                Text(
                    text = it.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(16.dp))

            val started = (progress?.progress ?: 0f) > ResumeOptions.MIN_MEANINGFUL_PROGRESS
            progress?.let { p ->
                if (started) {
                    LinearProgressIndicator(
                        progress = { p.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = Format.position(p.progress, book?.pageCount ?: 0, format.isPaged) +
                            " · " + Format.remaining(p.progress, book?.pageCount ?: 0, format.isPaged),
                        style = TimecodeStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }

            if (book?.drmProtected == true) {
                // Said before the button rather than after pressing it: a locked
                // book should look locked, not broken.
                Text(
                    text = "This book is DRM-protected and can only be opened in the app it " +
                        "was bought from.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            Button(
                onClick = { onReadPressed() },
                enabled = book?.drmProtected != true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                NfIcon(Nf.BOOK, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(10.dp))
                Text(if (started) "Continue reading" else "Read")
            }

            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    val file = localFile
                    if (file != null) {
                        ShareBook.share(context, file, book?.title.orEmpty(), files.firstOrNull()?.name)
                    } else {
                        app.downloads.enqueue(bookKey)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                NfIcon(if (localFile != null) Nf.SHARE else Nf.DOWNLOAD, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                // Sharing needs a file; a streamed book has nothing to attach,
                // so the button offers the download that would make it possible.
                Text(if (localFile != null) "Share this ${format.label}" else "Download to share")
            }

            Spacer(Modifier.height(8.dp))

            DownloadControls(
                bookKey = bookKey,
                files = files,
                progress = downloads[bookKey],
                onDownload = { app.downloads.enqueue(bookKey) },
                onCancel = { app.downloads.cancel(bookKey) },
                onDelete = { scope.launch { app.downloads.deleteLocalCopies(bookKey) } },
            )

            Spacer(Modifier.height(20.dp))

            InfoGrid(
                pageCount = book?.pageCount ?: 0,
                paged = format.isPaged,
                formatLabel = format.label,
                sizeBytes = files.maxOfOrNull { it.sizeBytes } ?: 0,
                sourceCount = files.map { it.sourceId }.distinct().size,
                metadataState = book?.metadataState ?: MetaState.LISTING_ONLY,
            )

            book?.description?.takeIf { it.isNotBlank() }?.let { description ->
                Spacer(Modifier.height(20.dp))
                Divider()
                Spacer(Modifier.height(12.dp))
                var expanded by remember { mutableStateOf(false) }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 6,
                    modifier = Modifier.clickable { expanded = !expanded },
                )
                if (!expanded) {
                    Text(
                        text = "Show more",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { expanded = true }.padding(top = 4.dp),
                    )
                }
            }

            if (toc.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Divider()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (toc.size == 1) "1 section" else "${toc.size} sections",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                toc.take(6).forEach { entry ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                    }
                }
                if (toc.size > 6) {
                    Text(
                        text = "…and ${toc.size - 6} more",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Divider()
            Spacer(Modifier.height(8.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            app.positions.markFinished(bookKey, book?.finishedAt == null)
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (book?.finishedAt != null) "Mark unfinished" else "Mark finished")
                }
                OutlinedButton(
                    onClick = { scope.launch { app.positions.clear(bookKey) } },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Clear position")
                }
            }

            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = { fixingMatch = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                NfIcon(Nf.SEARCH, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text("Fix match")
            }
            Text(
                text = "Wrong cover, author or series? Search for the right book and " +
                    "replace what was matched automatically.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(32.dp))
        }
    }

    if (fixingMatch) {
        FixMatchSheet(
            app = app,
            bookKey = bookKey,
            initialQuery = listOfNotNull(book?.title, book?.author).joinToString(" "),
            onApplied = { fixingMatch = false },
            onDismiss = { fixingMatch = false },
        )
    }

    resumeOptions?.let { options ->
        ResumeDialog(
            options = options,
            onResume = { start(it) },
            onStartOver = {
                scope.launch {
                    app.positions.startOver(bookKey, book?.pageCount ?: 0)
                    start(null)
                }
            },
            onDismiss = { resumeOptions = null },
        )
    }
}

@Composable
private fun DownloadControls(
    bookKey: String,
    files: List<com.techhurts.librisinfernem.data.db.BookFileEntity>,
    progress: com.techhurts.librisinfernem.download.DownloadProgress?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val downloaded = files.any { it.downloadState == DownloadState.DONE }
    val missing = files.any { it.downloadState == DownloadState.MISSING }

    when {
        progress != null && progress.state == DownloadState.RUNNING -> {
            Column(Modifier.fillMaxWidth()) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${Format.bytes(progress.downloadedBytes)} of " +
                            Format.bytes(progress.totalBytes),
                        style = TimecodeStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable(onClick = onCancel),
                    )
                }
            }
        }

        downloaded -> OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
            NfIcon(Nf.TRASH, size = 14.dp)
            Spacer(Modifier.width(8.dp))
            Text("Delete download")
        }

        else -> OutlinedButton(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
            NfIcon(if (missing) Nf.WARNING else Nf.DOWNLOAD, size = 14.dp)
            Spacer(Modifier.width(8.dp))
            Text(if (missing) "File missing — download again" else "Download for offline")
        }
    }
}

@Composable
private fun InfoGrid(
    pageCount: Int,
    paged: Boolean,
    formatLabel: String,
    sizeBytes: Long,
    sourceCount: Int,
    metadataState: Int,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        InfoCell(Nf.BOOK, formatLabel, "format")
        InfoCell(
            Nf.LIST,
            if (pageCount > 0) (if (paged) "$pageCount" else "~$pageCount") else "—",
            "pages",
        )
        InfoCell(Nf.DATABASE, Format.bytes(sizeBytes), "size")
        InfoCell(Nf.LINK, "$sourceCount", if (sourceCount == 1) "source" else "sources")
    }

    if (metadataState == MetaState.LISTING_ONLY) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Reading details from the file…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InfoCell(glyph: String, value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        NfIcon(glyph, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
