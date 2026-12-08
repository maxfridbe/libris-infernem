package com.techhurts.librisinfernem

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.data.repo.IncomingBook
import com.techhurts.librisinfernem.ui.LibrisAppRoot
import com.techhurts.librisinfernem.ui.theme.LibrisTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val pendingOpenBook = MutableStateFlow<String?>(null)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as LibrisApp
        // Download progress is a notification; without this it is silently
        // suppressed on Android 13+ and a long PDF fetch looks like a hang.
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(app, intent)

        val settingsFlow = app.settingsStore.settings.stateIn(
            scope = lifecycleScope,
            started = SharingStarted.Eagerly,
            initialValue = Settings(),
        )

        setContent {
            val settings by settingsFlow.collectAsState()
            val openBookKey by pendingOpenBook.collectAsState()
            LibrisTheme(theme = settings.theme, darkMode = settings.darkMode) {
                LibrisAppRoot(
                    app = app,
                    settings = settings,
                    pendingBookKey = openBookKey,
                    onConsumePendingBook = { pendingOpenBook.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(application as LibrisApp, intent)
    }

    private fun handleIncomingIntent(app: LibrisApp, intent: Intent?) {
        val uri = IncomingBook.extractUri(intent) ?: return
        lifecycleScope.launch {
            IncomingBook.import(app, uri)
                .onSuccess { bookKey -> pendingOpenBook.value = bookKey }
                .onFailure { err ->
                    Toast.makeText(
                        this@MainActivity,
                        err.message ?: "Could not open file.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

}
