package com.techhurts.librisinfernem.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.detail.BookDetailScreen
import com.techhurts.librisinfernem.ui.downloads.DownloadsScreen
import com.techhurts.librisinfernem.ui.library.LibraryScreen
import com.techhurts.librisinfernem.ui.library.LibraryState
import com.techhurts.librisinfernem.ui.reader.PageStyleScreen
import com.techhurts.librisinfernem.ui.reader.ReaderScreen
import com.techhurts.librisinfernem.ui.settings.BackupScreen
import com.techhurts.librisinfernem.ui.settings.SettingsScreen
import com.techhurts.librisinfernem.ui.settings.SourcesScreen
import com.techhurts.librisinfernem.ui.settings.StorageScreen
import com.techhurts.librisinfernem.ui.settings.ThemePickerScreen
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import kotlinx.coroutines.launch

object Routes {
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val READER = "read/{key}?at={at}"
    const val BOOK = "book/{key}"
    const val READING = "settings/reading"
    const val THEME = "settings/theme"
    const val SOURCES = "settings/sources"
    const val STORAGE = "settings/storage"
    const val BACKUP = "settings/backup"

    fun book(key: String) = "book/" + encode(key)

    /** @param at an optional starting locator, chosen by the resume dialog. */
    fun read(key: String, at: String? = null) =
        "read/" + encode(key) + "?at=" + encode(at.orEmpty())

    private fun encode(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
}

private data class Tab(val route: String, val glyph: String, val label: String)

private val TABS = listOf(
    Tab(Routes.LIBRARY, Nf.BOOK, "Library"),
    Tab(Routes.DOWNLOADS, Nf.DOWNLOAD, "Downloads"),
    Tab(Routes.SETTINGS, Nf.SETTINGS, "Settings"),
)

@Composable
fun LibrisAppRoot(
    app: LibrisApp,
    settings: Settings,
    pendingBookKey: String? = null,
    onConsumePendingBook: () -> Unit = {},
) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val libraryState = remember { LibraryState(app, scope) }

    LaunchedEffect(pendingBookKey) {
        val key = pendingBookKey ?: return@LaunchedEffect
        onConsumePendingBook()
        nav.navigate(Routes.read(key)) {
            launchSingleTop = true
        }
    }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    // The reader is a full-screen experience; the chrome would only get in its
    // way, and an open book should be the whole page.
    val showChrome = route in setOf(Routes.LIBRARY, Routes.DOWNLOADS, Routes.SETTINGS)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // Insets are left to the inner screens. Consuming them here as well
        // would reserve the status and navigation bars twice, which is what
        // leaves a dead strip between a list and the tab bar.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = showChrome,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                Column {
                    NavigationBar {
                        TABS.forEach { tab ->
                            NavigationBarItem(
                                selected = route == tab.route,
                                onClick = {
                                    nav.navigate(tab.route) {
                                        popUpTo(Routes.LIBRARY) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { NfIcon(tab.glyph) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Routes.LIBRARY,
            // Full-screen destinations draw under the system bars themselves.
            modifier = if (showChrome) Modifier.padding(padding) else Modifier,
        ) {
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    state = libraryState,
                    settings = settings,
                    onOpenBook = { nav.navigate(Routes.book(it)) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpenSources = { nav.navigate(Routes.SOURCES) },
                )
            }

            composable(Routes.DOWNLOADS) {
                DownloadsScreen(
                    app = app,
                    state = libraryState,
                    onOpenBook = { nav.navigate(Routes.book(it)) },
                    onOpenStorage = { nav.navigate(Routes.STORAGE) },
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    app = app,
                    settings = settings,
                    onRefetchMetadata = libraryState::refetchOnlineMetadata,
                    onOpenTheme = { nav.navigate(Routes.THEME) },
                    onOpenSources = { nav.navigate(Routes.SOURCES) },
                    onOpenStorage = { nav.navigate(Routes.STORAGE) },
                    onOpenBackup = { nav.navigate(Routes.BACKUP) },
                    onOpenReading = { nav.navigate(Routes.READING) },
                )
            }

            composable(Routes.THEME) {
                ThemePickerScreen(app = app, settings = settings, onBack = { nav.popBackStack() })
            }
            composable(Routes.SOURCES) {
                SourcesScreen(app = app, state = libraryState, onBack = { nav.popBackStack() })
            }
            composable(Routes.STORAGE) {
                StorageScreen(app = app, settings = settings, onBack = { nav.popBackStack() })
            }
            composable(Routes.BACKUP) {
                BackupScreen(app = app, onBack = { nav.popBackStack() })
            }
            composable(Routes.READING) {
                PageStyleScreen(
                    settings = settings,
                    onTypographyChange = { scope.launch { app.settingsStore.setTypography(it) } },
                    onThemeChange = { scope.launch { app.settingsStore.setReaderTheme(it) } },
                    onStyleModeChange = { scope.launch { app.settingsStore.setStyleMode(it) } },
                    onGuardChange = { scope.launch { app.settingsStore.setTouchGuard(it) } },
                    onAllowTextSelection = {
                        scope.launch { app.settingsStore.setAllowTextSelection(it) }
                    },
                    onKeepScreenOn = { scope.launch { app.settingsStore.setKeepScreenOn(it) } },
                    onBack = { nav.popBackStack() },
                )
            }

            composable(Routes.BOOK) { backStackEntry ->
                val key = backStackEntry.arguments?.getString("key").orEmpty()
                    .let { java.net.URLDecoder.decode(it, "UTF-8") }
                BookDetailScreen(
                    app = app,
                    bookKey = key,
                    settings = settings,
                    onBack = { nav.popBackStack() },
                    onRead = { at -> nav.navigate(Routes.read(key, at)) },
                )
            }

            composable(
                Routes.READER,
                arguments = listOf(
                    navArgument("key") { type = NavType.StringType },
                    navArgument("at") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStackEntry ->
                val key = backStackEntry.arguments?.getString("key").orEmpty()
                    .let { java.net.URLDecoder.decode(it, "UTF-8") }
                val at = backStackEntry.arguments?.getString("at").orEmpty()
                    .let { java.net.URLDecoder.decode(it, "UTF-8") }
                    .takeIf { it.isNotBlank() }
                ReaderScreen(
                    bookKey = key,
                    startLocator = at,
                    settings = settings,
                    onBack = { nav.popBackStack() },
                    onOpenReadingSettings = { nav.navigate(Routes.READING) },
                    onDownload = { app.downloads.enqueue(key) },
                )
            }
        }
    }
}
