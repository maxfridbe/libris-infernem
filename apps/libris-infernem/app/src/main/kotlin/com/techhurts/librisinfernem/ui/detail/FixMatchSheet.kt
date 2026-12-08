package com.techhurts.librisinfernem.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.meta.MetadataCandidate
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle
import kotlinx.coroutines.launch

/**
 * Corrects a book whose automatic match was wrong.
 *
 * Matching is done from an identifier in the filename, which is right most of
 * the time and confidently wrong the rest — a wrong ASIN pulls in someone
 * else's narrator, series and cover. This is the manual override: search by
 * title, or paste the exact ASIN or ISBN, and the chosen record replaces what
 * was guessed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FixMatchSheet(
    app: LibrisApp,
    bookKey: String,
    initialQuery: String,
    onApplied: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<MetadataCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }

    fun runSearch() {
        if (query.isBlank()) return
        searching = true
        searched = true
        scope.launch {
            results = app.scanner.search(query)
            searching = false
        }
    }

    // Open with results for the title already on screen, so the common case
    // needs no typing at all.
    LaunchedEffect(Unit) { runSearch() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Fix match", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            if (searching) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }

        Text(
            text = "Search by title, or paste an Audible ASIN or an ISBN to match exactly.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                label = { Text("Title, author, ASIN or ISBN") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { runSearch() }, enabled = query.isNotBlank() && !searching) {
                NfIcon(Nf.SEARCH, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
            }
        }

        Divider()

        when {
            searching && results.isEmpty() -> Box48("Searching…")

            searched && results.isEmpty() -> Box48("Nothing found. Try the ASIN or ISBN instead.")

            else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(results) { candidate ->
                    CandidateRow(
                        candidate = candidate,
                        applying = applying == candidate.key(),
                        onClick = {
                            applying = candidate.key()
                            scope.launch {
                                val ok = app.scanner.applyMatch(bookKey, candidate)
                                applying = null
                                if (ok) onApplied()
                            }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

private fun MetadataCandidate.key(): String = asin ?: isbn ?: title

@Composable
private fun Box48(text: String) {
    Column(
        Modifier.fillMaxWidth().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CandidateRow(
    candidate: MetadataCandidate,
    applying: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !applying, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = candidate.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (candidate.subtitle.isNotBlank()) {
                Text(
                    text = candidate.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = candidate.source,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                listOfNotNull(candidate.asin, candidate.isbn).firstOrNull()?.let {
                    Text(
                        text = it,
                        style = TimecodeStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        if (applying) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            NfIcon(Nf.CHECK, size = 16.dp, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
