package com.techhurts.librisinfernem.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(
    app: LibrisApp,
    settings: Settings,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var cachedBytes by remember { mutableStateOf(0L) }
    var cachedCount by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        cachedBytes = app.bookCache.usedBytes()
        cachedCount = app.bookCache.count()
    }

    // Persisting the permission is what lets the folder still be readable after
    // a reboot; without it the tree URI silently stops working.
    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            scope.launch {
                app.settingsStore.setStorageFolder(uri.toString())
                val adopted = app.downloads.scanStorageFolder()
                message = if (adopted > 0) {
                    "Added $adopted book(s) already in that folder"
                } else {
                    "Folder set. No existing audiobooks found in it."
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Storage & downloads") },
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
            SectionHeader("Download folder")
            Text(
                text = settings.storageFolderUri
                    ?: "${app.downloads.privateDownloadDir().absolutePath} (app storage)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text(
                text = "Downloads are saved as ordinary .m4b files here, so you can copy or " +
                    "delete them yourself. Any audiobook already in this folder is added to " +
                    "your library, and matched to the same book on Drive so it keeps its place.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )

            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Button(onClick = { pickFolder.launch(null) }) {
                    NfIcon(Nf.FOLDER, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Choose folder")
                }
                Spacer(Modifier.width(8.dp))
                if (settings.storageFolderUri != null) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            app.settingsStore.setStorageFolder(null)
                            message = "Reverted to app storage"
                        }
                    }) { Text("Reset") }
                }
            }

            Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                OutlinedButton(onClick = {
                    scope.launch {
                        val adopted = app.downloads.scanStorageFolder()
                        val lost = app.downloads.verifyLocalFiles()
                        message = "Added $adopted, $lost missing file(s) reverted to streaming"
                    }
                }) {
                    NfIcon(Nf.REFRESH, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Rescan folder")
                }
            }

            SectionHeader("Reading cache")
            Text(
                text = "Opening a book pulls the whole file down first, so pages turn at the " +
                    "speed of the device rather than the network. These copies are the app's, " +
                    "not yours: they clear themselves after a month unread, and when the cache " +
                    "grows past its limit the least recently read go first. Books you download " +
                    "for offline are never cached and never cleared.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            StatRow("Cached books", "$cachedCount")
            StatRow("Cache size", Format.bytes(cachedBytes))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val freed = app.bookCache.clear()
                            cachedBytes = app.bookCache.usedBytes()
                            cachedCount = app.bookCache.count()
                            message = "Cleared ${Format.bytes(freed)}"
                        }
                    },
                    enabled = cachedCount > 0,
                    modifier = Modifier.weight(1f),
                ) {
                    NfIcon(Nf.TRASH, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Clear cache")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val result = app.bookCache.evict()
                            cachedBytes = app.bookCache.usedBytes()
                            cachedCount = app.bookCache.count()
                            message = if (result.isEmpty) {
                                "Nothing old enough to clear"
                            } else {
                                "Freed ${Format.bytes(result.freedBytes)}"
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    NfIcon(Nf.CLOCK, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Clear old")
                }
            }

            SectionHeader("Download behaviour")
            Text(
                text = "EPUB, MOBI and CBZ books stream — they open on the first page without " +
                    "downloading. PDF and CBR can't be read a piece at a time, so opening one " +
                    "downloads it first.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            SwitchRow(
                glyph = Nf.CLOUD_DOWNLOAD,
                title = "Wi-Fi only",
                subtitle = "Wait for an unmetered network before downloading",
                checked = settings.wifiOnlyDownloads,
                onChange = { scope.launch { app.settingsStore.setWifiOnly(it) } },
            )
            SwitchRow(
                glyph = Nf.TRASH,
                title = "Delete when finished",
                subtitle = "Free the audio once a book is complete (position is kept)",
                checked = settings.autoDeleteFinished,
                onChange = { scope.launch { app.settingsStore.setAutoDeleteFinished(it) } },
            )

            message?.let {
                Spacer(Modifier.height(16.dp))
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
