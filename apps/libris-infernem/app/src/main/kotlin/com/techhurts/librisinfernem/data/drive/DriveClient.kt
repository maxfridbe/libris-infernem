package com.techhurts.librisinfernem.data.drive

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

data class DriveFile(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String?,
    /** Present on the API path; this is what makes cross-link matching exact. */
    val md5: String?,
    /**
     * Required to read anything shared before 2021, and reported per file
     * rather than per folder. Without it Drive answers a listing with nothing
     * and a download with its sign-in page.
     */
    val resourceKey: String? = null,
)

data class DriveListing(
    val files: List<DriveFile>,
    /** True when we fell back to HTML scraping and could only see the first page. */
    val truncated: Boolean,
)

/**
 * Read-only access to public Drive folders, with no user sign-in and no API key
 * of the user's own.
 *
 * Listing uses the same endpoint the Drive web client uses
 * (`clients6.google.com/drive/v2beta`), authenticated with the web key that
 * Drive embeds in its own folder pages. The key is scraped at runtime rather
 * than hardcoded so that a rotation on Google's side heals itself. If that path
 * fails, we fall back to parsing the file list embedded in the folder HTML,
 * which works without any key but only ever shows the first ~50 entries.
 */
class DriveClient(
    private val http: OkHttpClient,
    private val throttle: DriveThrottle,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var cachedWebKey: String? = null

    /** Set from Settings; takes precedence over the scraped web key when present. */
    @Volatile
    var userApiKey: String? = null

    /**
     * Resource keys for legacy folders and their files.
     *
     * Anything shared before 2021 carries one. Google added them to close a
     * hole where a guessed file ID was enough to read a "anyone with the link"
     * file, and since then those items are unreadable without the key — the API
     * answers 200 with an empty listing rather than an error, which looks
     * exactly like an empty folder. Keys are carried in a header, not the URL.
     */
    private val resourceKeys = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun rememberResourceKey(id: String, key: String?) {
        if (!key.isNullOrBlank()) resourceKeys[id] = key
    }

    fun resourceKeyOf(id: String): String? = resourceKeys[id]

    // ---- URL helpers -------------------------------------------------------

    /**
     * The resource key a legacy share link carries, if any.
     *
     * Modern links have none, and that is not a problem — only pre-2021 items
     * need one.
     */
    fun parseResourceKey(url: String): String? =
        RESOURCE_KEY.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /** Accepts folder links in any of the shapes Drive hands out. */
    fun parseFolderId(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        FOLDER_PATTERNS.forEach { re ->
            re.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        }
        // A bare id pasted on its own.
        if (trimmed.matches(Regex("[A-Za-z0-9_-]{19,}"))) return trimmed
        return null
    }

    /**
     * The direct media URL. `confirm=t` short-circuits the virus-scan
     * interstitial that Drive shows for anything over ~100 MB — without it the
     * server returns an HTML page and ignores `Range` entirely.
     */
    fun downloadUrl(fileId: String): String = buildString {
        append("https://drive.usercontent.google.com/download?id=").append(fileId)
        append("&export=download&confirm=t")
        // On the download host the key goes in the query rather than a header.
        resourceKeys[fileId]?.let { append("&resourcekey=").append(enc(it)) }
    }

    // ---- Listing -----------------------------------------------------------

    /**
     * Lists a folder in full, trying each candidate key against the real query.
     *
     * Several API keys are embedded in a Drive page and only one is accepted
     * for anonymous listing — but the others don't all fail loudly. Some answer
     * 200 with an empty result, which is indistinguishable from success unless
     * you look at what came back. So rather than probing keys and trusting the
     * first that doesn't error, this runs the actual listing and keeps the
     * first key that returns something.
     */
    suspend fun listFolder(folderId: String): DriveListing = withContext(Dispatchers.IO) {
        val candidates = buildList {
            userApiKey?.let { add(it) }
            cachedWebKey?.let { add(it) }
            addAll(scrapeKeys(folderId))
        }.distinct()

        for (key in candidates) {
            val files = try {
                listViaApi(folderId, key)
            } catch (e: Exception) {
                Log.w(TAG, "listing with key ${key.take(12)}… failed", e)
                continue
            }
            if (files.isNotEmpty()) {
                Log.i(TAG, "listed ${files.size} files via API for $folderId")
                cachedWebKey = key
                return@withContext DriveListing(files, truncated = false)
            }
            Log.i(TAG, "key ${key.take(12)}… returned nothing; trying the next")
        }

        // Every key came up empty: fall back to the file list embedded in the
        // folder page, which needs no key but only shows the first page.
        val scraped = listViaHtml(folderId)
        Log.i(TAG, "fell back to HTML listing for $folderId: ${scraped.size} files")
        if (cachedWebKey != null) cachedWebKey = null
        DriveListing(scraped, truncated = scraped.isNotEmpty())
    }

    /** Paginates fully; returns every file in the folder. */
    private fun listViaApi(folderId: String, key: String): List<DriveFile> {
        val out = mutableListOf<DriveFile>()
        var pageToken: String? = null
        var pages = 0

        do {
            val url = StringBuilder("https://clients6.google.com/drive/v2beta/files?")
                .append("q=").append(enc("trashed = false and '$folderId' in parents"))
                .append("&fields=").append(enc("nextPageToken,items(id,title,fileSize,mimeType,md5Checksum,resourceKey)"))
                .append("&maxResults=1000")
                .append("&supportsTeamDrives=true")
                .append("&includeItemsFromAllDrives=true")
                .append("&key=").append(enc(key))
                .apply { pageToken?.let { append("&pageToken=").append(enc(it)) } }
                .toString()

            val body = get(url, resourceKeyHeaderFor(folderId))
                ?: throw IOException("empty listing response")
            val root = json.parseToJsonElement(body).jsonObject
            root["error"]?.let { throw IOException("drive error: $it") }

            root["items"]?.jsonArray?.forEach { item ->
                val o = item.jsonObject
                val id = o.str("id") ?: return@forEach
                val name = o.str("title") ?: return@forEach
                // Each file carries its own key; the folder's does not cover it.
                rememberResourceKey(id, o.str("resourceKey"))
                out += DriveFile(
                    id = id,
                    name = name,
                    sizeBytes = o.str("fileSize")?.toLongOrNull() ?: 0L,
                    mimeType = o.str("mimeType"),
                    md5 = o.str("md5Checksum"),
                    resourceKey = o.str("resourceKey"),
                )
            }
            pageToken = root.str("nextPageToken")
            pages++
        } while (pageToken != null && pages < MAX_PAGES)

        return out
    }

    /**
     * Fallback: Drive embeds the first page of the listing in the folder page
     * as a hex-escaped JSON array. No key needed, but no pagination either.
     */
    private fun listViaHtml(folderId: String): List<DriveFile> {
        val html = get("https://drive.google.com/drive/folders/$folderId") ?: return emptyList()
        val raw = IVD.find(html)?.groupValues?.get(1) ?: return emptyList()
        val decoded = unescapeJs(raw)
        val root = runCatching { json.parseToJsonElement(decoded) }.getOrNull() ?: return emptyList()
        val entries = (root as? JsonArray)?.getOrNull(0) as? JsonArray ?: return emptyList()

        return entries.mapNotNull { e ->
            val a = e as? JsonArray ?: return@mapNotNull null
            val id = (a.getOrNull(0) as? JsonPrimitive)?.contentOrNull() ?: return@mapNotNull null
            val name = (a.getOrNull(2) as? JsonPrimitive)?.contentOrNull() ?: return@mapNotNull null
            val mime = (a.getOrNull(3) as? JsonPrimitive)?.contentOrNull()
            // Index 13 carries the byte size in this (undocumented) layout.
            val size = (a.getOrNull(13) as? JsonPrimitive)?.contentOrNull()?.toLongOrNull() ?: 0L
            DriveFile(id = id, name = name, sizeBytes = size, mimeType = mime, md5 = null)
        }
    }

    /**
     * Every API key embedded in the folder's own page.
     *
     * It must be *this* folder's page: it is public, so it can be fetched
     * without being signed in. A generic Drive URL such as `/drive/folders/root`
     * redirects an anonymous client to a sign-in page, whose keys are not
     * authorised for anonymous listing.
     */
    /**
     * Reads the web API keys out of the folder's own page.
     *
     * The resource key has to be on this URL too. A legacy folder fetched
     * without it still answers 200, but with the page for an item you can't
     * see — which carries a different, smaller set of keys, and the listing
     * then comes back empty for a reason nothing in the response explains.
     */
    private fun scrapeKeys(folderId: String): List<String> = try {
        val url = buildString {
            append("https://drive.google.com/drive/folders/").append(folderId)
            resourceKeys[folderId]?.let { append("?resourcekey=").append(enc(it)) }
        }
        val html = get(url)
        if (html == null) {
            emptyList()
        } else {
            API_KEY.findAll(html).map { it.value }.distinct().toList()
                .also { Log.i(TAG, "scraped ${it.size} candidate keys") }
        }
    } catch (e: Exception) {
        Log.w(TAG, "could not scrape keys from the folder page", e)
        emptyList()
    }

    // ---- Ranged reads ------------------------------------------------------

    /**
     * Reads exactly [from]..[to] inclusive. This is the primitive the M4B
     * parser is built on: it never asks for more than the bytes it needs.
     */
    suspend fun readRange(fileId: String, from: Long, to: Long): ByteArray =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(downloadUrl(fileId))
                .header("Range", "bytes=$from-$to")
                .lane(Lane.SCANNING)
                .build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("range read failed: HTTP ${resp.code}")
                val ct = resp.header("Content-Type").orEmpty()
                if (ct.startsWith("text/html")) {
                    throw IOException("got the interstitial page instead of bytes")
                }
                resp.body?.bytes() ?: throw IOException("empty range response")
            }
        }

    /** Total size, from the Content-Range of a one-byte probe. */
    suspend fun contentLength(fileId: String): Long = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(downloadUrl(fileId))
            .header("Range", "bytes=0-0")
            .lane(Lane.SCANNING)
            .build()
        http.newCall(request).execute().use { resp ->
            val cr = resp.header("Content-Range") ?: return@use -1L
            cr.substringAfter('/').toLongOrNull() ?: -1L
        }
    }

    private fun get(url: String, resourceKeyHeader: String? = null): String? {
        val request = Request.Builder()
            .url(url)
            // Several of the scraped keys are referer-restricted and answer 403
            // to a request with no Referer at all. Claiming the page these keys
            // were taken from is both accurate and what makes them usable.
            .header("Referer", "https://drive.google.com/")
            .apply { resourceKeyHeader?.let { header(RESOURCE_KEY_HEADER, it) } }
            .lane(Lane.SCANNING)
            .build()
        return http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }

    /**
     * The header value for one id, in Drive's `id/key` form.
     *
     * Returns null when nothing is known, so a modern folder sends no header at
     * all rather than an empty one.
     */
    internal fun resourceKeyHeaderFor(vararg ids: String): String? {
        val pairs = ids.mapNotNull { id -> resourceKeys[id]?.let { "$id/$it" } }
        return pairs.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    companion object {
        private const val TAG = "DriveClient"
        private const val MAX_PAGES = 60

        private val FOLDER_PATTERNS = listOf(
            Regex("""/folders/([A-Za-z0-9_-]{19,})"""),
            Regex("""[?&]id=([A-Za-z0-9_-]{19,})"""),
            Regex("""/drive/u/\d+/folders/([A-Za-z0-9_-]{19,})"""),
        )
        private val IVD = Regex("""_DRIVE_ivd'\]\s*=\s*'([^']+)'""")
        private val API_KEY = Regex("""AIza[A-Za-z0-9_-]{35}""")
        private val RESOURCE_KEY = Regex("""[?&]resourcekey=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)

        /** Drive's header for passing resource keys, one `id/key` pair per item. */
        internal const val RESOURCE_KEY_HEADER = "X-Goog-Drive-Resource-Keys"

        private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

        /** Decodes the \xNN / \uNNNN escaping Drive uses for the embedded blob. */
        internal fun unescapeJs(s: String): String {
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c != '\\' || i + 1 >= s.length) {
                    sb.append(c)
                    i++
                    continue
                }
                // Hex escapes carry a payload; the rest are single-character.
                val hexDigits = when (s[i + 1]) {
                    'x' -> 2
                    'u' -> 4
                    else -> 0
                }
                if (hexDigits > 0) {
                    val end = i + 2 + hexDigits
                    val code = if (end <= s.length) s.substring(i + 2, end).toIntOrNull(16) else null
                    if (code != null) {
                        sb.append(code.toChar())
                        i = end
                    } else {
                        sb.append(c)
                        i++
                    }
                    continue
                }
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    '"' -> sb.append('"')
                    '\'' -> sb.append('\'')
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    'b' -> sb.append('\b')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            }
            return sb.toString()
        }
    }
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull()

private fun JsonPrimitive.contentOrNull(): String? =
    if (this is JsonNull) null else content.takeIf { it != "null" }
