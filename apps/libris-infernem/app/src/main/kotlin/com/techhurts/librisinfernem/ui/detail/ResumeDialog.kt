package com.techhurts.librisinfernem.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.data.db.PositionHistoryEntity
import com.techhurts.librisinfernem.data.repo.ResumeOptions
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle

/**
 * Asked before a book opens, whenever it already has a position.
 *
 * The three choices are always offered rather than guessed at: resume, start
 * over, or pick from the full history — which is where a position recorded
 * against a different link, or on another device via a restored backup, shows
 * up with its own label.
 */
@Composable
fun ResumeDialog(
    options: ResumeOptions,
    /** The locator to open at. */
    onResume: (String) -> Unit,
    onStartOver: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showHistory by remember { mutableStateOf(false) }
    val current = options.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (options.isEffectivelyFinished) "You've finished this book" else "Resume?")
        },
        text = {
            Column {
                if (current != null) {
                    Text(
                        // The section first, because it is the part that stays
                        // true: a locator is a document and an offset inside
                        // it, and reflowing cannot move it. A page number can
                        // only be quoted for a book that really has pages.
                        text = listOfNotNull(
                            options.sectionTitle,
                            Format.position(
                                current.progress,
                                options.pageCount,
                                paged = options.isPaged,
                            ),
                        ).joinToString(" · ", prefix = "Last read "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = Format.relativeTime(current.updatedAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (showHistory) {
                    Spacer(Modifier.height(12.dp))
                    Divider()
                    if (options.history.isEmpty()) {
                        Text(
                            text = "No earlier positions recorded",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = 260.dp)) {
                            items(options.history) { entry ->
                                HistoryRow(entry, options.pageCount, options.isPaged) {
                                    onResume(entry.locator)
                                }
                            }
                        }
                    }
                } else if (options.history.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showHistory = true }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NfIcon(Nf.HISTORY, size = 14.dp, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Show all ${options.history.size} previous positions",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (current != null) {
                TextButton(onClick = { onResume(current.locator) }) {
                    Text("Resume")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onStartOver) { Text("Start over") }
        },
    )
}

@Composable
private fun HistoryRow(
    entry: PositionHistoryEntity,
    pageCount: Int,
    isPaged: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = Format.position(entry.progress, pageCount, paged = isPaged),
                style = TimecodeStyle,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = listOfNotNull(
                    entry.chapterTitle,
                    entry.sourceLabel,
                    entry.deviceLabel,
                    Format.relativeTime(entry.createdAt),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        NfIcon(Nf.BOOK, size = 12.dp, tint = MaterialTheme.colorScheme.primary)
    }
}
