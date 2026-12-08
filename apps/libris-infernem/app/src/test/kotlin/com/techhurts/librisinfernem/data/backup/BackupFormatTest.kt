package com.techhurts.librisinfernem.data.backup

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The backup file is the only thing standing between a reinstall and losing
 * every listening position, so the format is checked for round-tripping and
 * for tolerating files written by other versions.
 */
class BackupFormatTest {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun sample() = LibrisBackup(
        exportedAt = 1_700_000_000_000,
        device = "Pixel 8",
        settings = BackupSettings(
            theme = "nord",
            darkMode = "dark",
            libraryGrid = true,
            readerTheme = "EASY",
            fontScale = 1.25f,
            lineHeight = 1.8f,
            marginPercent = 10,
            justify = true,
            readerFont = "SANS",
            layout = "TWO_COLUMN",
            paragraphIndentEm = 1.2f,
            paragraphSpacingEm = 0f,
            hyphenate = true,
            guardMinDwellMs = 80,
            guardMaxHoldMs = 500,
            guardSlopDp = 14f,
            guardEdgeDeadZoneDp = 28f,
            allowTextSelection = false,
            keepScreenOnWhileReading = true,
            wifiOnlyDownloads = true,
            autoDeleteFinished = false,
            driveMinRequestIntervalMs = 350,
            driveMaxConcurrent = 2,
            metadataScanEnabled = true,
            fetchOnlineMetadata = true,
            askResumeOnOpen = true,
        ),
        sources = listOf(
            BackupSource("1OATRMWGphqWeuhdR1lwSc_WI9jles2gl", 0, "https://drive…", "Ebooks"),
        ),
        books = listOf(
            BackupBook(
                bookKey = "md5:8dc15b6300ee9c5fd6e336109918cc02",
                title = "Ancillary Justice",
                author = "Ann Leckie",
                series = "Imperial Radch",
                seriesIndex = "1",
                description = "On a remote, icy planet…",
                publisher = "Orbit",
                releaseDate = "2013-10-01",
                genres = "Science Fiction",
                asin = "B00GM47LLO",
                isbn = "9781478926733",
                pageCount = 432,
                format = "EPUB",
                tocJson = """[{"title":"Chapter 1","locator":"0:0","depth":0}]""",
                metadataState = 2,
                coverColor = -0x552200,
                finished = false,
            ),
        ),
        positions = listOf(
            BackupPosition(
                bookKey = "md5:8dc15b6300ee9c5fd6e336109918cc02",
                locator = "12:4300",
                progress = 0.42f,
                pageCount = 432,
                updatedAt = 1_699_000_000_000,
                title = "Supernova Era",
                author = "Cixin Liu",
            ),
        ),
        history = listOf(
            BackupHistory(
                bookKey = "md5:8dc15b6300ee9c5fd6e336109918cc02",
                locator = "4:120",
                progress = 0.11f,
                chapterTitle = "Chapter 4",
                sourceLabel = "Ebooks",
                deviceLabel = "Pixel 8",
                createdAt = 1_698_000_000_000,
            ),
        ),
        bookmarks = listOf(
            BackupBookmark(
                bookKey = "md5:8dc15b6300ee9c5fd6e336109918cc02",
                locator = "7:900",
                progress = 0.2f,
                note = "the bit about the ants",
                chapterTitle = "Chapter 7",
                createdAt = 1_698_500_000_000,
            ),
        ),
        finishedBooks = listOf("md5:aaaa"),
    )

    @Test
    fun `round-trips without losing anything`() {
        val encoded = json.encodeToString(LibrisBackup.serializer(), sample())
        val decoded = json.decodeFromString(LibrisBackup.serializer(), encoded)

        assertEquals(sample(), decoded)
    }

    @Test
    fun `positions survive the round trip exactly`() {
        val encoded = json.encodeToString(LibrisBackup.serializer(), sample())
        val decoded = json.decodeFromString(LibrisBackup.serializer(), encoded)

        val position = decoded.positions.single()
        assertEquals("md5:8dc15b6300ee9c5fd6e336109918cc02", position.bookKey)
        assertEquals("12:4300", position.locator)
        assertEquals(0.42f, position.progress, 0.001f)
    }

    @Test
    fun `is identified by a format marker and version`() {
        val backup = sample()
        assertEquals("libris-backup", backup.format)
        assertEquals(3, backup.version)

        val encoded = json.encodeToString(LibrisBackup.serializer(), backup)
        assertTrue(encoded.contains("libris-backup"))
    }

    // ---- scanned metadata --------------------------------------------------

    @Test
    fun `carries the metadata that scanning produced`() {
        val encoded = json.encodeToString(LibrisBackup.serializer(), sample())
        val decoded = json.decodeFromString(LibrisBackup.serializer(), encoded)

        val book = decoded.books.single()
        assertEquals("Ancillary Justice", book.title)
        assertEquals("Ann Leckie", book.author)
        assertEquals("Imperial Radch", book.series)
        assertEquals("B00GM47LLO", book.asin)
        assertEquals(432, book.pageCount)
        assertEquals("EPUB", book.format)
        // The contents ride along verbatim, so they needn't be re-read.
        assertTrue(book.tocJson!!.contains("Chapter 1"))
    }

    @Test
    fun `book metadata round-trips`() {
        val encoded = json.encodeToString(LibrisBackup.serializer(), sample())
        val decoded = json.decodeFromString(LibrisBackup.serializer(), encoded)
        assertEquals(sample().books, decoded.books)
    }

    @Test
    fun `cover art is omitted by default and carried when asked for`() {
        val withoutArt = sample().books.single()
        assertEquals(null, withoutArt.coverBase64)

        val withArt = withoutArt.copy(coverBase64 = "/9j/4AAQSkZJRg==")
        val decoded = json.decodeFromString(
            LibrisBackup.serializer(),
            json.encodeToString(LibrisBackup.serializer(), sample().copy(books = listOf(withArt))),
        )
        assertEquals("/9j/4AAQSkZJRg==", decoded.books.single().coverBase64)
    }

    @Test
    fun `export options default to metadata without artwork`() {
        val options = ExportOptions()
        assertTrue(options.includeBooks)
        // Artwork would multiply the file size, so it is opt-in.
        assertTrue(!options.includeCovers)
    }

    @Test
    fun `a version 1 backup with no books still imports`() {
        val v1 = """
            {
              "format": "libris-backup",
              "version": 1,
              "exportedAt": 1700000000000,
              "positions": [
                {"bookKey":"md5:abc","locator":"3:120","progress":0.25,"updatedAt":5}
              ]
            }
        """.trimIndent()

        val decoded = json.decodeFromString(LibrisBackup.serializer(), v1)

        assertTrue(decoded.books.isEmpty())
        assertEquals(1, decoded.positions.size)
    }

    @Test
    fun `tolerates unknown fields from a newer version`() {
        val encoded = json.encodeToString(LibrisBackup.serializer(), sample())
        val withExtra = encoded.replaceFirst("{", """{"somethingNew": 42,""")

        val decoded = json.decodeFromString(LibrisBackup.serializer(), withExtra)

        assertEquals(1, decoded.positions.size)
    }

    @Test
    fun `accepts a minimal backup with only positions`() {
        val minimal = """
            {
              "format": "libris-backup",
              "version": 1,
              "exportedAt": 1700000000000,
              "positions": [
                {"bookKey":"md5:abc","locator":"3:120","progress":0.25,"updatedAt":5}
              ]
            }
        """.trimIndent()

        val decoded = json.decodeFromString(LibrisBackup.serializer(), minimal)

        assertEquals(1, decoded.positions.size)
        assertEquals("3:120", decoded.positions[0].locator)
        // Everything omitted falls back to a sensible default.
        assertEquals(0, decoded.positions[0].pageCount)
        assertTrue(decoded.sources.isEmpty())
        assertTrue(decoded.bookmarks.isEmpty())
    }

    @Test
    fun `content-hash keys make a backup portable between devices`() {
        // The key carries no device, folder or file id, which is what lets a
        // restored position find the same book behind a different Drive link.
        val key = sample().positions.single().bookKey
        assertTrue(key.startsWith("md5:"))
        assertTrue(!key.contains("/"))
        assertTrue(!key.contains("drive"))
    }

    @Test
    fun `counts read as English rather than machine output`() {
        assertEquals("1 folder", com.techhurts.librisinfernem.ui.settings.plural(1, "folder"))
        assertEquals("2 folders", com.techhurts.librisinfernem.ui.settings.plural(2, "folder"))
        assertEquals("0 folders", com.techhurts.librisinfernem.ui.settings.plural(0, "folder"))
        assertEquals(
            "1 history entry",
            com.techhurts.librisinfernem.ui.settings.plural(1, "history entry", "history entries"),
        )
        assertEquals(
            "3 history entries",
            com.techhurts.librisinfernem.ui.settings.plural(3, "history entry", "history entries"),
        )
    }

    @Test
    fun `import options default to the safe merge`() {
        val options = ImportOptions()
        assertEquals(MergeMode.KEEP_NEWEST, options.mergeMode)
        assertTrue(options.importPositions)
    }

    @Test
    fun `an import report starts empty`() {
        val report = ImportReport()
        assertEquals(0, report.positionsApplied)
        assertEquals(null, report.error)
    }

    @Test
    fun `settings survive the round trip`() {
        val encoded = json.encodeToString(LibrisBackup.serializer(), sample())
        val decoded = json.decodeFromString(LibrisBackup.serializer(), encoded)

        assertNotNull(decoded.settings)
        assertEquals("nord", decoded.settings!!.theme)
        assertEquals("EASY", decoded.settings!!.readerTheme)
        assertEquals(1.25f, decoded.settings!!.fontScale, 0.001f)
        // The touch guard is the settings block most worth carrying between
        // devices: it is tuned to how a person holds a tablet, not to a device.
        assertEquals(500L, decoded.settings!!.guardMaxHoldMs)
        // Page style travels with the backup: it is a considered choice, and
        // re-making it on a new device is exactly the tedium a backup exists
        // to prevent.
        assertEquals("TWO_COLUMN", decoded.settings!!.layout)
        assertEquals(1.2f, decoded.settings!!.paragraphIndentEm, 0.001f)
        assertEquals(28f, decoded.settings!!.guardEdgeDeadZoneDp, 0.001f)
    }
}
