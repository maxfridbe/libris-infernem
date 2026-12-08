package com.techhurts.librisinfernem.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.techhurts.librisinfernem.ui.theme.AppTheme
import com.techhurts.librisinfernem.ui.theme.DarkMode
import com.techhurts.librisinfernem.ui.reader.PageLayout
import com.techhurts.librisinfernem.ui.reader.ReaderFont
import com.techhurts.librisinfernem.ui.reader.ReaderStyleMode
import com.techhurts.librisinfernem.ui.reader.ReaderTheme
import com.techhurts.librisinfernem.ui.reader.ReaderTypography
import com.techhurts.librisinfernem.ui.reader.TouchGuard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("libris_settings")

/** Everything on the Settings screen, plus a few things the player remembers. */
data class Settings(
    val theme: AppTheme = AppTheme.MIDNIGHT,
    val darkMode: DarkMode = DarkMode.SYSTEM,
    val libraryGrid: Boolean = false,
    /** Sort "The Martian" under M, which also drives the A-Z rail's buckets. */
    val libraryIgnoreLeadingArticles: Boolean = true,

    /** How the page itself looks, independent of the app's chrome theme. */
    val readerTheme: ReaderTheme = ReaderTheme.LIGHT,
    val readerTypography: ReaderTypography = ReaderTypography(),
    /** How much of each book's own styling to keep. */
    val readerStyleMode: ReaderStyleMode = ReaderStyleMode.ENHANCED,
    /**
     * The rule that stops a resting hand from turning pages. Exposed in full
     * because the right numbers depend on the device and the person holding it.
     */
    val touchGuard: TouchGuard.Settings = TouchGuard.Settings(),
    /** Long-press text selection, which a resting thumb also triggers. */
    val allowTextSelection: Boolean = true,
    val keepScreenOnWhileReading: Boolean = true,

    val wifiOnlyDownloads: Boolean = true,
    /** SAF tree URI for downloaded books; null = app-private storage. */
    val storageFolderUri: String? = null,
    val autoDeleteFinished: Boolean = false,

    /** Politeness controls for Drive. Deliberately conservative by default. */
    val driveMinRequestIntervalMs: Long = 350,
    val driveMaxConcurrent: Int = 2,
    val metadataScanEnabled: Boolean = true,
    /** Optional user-supplied Drive API key; the scraped web key is used otherwise. */
    val driveApiKey: String? = null,

    val fetchOnlineMetadata: Boolean = true,
    val askResumeOnOpen: Boolean = true,
)

class SettingsStore(private val context: Context) {

    private object K {
        val theme = stringPreferencesKey("theme")
        val darkMode = stringPreferencesKey("dark_mode")
        val libraryGrid = booleanPreferencesKey("library_grid")
        val ignoreArticles = booleanPreferencesKey("ignore_articles")
        val readerTheme = stringPreferencesKey("reader_theme")
        val styleMode = stringPreferencesKey("reader_style_mode")
        val fontScale = floatPreferencesKey("reader_font_scale")
        val lineHeight = floatPreferencesKey("reader_line_height")
        val margin = intPreferencesKey("reader_margin")
        val justify = booleanPreferencesKey("reader_justify")
        val font = stringPreferencesKey("reader_font")
        val layout = stringPreferencesKey("reader_layout")
        val indent = floatPreferencesKey("reader_indent")
        val paraSpacing = floatPreferencesKey("reader_para_spacing")
        val hyphenate = booleanPreferencesKey("reader_hyphenate")
        val minDwell = longPreferencesKey("guard_min_dwell")
        val maxHold = longPreferencesKey("guard_max_hold")
        val slop = floatPreferencesKey("guard_slop")
        val edgeZone = floatPreferencesKey("guard_edge")
        val textSelect = booleanPreferencesKey("reader_text_select")
        val keepAwake = booleanPreferencesKey("reader_keep_awake")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val storageUri = stringPreferencesKey("storage_uri")
        val autoDelete = booleanPreferencesKey("auto_delete_finished")
        val throttleMs = longPreferencesKey("throttle_ms")
        val concurrent = intPreferencesKey("concurrent")
        val scanEnabled = booleanPreferencesKey("scan_enabled")
        val apiKey = stringPreferencesKey("drive_api_key")
        val onlineMeta = booleanPreferencesKey("online_meta")
        val askResume = booleanPreferencesKey("ask_resume")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        val d = Settings()
        Settings(
            theme = AppTheme.from(p[K.theme]),
            darkMode = DarkMode.from(p[K.darkMode]),
            libraryGrid = p[K.libraryGrid] ?: d.libraryGrid,
            libraryIgnoreLeadingArticles =
                p[K.ignoreArticles] ?: d.libraryIgnoreLeadingArticles,
            readerTheme = ReaderTheme.from(p[K.readerTheme]),
            readerStyleMode = ReaderStyleMode.from(p[K.styleMode]),
            readerTypography = ReaderTypography(
                fontScale = p[K.fontScale] ?: d.readerTypography.fontScale,
                lineHeight = p[K.lineHeight] ?: d.readerTypography.lineHeight,
                marginPercent = p[K.margin] ?: d.readerTypography.marginPercent,
                justify = p[K.justify] ?: d.readerTypography.justify,
                fontFamily = ReaderFont.entries.firstOrNull { it.name == p[K.font] }
                    ?: d.readerTypography.fontFamily,
                layout = PageLayout.from(p[K.layout]),
                paragraphIndentEm = p[K.indent] ?: d.readerTypography.paragraphIndentEm,
                paragraphSpacingEm = p[K.paraSpacing] ?: d.readerTypography.paragraphSpacingEm,
                hyphenate = p[K.hyphenate] ?: d.readerTypography.hyphenate,
            ),
            touchGuard = TouchGuard.Settings(
                minDwellMs = p[K.minDwell] ?: d.touchGuard.minDwellMs,
                maxHoldMs = p[K.maxHold] ?: d.touchGuard.maxHoldMs,
                slopDp = p[K.slop] ?: d.touchGuard.slopDp,
                edgeDeadZoneDp = p[K.edgeZone] ?: d.touchGuard.edgeDeadZoneDp,
            ),
            allowTextSelection = p[K.textSelect] ?: d.allowTextSelection,
            keepScreenOnWhileReading = p[K.keepAwake] ?: d.keepScreenOnWhileReading,
            wifiOnlyDownloads = p[K.wifiOnly] ?: d.wifiOnlyDownloads,
            storageFolderUri = p[K.storageUri],
            autoDeleteFinished = p[K.autoDelete] ?: d.autoDeleteFinished,
            driveMinRequestIntervalMs = p[K.throttleMs] ?: d.driveMinRequestIntervalMs,
            driveMaxConcurrent = p[K.concurrent] ?: d.driveMaxConcurrent,
            metadataScanEnabled = p[K.scanEnabled] ?: d.metadataScanEnabled,
            driveApiKey = p[K.apiKey]?.takeIf { it.isNotBlank() },
            fetchOnlineMetadata = p[K.onlineMeta] ?: d.fetchOnlineMetadata,
            askResumeOnOpen = p[K.askResume] ?: d.askResumeOnOpen,
        )
    }

    suspend fun setTheme(v: AppTheme) = put { it[K.theme] = v.id }
    suspend fun setDarkMode(v: DarkMode) = put { it[K.darkMode] = v.id }
    suspend fun setLibraryGrid(v: Boolean) = put { it[K.libraryGrid] = v }
    suspend fun setIgnoreLeadingArticles(v: Boolean) = put { it[K.ignoreArticles] = v }
    suspend fun setReaderTheme(v: ReaderTheme) = put { it[K.readerTheme] = v.name }

    suspend fun setStyleMode(v: ReaderStyleMode) = put { it[K.styleMode] = v.name }

    suspend fun setTypography(v: ReaderTypography) = put {
        it[K.fontScale] = v.fontScale
        it[K.lineHeight] = v.lineHeight
        it[K.margin] = v.marginPercent
        it[K.justify] = v.justify
        it[K.font] = v.fontFamily.name
        it[K.layout] = v.layout.name
        it[K.indent] = v.paragraphIndentEm
        it[K.paraSpacing] = v.paragraphSpacingEm
        it[K.hyphenate] = v.hyphenate
    }

    suspend fun setTouchGuard(v: TouchGuard.Settings) = put {
        it[K.minDwell] = v.minDwellMs
        it[K.maxHold] = v.maxHoldMs
        it[K.slop] = v.slopDp
        it[K.edgeZone] = v.edgeDeadZoneDp
    }

    suspend fun setAllowTextSelection(v: Boolean) = put { it[K.textSelect] = v }
    suspend fun setKeepScreenOn(v: Boolean) = put { it[K.keepAwake] = v }
    suspend fun setWifiOnly(v: Boolean) = put { it[K.wifiOnly] = v }
    suspend fun setStorageFolder(v: String?) =
        put { if (v == null) it.remove(K.storageUri) else it[K.storageUri] = v }

    suspend fun setAutoDeleteFinished(v: Boolean) = put { it[K.autoDelete] = v }
    suspend fun setThrottleMs(v: Long) = put { it[K.throttleMs] = v }
    suspend fun setConcurrent(v: Int) = put { it[K.concurrent] = v }
    suspend fun setScanEnabled(v: Boolean) = put { it[K.scanEnabled] = v }
    suspend fun setApiKey(v: String?) =
        put { if (v.isNullOrBlank()) it.remove(K.apiKey) else it[K.apiKey] = v }

    suspend fun setOnlineMetadata(v: Boolean) = put { it[K.onlineMeta] = v }
    suspend fun setAskResume(v: Boolean) = put { it[K.askResume] = v }

    private suspend fun put(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }
}
