package com.techhurts.librisinfernem.data.meta

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/** Extra detail pulled from the internet, layered on top of the embedded tags. */
data class OnlineMetadata(
    val title: String? = null,
    val subtitle: String? = null,
    val authors: List<String> = emptyList(),
    val description: String? = null,
    val publisher: String? = null,
    val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    val coverUrl: String? = null,
    val isbn: String? = null,
    val asin: String? = null,
    val series: String? = null,
    val seriesPosition: String? = null,
    val pageCount: Int? = null,
    val subjects: List<String> = emptyList(),
)

/** One possible match offered when correcting a book by hand. */
data class MetadataCandidate(
    val source: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val year: String? = null,
    val asin: String? = null,
    val isbn: String? = null,
    val coverUrl: String? = null,
    val publisher: String? = null,
) {
    val subtitle: String
        get() = listOfNotNull(
            authors.joinToString(", ").takeIf { it.isNotBlank() },
            publisher,
            year,
        ).joinToString(" · ")
}

/**
 * Online metadata lookup, keyed off whatever identifier a file carries.
 *
 * Open Library is the whole of it: keyless, free, and the only open database
 * that covers books by ISBN and by title search alike. The audiobook original
 * leaned on Audnexus for narrators and chapter lists, neither of which an ebook
 * has — so that source is gone rather than kept as a fallback.
 */
class MetadataClient(
    private val http: OkHttpClient,
    // Injectable so the lookup can be tested against a local server.
    private val openLibraryBase: String = "https://openlibrary.org",
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Resolves whatever identifier a file carries into full metadata.
     *
     * The audiobook original tried Audible first, because a ten-digit
     * identifier in an audiobook filename is usually an ISBN-shaped ASIN rather
     * than an ISBN. For ebooks that reasoning inverts: ten digits really is an
     * ISBN-10, and Open Library is the right and only source. Audible ASINs are
     * still recognised so a mixed folder doesn't send nonsense to a print
     * database — they simply have no ebook record to find.
     */
    suspend fun lookup(asin: String?, isbn: String?): OnlineMetadata? = withContext(Dispatchers.IO) {
        isbn?.let { byIsbn(it) }
            // An ASIN that is ISBN-shaped may well be a real ISBN and is worth
            // trying. Testing the *shape* rather than the length matters:
            // "B00GM47LLO" is also ten characters, and asking a print database
            // about a B0-prefixed ASIN is a wasted request every single time.
            ?: asin?.takeIf { ISBN.matches(it) }?.let { byIsbn(it) }
    }

    /**
     * Finds candidate matches for a book whose automatic match was wrong.
     *
     * An ISBN typed in directly is resolved as itself — that is the precise
     * answer and beats any search. Otherwise the text goes to Open Library's
     * keyless search, which is the one free full-text book search available.
     */
    suspend fun search(query: String, limit: Int = 15): List<MetadataCandidate> =
        withContext(Dispatchers.IO) {
            val text = query.trim()
            if (text.isEmpty()) return@withContext emptyList()

            ISBN.find(text)?.value?.let { isbn ->
                byIsbn(isbn)?.let { return@withContext listOf(it.toCandidate("Open Library")) }
            }
            searchOpenLibrary(text, limit)
        }

    private fun searchOpenLibrary(query: String, limit: Int): List<MetadataCandidate> = try {
        val url = "$openLibraryBase/search.json?q=${enc(query)}&limit=$limit" +
            "&fields=${enc("title,author_name,first_publish_year,isbn")}"
        val body = get(url)
        if (body == null) emptyList() else {
            json.parseToJsonElement(body).jsonObject["docs"]?.jsonArray.orEmpty()
                .mapNotNull { el ->
                    val d = el as? JsonObject ?: return@mapNotNull null
                    val title = d.str("title") ?: return@mapNotNull null
                    MetadataCandidate(
                        source = "Open Library",
                        title = title,
                        authors = (d["author_name"] as? JsonArray)
                            ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                        year = d["first_publish_year"]?.let { (it as? JsonPrimitive)?.content },
                        // The first ISBN is enough to fetch the full record.
                        isbn = (d["isbn"] as? JsonArray)
                            ?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.content },
                    )
                }
        }
    } catch (e: Exception) {
        Log.w(TAG, "search failed for $query", e)
        emptyList()
    }

    private fun OnlineMetadata.toCandidate(source: String) = MetadataCandidate(
        source = source,
        title = title.orEmpty(),
        authors = authors,
        year = releaseDate?.take(4),
        asin = asin,
        isbn = isbn,
        coverUrl = coverUrl,
    )

    /** Resolves a chosen candidate into the full record to apply. */
    suspend fun resolve(candidate: MetadataCandidate): OnlineMetadata? =
        lookup(candidate.asin, candidate.isbn)

    suspend fun byIsbn(isbn: String): OnlineMetadata? = withContext(Dispatchers.IO) {
        try {
            val body = get("$openLibraryBase/isbn/$isbn.json") ?: return@withContext null
            val o = json.parseToJsonElement(body).jsonObject
            // Author names sit behind a second request, keyed by /authors/OL…A.
            val authors = (o["authors"] as? JsonArray).orEmpty().mapNotNull { a ->
                val key = (a as? JsonObject)?.str("key") ?: return@mapNotNull null
                runCatching {
                    get("$openLibraryBase$key.json")
                        ?.let { json.parseToJsonElement(it).jsonObject.str("name") }
                }.getOrNull()
            }
            OnlineMetadata(
                title = o.str("title"),
                subtitle = o.str("subtitle"),
                authors = authors,
                description = o.str("description")?.stripHtml(),
                publisher = (o["publishers"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content }?.firstOrNull(),
                releaseDate = o.str("publish_date"),
                coverUrl = "https://covers.openlibrary.org/b/isbn/$isbn-L.jpg",
                isbn = isbn,
            )
        } catch (e: Exception) {
            Log.w(TAG, "openlibrary lookup failed for $isbn", e)
            null
        }
    }

    suspend fun fetchImage(url: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.bytes() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun get(url: String): String? =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string() else null
        }

    companion object {
        private const val TAG = "MetadataClient"

        private val ISBN = Regex("""(?<!\d)(97[89]\d{10}|\d{9}[\dXx])(?!\d)""")

        private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
    }
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }

private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

private fun JsonObject.names(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("name") }.orEmpty()

/** Open Library descriptions arrive as HTML fragments. */
internal fun String.stripHtml(): String =
    replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""</p>""", RegexOption.IGNORE_CASE), "\n\n")
        .replace(Regex("""<[^>]+>"""), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()
