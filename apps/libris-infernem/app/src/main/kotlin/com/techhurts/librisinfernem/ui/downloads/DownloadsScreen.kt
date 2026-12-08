package com.techhurts.librisinfernem.ui.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.ui.common.CoverImage
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.library.LibraryState
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    app: LibrisApp,
    state: LibraryState,
    onOpenBook: (String) -> Unit,
    onOpenStorage: () -> Unit,
) {
    val active by app.downloads.progress.collectAsState()
    val rows by state.rows.collectAsState()
    val downloaded = rows.filter { it.downloadState == DownloadState.DONE }
    val missing = rows.filter { it.downloadState == DownloadState.MISSING }

    Scaffold(
        // The tab bar below is reserved by the outer Scaffold.
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                actions = {
                    NfIcon(
                        Nf.FOLDER,
                        size = 20.dp,
                        modifier = Modifier
                            .size(44.dp)
                            .clickable(onClick = onOpenStorage)
                            .padding(12.dp),
                    )
                },
            )
        },
    ) { padding ->
        if (active.isEmpty() && downloaded.isEmpty() && missing.isEmpty()) {
            Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                NfIcon(Nf.CLOUD_DOWNLOAD, size = 48.dp, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                Text("Nothing downloaded", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Books stream on demand without downloading. Download one from " +
                        "its detail page to keep it offline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@Scaffold
        }

        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            if (active.isNotEmpty()) {
                item { Header("In progress") }
                items(active.values.toList(), key = { it.bookKey }) { progress ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenBook(progress.bookKey) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                progress.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${Format.bytes(progress.downloadedBytes)} / " +
                                    Format.bytes(progress.totalBytes) +
                                    (progress.error?.let { " · $it" } ?: ""),
                                style = TimecodeStyle,
                                color = if (progress.error != null) {
                                    MaterialTheme.colorScheme.error
                                } else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        NfIcon(
                            Nf.CLOSE,
                            size = 16.dp,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .size(40.dp)
                                .clickable { state.cancelDownload(progress.bookKey) }
                                .padding(12.dp),
                        )
                    }
                }
            }

            if (missing.isNotEmpty()) {
                item { Header("Missing files") }
                item {
                    Text(
                        text = "These were downloaded but are no longer in your storage " +
                            "folder. They stream normally; download again to restore them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                items(missing, key = { "missing_" + it.bookKey }) { row ->
                    DownloadedRow(
                        title = row.title,
                        subtitle = "File missing",
                        coverPath = row.coverPath,
                        bookKey = row.bookKey,
                        warn = true,
                        onClick = { onOpenBook(row.bookKey) },
                        onAction = { state.download(row.bookKey) },
                        actionGlyph = Nf.DOWNLOAD,
                    )
                }
            }

            if (downloaded.isNotEmpty()) {
                item { Header("On this device (${downloaded.size})") }
                items(downloaded, key = { it.bookKey }) { row ->
                    DownloadedRow(
                        title = row.title,
                        subtitle = listOfNotNull(
                            row.author,
                            row.sizeBytes?.let { Format.bytes(it) },
                        ).joinToString(" · "),
                        coverPath = row.coverPath,
                        bookKey = row.bookKey,
                        warn = false,
                        onClick = { onOpenBook(row.bookKey) },
                        onAction = { state.deleteDownload(row.bookKey) },
                        actionGlyph = Nf.TRASH,
                    )
                }
            }

            item {
                Spacer(Modifier.height(16.dp))
                OutlinedButton(
                    onClick = { state.scanStorageFolder() },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) {
                    NfIcon(Nf.REFRESH, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Rescan storage folder")
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Column {
        Spacer(Modifier.height(12.dp))
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Divider()
    }
}

@Composable
private fun DownloadedRow(
    title: String,
    subtitle: String,
    coverPath: String?,
    bookKey: String,
    warn: Boolean,
    onClick: () -> Unit,
    onAction: () -> Unit,
    actionGlyph: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            coverPath = coverPath,
            bookKey = bookKey,
            modifier = Modifier.size(44.dp),
            cornerRadius = 6.dp,
            glyphSize = 18.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = TimecodeStyle,
                color = if (warn) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        NfIcon(
            actionGlyph,
            size = 16.dp,
            tint = if (warn) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(40.dp).clickable(onClick = onAction).padding(12.dp),
        )
    }
}
