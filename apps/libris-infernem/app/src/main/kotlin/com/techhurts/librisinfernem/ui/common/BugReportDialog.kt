package com.techhurts.librisinfernem.ui.common

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.data.diag.BugReport
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Dialog shown once a `bugreport_yymmddhhss.tar.gz` archive has been written,
 * letting the user share it immediately or save a copy somewhere they pick.
 */
@Composable
fun BugReportDialog(
    file: File,
    errorSummary: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val savePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { src -> src.copyTo(out) }
                    } ?: error("Could not open destination")
                }.isSuccess
            }
            val msg = if (saved) "Saved ${file.name}" else "Could not save bug report."
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bug report ready") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${file.name} (${Format.bytes(file.length())})",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Includes app version, device info, non-sensitive settings, and recent logs. Book text and API keys are never included.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            BugReport.share(context, file)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        NfIcon(Nf.SHARE, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                    OutlinedButton(
                        onClick = { savePicker.launch(file.name) },
                        modifier = Modifier.weight(1f),
                    ) {
                        NfIcon(Nf.DOWNLOAD, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Save")
                    }
                }
                OutlinedButton(
                    onClick = { BugReport.openGitHubIssue(context, file, errorSummary) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NfIcon(Nf.LINK, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Open GitHub issue")
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
