package com.techhurts.librisinfernem.ui.reader

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.techhurts.librisinfernem.data.book.MimeTypes
import java.io.File

/**
 * Hands a book to another app.
 *
 * Only a downloaded copy can be shared: a streamed book exists as a Drive file
 * and a handful of cached ranges, and there is nothing on disk to attach. So
 * the button offers to download when it must, rather than being absent or
 * silently doing nothing.
 */
object ShareBook {

    /** Matches the authority declared in the manifest. */
    private fun authority(context: Context) = "${context.packageName}.files"

    fun canShare(file: File?): Boolean = file != null && file.exists() && file.length() > 0

    fun share(context: Context, file: File, title: String, fileName: String? = null) {
        val name = fileName ?: file.name
        val uri = runCatching {
            FileProvider.getUriForFile(context, authority(context), file, name)
        }.getOrElse {
            // Almost always a path outside the paths declared in file_paths.xml,
            // which is a bug rather than something the user can act on.
            Toast.makeText(context, "This file is somewhere the app can't share from.", Toast.LENGTH_LONG).show()
            return
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = MimeTypes.of(name)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra(Intent.EXTRA_SUBJECT, title)
            // Without this the receiving app gets a URI it isn't allowed to open.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newUri(context.contentResolver, title, uri)
        }

        context.startActivity(Intent.createChooser(intent, "Share \"$title\"").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
