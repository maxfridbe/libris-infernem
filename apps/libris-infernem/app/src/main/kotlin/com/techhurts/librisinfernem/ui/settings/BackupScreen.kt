package com.techhurts.librisinfernem.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.backup.ExportOptions
import com.techhurts.librisinfernem.data.backup.ImportOptions
import com.techhurts.librisinfernem.data.backup.ImportReport
import com.techhurts.librisinfernem.data.backup.LibrisBackup
import com.techhurts.librisinfernem.data.backup.MergeMode
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import kotlinx.coroutines.launch

/**
 * Backup and restore.
 *
 * The merge options exist because a restore is usually not onto a blank device:
 * you already have positions here, and the backup has positions too. Rather
 * than picking a rule for you, all of them are offered — and whichever side
 * loses is preserved as history rather than discarded.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(app: LibrisApp, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var exportOptions by remember { mutableStateOf(ExportOptions()) }
    var pending by remember { mutableStateOf<LibrisBackup?>(null) }
    var options by remember { mutableStateOf(ImportOptions()) }
    var report by remember { mutableStateOf<ImportReport?>(null) }
    var syncingAfterImport by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val exportFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = app.backup.export(
                    device = android.os.Build.MODEL,
                    options = exportOptions,
                )
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(json.toByteArray())
                }
            }.onSuccess { message = "Backup written" }
                .onFailure { message = "Export failed: ${it.message}" }
        }
    }

    val importFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                app.backup.parse(text).getOrThrow()
            }.onSuccess { pending = it; report = null }
                .onFailure { message = "Could not read that file: ${it.message}" }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup & restore") },
                navigationIcon = {
                    NfIcon(
                        Nf.BACK, size = 20.dp,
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
                .verticalScroll(rememberScrollState()),
        ) {
            SectionHeader("Export")
            Text(
                text = "Writes a JSON file with your settings, folder links, listening " +
                    "positions, history and bookmarks. Positions are stored by content " +
                    "hash, so they still find the right book on a device whose library " +
                    "came from different links.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            CheckRow(
                "Book details already read from your files",
                exportOptions.includeBooks,
            ) { exportOptions = exportOptions.copy(includeBooks = it) }
            Text(
                text = "Titles, authors, narrators, series, descriptions and chapter " +
                    "lists. Including these means a restored device never has to read " +
                    "those files again.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 56.dp, end = 20.dp, bottom = 4.dp),
            )
            CheckRow("Cover art (much larger file)", exportOptions.includeCovers) {
                exportOptions = exportOptions.copy(includeCovers = it)
            }
            Button(
                onClick = {
                    val stamp = java.text.SimpleDateFormat(
                        "yyyy-MM-dd", java.util.Locale.US,
                    ).format(java.util.Date())
                    exportFile.launch("libris-backup-$stamp.json")
                },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                NfIcon(Nf.UPLOAD, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(8.dp))
                Text("Export backup")
            }

            SectionHeader("Import")
            OutlinedButton(
                onClick = { importFile.launch(arrayOf("application/json", "text/plain", "*/*")) },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                NfIcon(Nf.DOWNLOAD, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text("Choose backup file")
            }

            pending?.let { backup ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "Backup from ${backup.device ?: "unknown device"}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = listOf(
                                plural(backup.books.size, "book"),
                                plural(backup.positions.size, "position"),
                                plural(backup.history.size, "history entry", "history entries"),
                                plural(backup.bookmarks.size, "bookmark"),
                                plural(backup.sources.size, "folder"),
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = com.techhurts.librisinfernem.ui.common.Format.relativeTime(backup.exportedAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                SectionHeader("What to import")
                CheckRow("Settings", options.importSettings) {
                    options = options.copy(importSettings = it)
                }
                CheckRow("Drive folder links", options.importSources) {
                    options = options.copy(importSources = it)
                }
                CheckRow("Book details and chapters", options.importBooks) {
                    options = options.copy(importBooks = it)
                }
                CheckRow("Listening positions", options.importPositions) {
                    options = options.copy(importPositions = it)
                }
                CheckRow("Position history", options.importHistory) {
                    options = options.copy(importHistory = it)
                }
                CheckRow("Bookmarks", options.importBookmarks) {
                    options = options.copy(importBookmarks = it)
                }

                SectionHeader("When a book has a position on both sides")
                MergeMode.entries.forEach { mode ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { options = options.copy(mergeMode = mode) }
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = options.mergeMode == mode,
                            onClick = { options = options.copy(mergeMode = mode) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(mode.label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                mode.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Button(onClick = {
                        scope.launch {
                            report = app.backup.import(backup, options)
                            pending = null
                            // Restored links mean nothing until their folders
                            // are listed, so the matches are pulled in right
                            // away rather than waiting for a manual refresh.
                            if (options.importSources || options.importBooks) {
                                syncingAfterImport = true
                                app.library.syncAll()
                                syncingAfterImport = false
                            }
                        }
                    }) {
                        NfIcon(Nf.CHECK, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text("Import")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { pending = null }) { Text("Cancel") }
                }
            }

            if (syncingAfterImport) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Listing your folders so the restored books appear…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            report?.let { r ->
                Spacer(Modifier.height(8.dp))
                Divider()
                SectionHeader("Result")
                if (r.error != null) {
                    StatRow("Failed", r.error, warn = true)
                } else {
                    StatRow("Book details restored", "${r.booksRestored}")
                    StatRow("Covers restored", "${r.coversRestored}")
                    StatRow("Positions applied", "${r.positionsApplied}")
                    StatRow("Positions skipped", "${r.positionsSkipped}")
                    StatRow("History entries added", "${r.historyAdded}")
                    StatRow("Bookmarks added", "${r.bookmarksAdded}")
                    StatRow("Folders added", "${r.sourcesAdded}")
                    StatRow("Settings applied", if (r.settingsApplied) "yes" else "no")
                }
            }

            message?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

/** "1 folder" / "2 folders", so a summary never reads as machine output. */
internal fun plural(count: Int, singular: String, plural: String = singular + "s"): String =
    "$count " + if (count == 1) singular else plural

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = onChange)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
