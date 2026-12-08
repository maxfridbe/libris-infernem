package com.techhurts.librisinfernem.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class FormatTest {

    @Test
    fun `position reads as pages when the format really has them`() {
        assertEquals("Page 1 of 400", Format.position(0f, 400, paged = true))
        // Halfway through means 200 pages behind you, so you are reading 201.
        assertEquals("Page 201 of 400", Format.position(0.5f, 400, paged = true))
        assertEquals("Page 400 of 400", Format.position(1f, 400, paged = true))
    }

    @Test
    fun `position reads as a percentage when pages are only an estimate`() {
        // An EPUB's page count moves with the font size, so quoting a page
        // number would be a figure that changes under the reader's hands.
        assertEquals("50%", Format.position(0.5f, 400, paged = false))
        assertEquals("0%", Format.position(0f, 0, paged = false))
    }

    @Test
    fun `the page number is one-based and never runs off the end`() {
        assertEquals(1, Format.page(0f, 300))
        assertEquals(300, Format.page(1f, 300))
        // Rounding at the very end must not produce page 301.
        assertEquals(300, Format.page(0.9999f, 300))
        assertEquals(0, Format.page(0.5f, 0))
    }

    @Test
    fun `length distinguishes a real page count from an estimate`() {
        assertEquals("340 pages", Format.length(340, paged = true))
        assertEquals("~340 pages", Format.length(340, paged = false))
        assertEquals("—", Format.length(0, paged = true))
    }

    @Test
    fun `remaining describes what is left`() {
        // The page you are on counts as left to read, so this is 400-201+1.
        assertEquals("200 pages left", Format.remaining(0.5f, 400, paged = true))
        assertEquals("50% left", Format.remaining(0.5f, 400, paged = false))
    }

    @Test
    fun `a finished book says so rather than counting down to zero`() {
        assertEquals("Finished", Format.remaining(1f, 400, paged = true))
        assertEquals("Finished", Format.remaining(1f, 0, paged = false))
    }

    @Test
    fun `remaining copes with an unknown length`() {
        assertEquals("50% left", Format.remaining(0.5f, 0, paged = true))
    }

    @Test
    fun `percent is clamped to the sensible range`() {
        assertEquals(0, Format.percent(0f))
        assertEquals(50, Format.percent(0.5f))
        assertEquals(100, Format.percent(1f))
        // Progress arrives from a rendering engine and is not always trusted.
        assertEquals(0, Format.percent(-0.5f))
        assertEquals(100, Format.percent(2f))
    }

    @Test
    fun `bytes scales through the units`() {
        assertEquals("0 B", Format.bytes(0))
        assertEquals("512 B", Format.bytes(512))
        assertEquals("1.0 KB", Format.bytes(1024))
        assertEquals("1.0 MB", Format.bytes(1024L * 1024))
        assertEquals("1.0 GB", Format.bytes(1024L * 1024 * 1024))
    }

    @Test
    fun `bytes drops the decimal on large values`() {
        // 626 MB, the size of a real book in the test library.
        assertEquals("626 MB", Format.bytes(656_123_720))
    }

    @Test
    fun `bytes handles a whole library`() {
        assertEquals("184 GB", Format.bytes(197_200_000_000))
    }

    @Test
    fun `relative time reads naturally`() {
        val now = 1_700_000_000_000L
        assertEquals("just now", Format.relativeTime(now, now))
        assertEquals("5m ago", Format.relativeTime(now - TimeUnit.MINUTES.toMillis(5), now))
        assertEquals("3h ago", Format.relativeTime(now - TimeUnit.HOURS.toMillis(3), now))
        assertEquals("2d ago", Format.relativeTime(now - TimeUnit.DAYS.toMillis(2), now))
    }

    @Test
    fun `relative time falls back to a date for old entries`() {
        val now = 1_700_000_000_000L
        val old = now - TimeUnit.DAYS.toMillis(90)
        val text = Format.relativeTime(old, now)
        assertTrue(text, !text.endsWith("ago"))
    }

    @Test
    fun `a clock skew into the future is not reported as negative`() {
        val now = 1_700_000_000_000L
        assertEquals("just now", Format.relativeTime(now + 10_000, now))
    }

}
