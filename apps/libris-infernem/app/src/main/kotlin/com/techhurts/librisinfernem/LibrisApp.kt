package com.techhurts.librisinfernem

import android.app.Application
import android.util.Log
import com.techhurts.librisinfernem.data.backup.BackupManager
import com.techhurts.librisinfernem.data.book.BookCache
import com.techhurts.librisinfernem.data.book.BookFetcher
import com.techhurts.librisinfernem.data.db.LibrisDatabase
import com.techhurts.librisinfernem.data.drive.DriveClient
import com.techhurts.librisinfernem.data.drive.DriveThrottle
import com.techhurts.librisinfernem.data.drive.DriveThrottleInterceptor
import com.techhurts.librisinfernem.data.meta.MetadataClient
import com.techhurts.librisinfernem.data.prefs.SettingsStore
import com.techhurts.librisinfernem.data.repo.LibraryRepository
import com.techhurts.librisinfernem.data.repo.MetadataScanner
import com.techhurts.librisinfernem.data.repo.PositionRepository
import com.techhurts.librisinfernem.download.DownloadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The object graph, assembled by hand.
 *
 * Small enough that a DI framework would cost more than it saves, and being
 * explicit here makes the one structurally important decision visible: a single
 * [OkHttpClient] carries every Drive request, so the throttle applies to
 * metadata scanning, downloads and audio streaming alike rather than each
 * having its own idea of how hard to push.
 */
class LibrisApp : Application() {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val throttle by lazy { DriveThrottle() }

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(DriveThrottleInterceptor(throttle))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
            .build()
    }

    val db by lazy { LibrisDatabase.build(this) }
    val settingsStore by lazy { SettingsStore(this) }
    val drive by lazy { DriveClient(httpClient, throttle) }
    val metadataClient by lazy { MetadataClient(httpClient) }
    val library by lazy { LibraryRepository(this, db, drive) }
    val positions by lazy { PositionRepository(db) }
    val downloads by lazy { DownloadRepository(this, db, drive, httpClient, settingsStore) }
    val bookCache by lazy { BookCache(this) }
    val bookFetcher by lazy { BookFetcher(httpClient, drive, bookCache) }
    val backup by lazy { BackupManager(db, settingsStore) { library.coverFile(it) } }
    val scanner by lazy { MetadataScanner(db, drive, metadataClient, library, scope) }

    private companion object {
        const val TAG = "LibrisApp"
    }

    override fun onCreate() {
        super.onCreate()

        // The cache looks after itself. Doing it on launch rather than on a
        // schedule keeps it to one pass at a moment when nothing is waiting,
        // and means a device that never opens the app never runs anything.
        scope.launch {
            val result = runCatching { bookCache.evict() }.getOrNull()
            if (result != null && !result.isEmpty) {
                Log.i(
                    TAG,
                    "cache: dropped ${result.expiredFiles} stale and " +
                        "${result.evictedFiles} over the limit, freeing ${result.freedBytes} bytes",
                )
            }
        }

        // Settings are the single source of truth for how politely we behave;
        // pushing them into the throttle here means a change in the UI takes
        // effect on the very next request.
        scope.launch {
            settingsStore.settings.collectLatest { settings ->
                throttle.minIntervalMs = settings.driveMinRequestIntervalMs
                throttle.maxConcurrent = settings.driveMaxConcurrent
                drive.userApiKey = settings.driveApiKey
                scanner.settings = settings
                if (settings.metadataScanEnabled) scanner.start()
            }
        }

        // A file the user deleted from the storage folder should quietly revert
        // to streaming rather than failing when they press play.
        scope.launch {
            runCatching { downloads.verifyLocalFiles() }
        }
    }
}
