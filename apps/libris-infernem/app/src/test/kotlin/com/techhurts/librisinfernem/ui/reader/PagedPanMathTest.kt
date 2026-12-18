package com.techhurts.librisinfernem.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class PagedPanMathTest {

    @Test
    fun `panning inside a zoomed page never turns the page`() {
        val step = PagedPanMath.step(
            offsetX = 0f,
            offsetY = 0f,
            panX = -150f,
            panY = 40f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = 0f,
            edgeTurnThresholdPx = 100f,
            isPinching = false,
        )
        assertEquals(-150f, step.offsetX, 0.01f)
        assertEquals(40f, step.offsetY, 0.01f)
        assertEquals(0f, step.edgeOverscrollX, 0.01f)
        assertEquals(0, step.pageTurn)
    }

    @Test
    fun `panning that hits the edge clamps without immediately turning`() {
        // User starts away from the right edge and pans past it in one frame.
        val step = PagedPanMath.step(
            offsetX = -350f,
            offsetY = 0f,
            panX = -200f,
            panY = 0f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = 0f,
            edgeTurnThresholdPx = 100f,
            isPinching = false,
        )
        assertEquals(-400f, step.offsetX, 0.01f)
        assertEquals(0, step.pageTurn)
    }

    @Test
    fun `continuing to pan left at the right edge turns to the next page`() {
        val first = PagedPanMath.step(
            offsetX = -400f,
            offsetY = 0f,
            panX = -60f,
            panY = 0f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = 0f,
            edgeTurnThresholdPx = 100f,
            isPinching = false,
        )
        assertEquals(0, first.pageTurn)
        assertEquals(-60f, first.edgeOverscrollX, 0.01f)

        val second = PagedPanMath.step(
            offsetX = first.offsetX,
            offsetY = first.offsetY,
            panX = -50f,
            panY = 0f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = first.edgeOverscrollX,
            edgeTurnThresholdPx = 100f,
            isPinching = false,
        )
        assertEquals(1, second.pageTurn)
        assertEquals(0f, second.edgeOverscrollX, 0.01f)
    }

    @Test
    fun `continuing to pan right at the left edge turns to the previous page`() {
        val step = PagedPanMath.step(
            offsetX = 400f,
            offsetY = 0f,
            panX = 110f,
            panY = 0f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = 0f,
            edgeTurnThresholdPx = 100f,
            isPinching = false,
        )
        assertEquals(-1, step.pageTurn)
    }

    @Test
    fun `panning away from the edge resets overscroll`() {
        val step = PagedPanMath.step(
            offsetX = -400f,
            offsetY = 0f,
            panX = 30f,
            panY = 0f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = -80f,
            edgeTurnThresholdPx = 100f,
            isPinching = false,
        )
        assertEquals(-370f, step.offsetX, 0.01f)
        assertEquals(0f, step.edgeOverscrollX, 0.01f)
        assertEquals(0, step.pageTurn)
    }

    @Test
    fun `active pinching at an edge never turns the page`() {
        val step = PagedPanMath.step(
            offsetX = -400f,
            offsetY = 0f,
            panX = -200f,
            panY = 0f,
            maxOffsetX = 400f,
            maxOffsetY = 600f,
            edgeOverscrollX = -80f,
            edgeTurnThresholdPx = 100f,
            isPinching = true,
        )
        assertEquals(0, step.pageTurn)
        assertEquals(0f, step.edgeOverscrollX, 0.01f)
    }
}
