package com.techhurts.librisinfernem.data.meta

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Which source an identifier is sent to, and what comes back.
 *
 * The audiobook original asked Audible first, because a ten-digit identifier in
 * an audiobook filename is usually an ISBN-shaped ASIN rather than an ISBN. For
 * ebooks that reasoning inverts — ten digits really is an ISBN-10 — so this
 * suite pins the ordering the other way round, and pins that the audiobook
 * source is gone rather than lingering as a fallback.
 */
class MetadataClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: MetadataClient
    private val paths = mutableListOf<String>()

    private val printBook = """
        {"title":"Ancillary Justice","subtitle":"Imperial Radch, Book 1",
         "authors":[{"key":"/authors/OL1A"}],
         "publishers":["Orbit"],
         "description":"<p>On a remote, icy planet.</p>",
         "publish_date":"2013-10-01","number_of_pages":432}
    """.trimIndent()

    private val searchResults = """
        {"docs":[
          {"title":"Ancillary Justice","author_name":["Ann Leckie"],
           "first_publish_year":2013,"isbn":["9780316246620","0316246620"]},
          {"title":"Ancillary Sword","author_name":["Ann Leckie"],
           "first_publish_year":2014,"isbn":["9780316246651"]}
        ]}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                paths += path
                return when {
                    path.startsWith("/isbn/9780316246620") -> MockResponse().setBody(printBook)
                    path.startsWith("/isbn/0316246620") -> MockResponse().setBody(printBook)
                    path.startsWith("/authors/OL1A") ->
                        MockResponse().setBody("""{"name":"Ann Leckie"}""")

                    path.startsWith("/search.json") -> MockResponse().setBody(searchResults)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        client = MetadataClient(OkHttpClient(), openLibraryBase = base)
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `an ISBN resolves to the print record`() = runTest {
        val meta = client.lookup(asin = null, isbn = "9780316246620")

        assertEquals("Ancillary Justice", meta?.title)
        assertEquals("Imperial Radch, Book 1", meta?.subtitle)
        assertEquals("Orbit", meta?.publisher)
    }

    @Test
    fun `the author name is followed through its second request`() = runTest {
        // Open Library returns author *keys*, not names — a record that stopped
        // at the key would show a library full of books by nobody.
        val meta = client.lookup(asin = null, isbn = "9780316246620")

        assertEquals(listOf("Ann Leckie"), meta?.authors)
        assertTrue(paths.any { it.startsWith("/authors/OL1A") })
    }

    @Test
    fun `a ten-digit identifier is treated as an ISBN-10`() = runTest {
        // The inverted lesson: for an ebook, ten digits is an ISBN and belongs
        // at the print source, which is the only source left.
        val meta = client.lookup(asin = null, isbn = "0316246620")

        assertEquals("Ancillary Justice", meta?.title)
        assertTrue(paths.any { it.startsWith("/isbn/0316246620") })
    }

    @Test
    fun `an ISBN-shaped ASIN is still tried, since it may be indexed`() = runTest {
        client.lookup(asin = "0316246620", isbn = null)
        assertTrue(paths.any { it.startsWith("/isbn/0316246620") })
    }

    @Test
    fun `a real Audible ASIN is not sent anywhere as an ISBN`() = runTest {
        // B0-prefixed ASINs are eleven characters and unmistakably not ISBNs;
        // asking a print database about one is a wasted request every time.
        assertNull(client.lookup(asin = "B00GM47LLO", isbn = null))
        assertTrue("an ASIN was sent as an ISBN: $paths", paths.none { it.contains("B00GM47LLO") })
    }

    @Test
    fun `an unknown ISBN yields nothing rather than a wrong book`() = runTest {
        assertNull(client.lookup(asin = null, isbn = "9789999999999"))
    }

    @Test
    fun `html in the description is stripped`() = runTest {
        val meta = client.lookup(asin = null, isbn = "9780316246620")
        assertEquals("On a remote, icy planet.", meta?.description)
    }

    // ---- search ------------------------------------------------------------

    @Test
    fun `a title search returns candidates`() = runTest {
        val results = client.search("ancillary justice")

        assertEquals(2, results.size)
        assertEquals("Ancillary Justice", results[0].title)
        assertEquals(listOf("Ann Leckie"), results[0].authors)
        assertEquals("2013", results[0].year)
        // The ISBN comes back with the candidate so choosing it can fetch the
        // full record without a second search.
        assertEquals("9780316246620", results[0].isbn)
    }

    @Test
    fun `an ISBN typed into search resolves as itself`() = runTest {
        val results = client.search("9780316246620")

        assertEquals(1, results.size)
        assertEquals("Ancillary Justice", results.single().title)
        // The precise answer beats a search, so no search is issued.
        assertTrue("searched anyway: $paths", paths.none { it.startsWith("/search.json") })
    }

    @Test
    fun `an empty query asks nothing at all`() = runTest {
        assertTrue(client.search("   ").isEmpty())
        assertTrue(paths.isEmpty())
    }

    @Test
    fun `a chosen candidate resolves into the full record`() = runTest {
        val candidate = client.search("ancillary justice").first()
        val meta = client.resolve(candidate)

        assertEquals("Ancillary Justice", meta?.title)
        assertEquals("Orbit", meta?.publisher)
    }
}
