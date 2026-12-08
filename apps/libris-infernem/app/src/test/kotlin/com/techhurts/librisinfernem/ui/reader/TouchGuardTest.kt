package com.techhurts.librisinfernem.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Holding a tablet must not turn pages. This is the whole truth table for the
 * rule that guarantees it.
 */
class TouchGuardTest {

    private val width = 400f
    private val height = 800f
    private val settings = TouchGuard.Settings()

    /** A touch comfortably inside the page, away from the grip zones. */
    private fun evaluate(
        dwellMs: Long,
        movedDp: Float = 0f,
        x: Float = 200f,
        y: Float = 400f,
        settings: TouchGuard.Settings = this.settings,
    ) = TouchGuard.evaluate(dwellMs, movedDp, x, y, width, height, settings)

    @Test
    fun `a deliberate tap turns the page`() {
        assertEquals(TouchGuard.Verdict.ACCEPTED, evaluate(dwellMs = 150))
        assertTrue(evaluate(dwellMs = 150).accepted)
    }

    @Test
    fun `a resting thumb does nothing however long it rests`() {
        // The failure this whole class exists to prevent.
        listOf(500L, 2_000L, 30_000L).forEach { held ->
            assertEquals(
                "held ${held}ms should be ignored",
                TouchGuard.Verdict.HELD_TOO_LONG,
                evaluate(dwellMs = held),
            )
        }
    }

    @Test
    fun `a brush is too quick to count`() {
        assertEquals(TouchGuard.Verdict.TOO_BRIEF, evaluate(dwellMs = 20))
    }

    @Test
    fun `a swipe is not a tap`() {
        assertEquals(TouchGuard.Verdict.MOVED_TOO_FAR, evaluate(dwellMs = 150, movedDp = 60f))
    }

    @Test
    fun `fingers gripping the edge are ignored`() {
        // Every edge, at a duration that would otherwise be a perfect tap.
        assertEquals(TouchGuard.Verdict.IN_EDGE_ZONE, evaluate(150, x = 5f))
        assertEquals(TouchGuard.Verdict.IN_EDGE_ZONE, evaluate(150, x = width - 5f))
        assertEquals(TouchGuard.Verdict.IN_EDGE_ZONE, evaluate(150, y = 5f))
        assertEquals(TouchGuard.Verdict.IN_EDGE_ZONE, evaluate(150, y = height - 5f))
    }

    @Test
    fun `the grip zone is reported ahead of the duration`() {
        // A thumb resting on the edge should read as a grip, not as a long hold
        // — the distinction is what the settings preview explains to the user.
        assertEquals(TouchGuard.Verdict.IN_EDGE_ZONE, evaluate(dwellMs = 5_000, x = 4f))
    }

    @Test
    fun `just inside the boundaries is accepted`() {
        assertTrue(evaluate(dwellMs = settings.minDwellMs).accepted)
        assertTrue(evaluate(dwellMs = settings.maxHoldMs).accepted)
        assertTrue(evaluate(dwellMs = 150, movedDp = settings.slopDp).accepted)
        assertTrue(evaluate(dwellMs = 150, x = settings.edgeDeadZoneDp + 0.1f).accepted)
    }

    @Test
    fun `the thresholds actually follow the settings`() {
        val patient = TouchGuard.Settings(minDwellMs = 0, maxHoldMs = 5_000)
        assertTrue(evaluate(dwellMs = 3_000, settings = patient).accepted)

        val strict = TouchGuard.Settings(maxHoldMs = 100)
        assertEquals(TouchGuard.Verdict.HELD_TOO_LONG, evaluate(dwellMs = 200, settings = strict))
    }

    @Test
    fun `the edge zone can be switched off`() {
        val noEdge = TouchGuard.Settings(edgeDeadZoneDp = 0f)
        assertTrue(evaluate(dwellMs = 150, x = 1f, settings = noEdge).accepted)
    }

    @Test
    fun `a nonsensical configuration is detectable`() {
        assertTrue(TouchGuard.Settings().isCoherent)
        assertFalse(TouchGuard.Settings(minDwellMs = 900, maxHoldMs = 300).isCoherent)
    }

    @Test
    fun `every verdict explains itself`() {
        TouchGuard.Verdict.values().forEach {
            assertTrue("${it.name} needs an explanation", it.explanation.isNotBlank())
        }
    }

    // ---- page-turn zones ---------------------------------------------------

    @Test
    fun `the screen splits into back, menu and forward`() {
        assertEquals(TouchGuard.Zone.PREVIOUS, TouchGuard.zoneOf(20f, width))
        assertEquals(TouchGuard.Zone.MENU, TouchGuard.zoneOf(200f, width))
        assertEquals(TouchGuard.Zone.NEXT, TouchGuard.zoneOf(380f, width))
    }

    @Test
    fun `the menu band is symmetric about the centre`() {
        val leftEdgeOfMenu = width * (0.5f - 0.17f)
        val rightEdgeOfMenu = width * (0.5f + 0.17f)
        assertEquals(TouchGuard.Zone.MENU, TouchGuard.zoneOf(leftEdgeOfMenu + 1f, width))
        assertEquals(TouchGuard.Zone.MENU, TouchGuard.zoneOf(rightEdgeOfMenu - 1f, width))
        assertEquals(TouchGuard.Zone.PREVIOUS, TouchGuard.zoneOf(leftEdgeOfMenu - 1f, width))
        assertEquals(TouchGuard.Zone.NEXT, TouchGuard.zoneOf(rightEdgeOfMenu + 1f, width))
    }

    @Test
    fun `a zero width does not divide by zero`() {
        assertEquals(TouchGuard.Zone.MENU, TouchGuard.zoneOf(0f, 0f))
    }

    // ---- swipes ------------------------------------------------------------

    @Test
    fun `a swipe reports the way it went`() {
        val far = TouchGuard.SWIPE_THRESHOLD_DP + 10f
        assertEquals(TouchGuard.Swipe.LEFT, TouchGuard.swipeOf(dx = -far, dy = 0f))
        assertEquals(TouchGuard.Swipe.RIGHT, TouchGuard.swipeOf(dx = far, dy = 0f))
        assertEquals(TouchGuard.Swipe.UP, TouchGuard.swipeOf(dx = 0f, dy = -far))
        assertEquals(TouchGuard.Swipe.DOWN, TouchGuard.swipeOf(dx = 0f, dy = far))
    }

    @Test
    fun `a small wobble is not a swipe`() {
        // Otherwise a tap with a shaky finger would turn the page.
        assertEquals(TouchGuard.Swipe.NONE, TouchGuard.swipeOf(dx = 8f, dy = 4f))
        assertEquals(TouchGuard.Swipe.NONE, TouchGuard.swipeOf(dx = 0f, dy = 0f))
    }

    @Test
    fun `a diagonal drag does the obvious thing rather than nothing`() {
        val far = TouchGuard.SWIPE_THRESHOLD_DP + 20f
        assertEquals(TouchGuard.Swipe.LEFT, TouchGuard.swipeOf(dx = -far, dy = far * 0.5f))
        assertEquals(TouchGuard.Swipe.DOWN, TouchGuard.swipeOf(dx = far * 0.5f, dy = far))
    }

    @Test
    fun `a drag that comes back is not a swipe`() {
        // The offset at release is what counts, not how far the finger roamed:
        // a finger that wandered out and returned has asked for nothing.
        assertEquals(TouchGuard.Swipe.NONE, TouchGuard.swipeOf(dx = 2f, dy = -1f))
    }

    @Test
    fun `the threshold is well clear of the tap slop`() {
        // A movement between the two would otherwise be neither a tap nor a
        // swipe, and the page would simply not respond.
        assertTrue(TouchGuard.SWIPE_THRESHOLD_DP > TouchGuard.Settings().slopDp)
    }
}
