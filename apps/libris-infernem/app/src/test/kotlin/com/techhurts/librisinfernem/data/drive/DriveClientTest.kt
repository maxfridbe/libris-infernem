package com.techhurts.librisinfernem.data.drive

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class DriveClientTest {

    private val client = DriveClient(OkHttpClient(), DriveThrottle())

    // ---- link parsing ------------------------------------------------------

    @Test
    fun `parses the folder id from a shared link`() {
        assertEquals(
            "1OATRMWGphqWeuhdR1lwSc_WI9jles2gl",
            client.parseFolderId(
                "https://drive.google.com/drive/folders/1OATRMWGphqWeuhdR1lwSc_WI9jles2gl?usp=drive_link"
            ),
        )
    }

    @Test
    fun `parses links in the shapes Drive hands out`() {
        val id = "1OATRMWGphqWeuhdR1lwSc_WI9jles2gl"
        val variants = listOf(
            "https://drive.google.com/drive/folders/$id",
            "https://drive.google.com/drive/folders/$id?usp=sharing",
            "https://drive.google.com/drive/u/0/folders/$id",
            "https://drive.google.com/open?id=$id",
            "  https://drive.google.com/drive/folders/$id  ",
            id,
        )
        variants.forEach { assertEquals(it, id, client.parseFolderId(it)) }
    }

    @Test
    fun `rejects things that are not folder links`() {
        assertNull(client.parseFolderId(""))
        assertNull(client.parseFolderId("   "))
        assertNull(client.parseFolderId("hello world"))
        assertNull(client.parseFolderId("https://example.com/nothing"))
        assertNull(client.parseFolderId("short"))
    }

    // ---- download url ------------------------------------------------------

    @Test
    fun `download url carries the confirm token`() {
        val url = client.downloadUrl("1lDgKeB6pLFES_enutZHXPCOYx76zCX21")
        // Without confirm=t, Drive serves an HTML interstitial for large files
        // and ignores the Range header entirely.
        assertTrue(url, url.contains("confirm=t"))
        assertTrue(url, url.contains("id=1lDgKeB6pLFES_enutZHXPCOYx76zCX21"))
        assertTrue(url, url.startsWith("https://drive.usercontent.google.com/download"))
    }

    // ---- the escaping used by the embedded listing --------------------------

    @Test
    fun `decodes the hex escaping Drive uses`() {
        assertEquals("[[", DriveClient.unescapeJs("""\x5b\x5b"""))
        assertEquals("\"", DriveClient.unescapeJs("""\x22"""))
    }

    @Test
    fun `decodes an escaped listing fragment`() {
        val raw = """\x5b\x22file_id\x22,\x22Andy_Weir_The_Martian.m4b\x22\x5d"""
        assertEquals("""["file_id","Andy_Weir_The_Martian.m4b"]""", DriveClient.unescapeJs(raw))
    }

    @Test
    fun `decodes unicode escapes and slashes`() {
        assertEquals("audio/x-m4b", DriveClient.unescapeJs("""audio\/x-m4b"""))
        assertEquals("é", DriveClient.unescapeJs("""é"""))
        assertEquals("a\nb", DriveClient.unescapeJs("""a\nb"""))
    }

    @Test
    fun `leaves ordinary text untouched`() {
        assertEquals("plain text 123", DriveClient.unescapeJs("plain text 123"))
    }

    @Test
    fun `does not run off the end of a malformed escape`() {
        // Truncated escapes must degrade, not throw.
        assertEquals("""\x""", DriveClient.unescapeJs("""\x"""))
        assertEquals("""\u12""", DriveClient.unescapeJs("""\u12"""))
        assertEquals("""\""", DriveClient.unescapeJs("""\"""))
    }

    @Test
    fun `handles a backslash before a normal character`() {
        assertEquals("q", DriveClient.unescapeJs("""\q"""))
    }

    // ---- resource keys -----------------------------------------------------

    @Test
    fun `a legacy share link's resource key is recognised`() {
        assertEquals(
            "0-24rsGHI3Q05D6SN9Sivojg",
            client.parseResourceKey(
                "https://drive.google.com/drive/folders/0B2-thDlyVhtXN3hCOUp0Nm1TSnM" +
                    "?resourcekey=0-24rsGHI3Q05D6SN9Sivojg"
            ),
        )
    }

    @Test
    fun `the folder id is still read out of a link that carries a resource key`() {
        // The query string must not be swallowed into the id.
        assertEquals(
            "0B2-thDlyVhtXN3hCOUp0Nm1TSnM",
            client.parseFolderId(
                "https://drive.google.com/drive/folders/0B2-thDlyVhtXN3hCOUp0Nm1TSnM" +
                    "?resourcekey=0-24rsGHI3Q05D6SN9Sivojg"
            ),
        )
    }

    @Test
    fun `a modern link simply has no resource key`() {
        assertNull(
            client.parseResourceKey(
                "https://drive.google.com/drive/folders/1OATRMWGphqWeuhdR1lwSc_WI9jles2gl"
            )
        )
    }

    @Test
    fun `a remembered key becomes a header in Drive's id-slash-key form`() {
        client.rememberResourceKey("FOLDER", "KEY123")
        assertEquals("FOLDER/KEY123", client.resourceKeyHeaderFor("FOLDER"))
    }

    @Test
    fun `nothing known means no header at all`() {
        // An empty header is not the same as no header, and Drive rejects it.
        assertNull(client.resourceKeyHeaderFor("SOMETHING-UNKNOWN"))
        client.rememberResourceKey("BLANK", "")
        assertNull(client.resourceKeyHeaderFor("BLANK"))
    }

    @Test
    fun `the download url carries the key for the file itself`() {
        client.rememberResourceKey("FILE1", "KEY456")
        val url = client.downloadUrl("FILE1")
        assertTrue(url, url.contains("resourcekey=KEY456"))
        // A file with no key gets a plain url, not a trailing empty parameter.
        assertFalse(client.downloadUrl("FILE2").contains("resourcekey"))
    }

    @Test
    fun `the resource key is not swallowed by the id pattern`() {
        // The regression this pins: parsing to a bare id and rebuilding a tidy
        // URL from it drops the key, and the folder then lists zero files with
        // no error at all — indistinguishable from an empty folder.
        val link = "https://drive.google.com/drive/folders/0B2-thDlyVhtXN3hCOUp0Nm1TSnM" +
            "?resourcekey=0-24rsGHI3Q05D6SN9Sivojg"
        val id = client.parseFolderId(link)
        assertFalse("the id must not contain the query string", id!!.contains("resourcekey"))
        assertNotNull("the key must still be recoverable", client.parseResourceKey(link))
    }
}
