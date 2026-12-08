package com.techhurts.librisinfernem.ui.settings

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
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.db.SourceKind
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.library.LibraryState
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    app: LibrisApp,
    state: LibraryState,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sources by state.sources.collectAsState()
    val syncing by state.syncing.collectAsState()
    val settings by app.settingsStore.settings.collectAsState(initial = com.techhurts.librisinfernem.data.prefs.Settings())

    var input by remember { mutableStateOf("") }
    var apiKey by remember(settings.driveApiKey) { mutableStateOf(settings.driveApiKey.orEmpty()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Drive folders") },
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
            Text(
                text = "Paste one or more public Drive folder links — one per line. " +
                    "Libris Infernem lists what's inside without downloading anything.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )

            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                label = { Text("https://drive.google.com/drive/folders/…") },
                minLines = 2,
                maxLines = 5,
            )

            Button(
                onClick = { state.addLinks(input) { added -> if (added > 0) input = "" } },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                enabled = input.isNotBlank(),
            ) {
                NfIcon(Nf.PLUS, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(8.dp))
                Text("Add folder(s)")
            }

            SectionHeader("Folders")

            if (sources.isEmpty()) {
                Text(
                    text = "No sources yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
            }

            sources.forEach { source ->
                SourceRow(
                    label = source.label,
                    subtitle = buildString {
                        append(if (source.kind == SourceKind.LOCAL) "Local folder" else "Drive")
                        append(" · ${source.fileCount} files")
                        source.lastSyncAt?.let { append(" · ${Format.relativeTime(it)}") }
                    },
                    warning = when {
                        source.lastError != null -> "Sync failed: ${source.lastError}"
                        source.truncated ->
                            "Only the first 50 files were visible. Retry to use the full listing."

                        else -> null
                    },
                    syncing = source.id in syncing,
                    onSync = { state.sync(source.id) },
                    onRemove = { state.removeSource(source.id) },
                )
                Divider()
            }

            SectionHeader("Advanced")
            Text(
                text = "Libris Infernem normally uses the same public endpoint the Drive website " +
                    "uses, which needs no key and lists folders in full. Supply your own " +
                    "API key only if that ever stops working.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    scope.launch { app.settingsStore.setApiKey(it) }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                label = { Text("Google Drive API key (optional)") },
                singleLine = true,
            )

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SourceRow(
    label: String,
    subtitle: String,
    warning: String?,
    syncing: Boolean,
    onSync: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    subtitle,
                    style = TimecodeStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NfIcon(
                Nf.REFRESH,
                size = 18.dp,
                tint = if (syncing) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp).clickable(onClick = onSync).padding(11.dp),
            )
            NfIcon(
                Nf.TRASH,
                size = 18.dp,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(40.dp).clickable(onClick = onRemove).padding(11.dp),
            )
        }

        warning?.let {
            Spacer(Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NfIcon(
                        Nf.WARNING, size = 12.dp,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}
