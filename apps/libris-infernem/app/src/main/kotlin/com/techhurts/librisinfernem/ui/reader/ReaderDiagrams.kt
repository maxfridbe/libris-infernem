package com.techhurts.librisinfernem.ui.reader

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

/**
 * Small moving pictures of what each setting does.
 *
 * "Two columns to a page" is a sentence you have to translate; a page splitting
 * into two columns is a thing you recognise. These are drawn rather than
 * written because the settings they explain are all about layout, and layout is
 * the one thing prose is worst at describing.
 *
 * Deliberately abstract — grey bars standing in for lines of text. A legible
 * miniature page would be a worse illustration, because the eye would try to
 * read it instead of watching what moves.
 */
private val DIAGRAM_SIZE = 56.dp

/** One loop of every animation, so nothing drifts out of step with anything else. */
private const val CYCLE_MS = 2600

@Composable
fun PageLayoutDiagram(layout: PageLayout, tint: Color, modifier: Modifier = Modifier) {
    val phase by rememberInfiniteTransition(label = "layout").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(CYCLE_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )

    Canvas(modifier.size(DIAGRAM_SIZE)) {
        val page = Size(size.width, size.height)
        clipRect {
            when (layout) {
                // A page slides in from the right and settles: the movement is
                // the point, so it rests for most of the cycle.
                PageLayout.PAGED -> {
                    val slide = settle(phase)
                    drawPage(tint, Offset(page.width * (1f - slide), 0f), page, lines = 6)
                    drawPage(tint, Offset(-page.width * slide, 0f), page, lines = 6, fade = 0.35f)
                }

                PageLayout.VERTICAL_PAGED -> {
                    val slide = settle(phase)
                    drawPage(tint, Offset(0f, page.height * (1f - slide)), page, lines = 6)
                    drawPage(tint, Offset(0f, -page.height * slide), page, lines = 6, fade = 0.35f)
                }

                // Two columns to one page, which is what the eye should take
                // from it — so nothing moves at all.
                PageLayout.TWO_COLUMN -> {
                    val half = Size(page.width / 2f, page.height)
                    drawPage(tint, Offset.Zero, half, lines = 6, inset = 0.12f)
                    drawPage(tint, Offset(half.width, 0f), half, lines = 6, inset = 0.12f)
                }

                // Text drifting steadily upwards, never settling: the one
                // layout with no page boundary at all.
                PageLayout.SCROLL -> {
                    val drift = phase * lineSpacing(page)
                    drawLines(tint, Offset(0f, -drift), page, lines = 9)
                }
            }
        }
    }
}

@Composable
fun StyleModeDiagram(mode: ReaderStyleMode, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(DIAGRAM_SIZE)) {
        val page = Size(size.width, size.height)
        when (mode) {
            // The publisher's page: mixed weights, a centred heading, an
            // indent — the things a designed book has and a plain one does not.
            ReaderStyleMode.ORIGINAL -> {
                drawPage(tint, Offset.Zero, page, lines = 0)
                val spacing = lineSpacing(page)
                val left = page.width * 0.16f
                drawBar(tint, left + page.width * 0.14f, spacing, page.width * 0.4f, 1f)
                drawBar(tint, left + page.width * 0.08f, spacing * 2.4f, page.width * 0.6f, 0.75f)
                drawBar(tint, left, spacing * 3.4f, page.width * 0.68f, 0.75f)
                drawBar(tint, left, spacing * 4.4f, page.width * 0.5f, 0.75f)
                drawBar(tint, left + page.width * 0.08f, spacing * 5.6f, page.width * 0.6f, 0.55f)
            }

            // The same page, evened out: one measure, one weight, one rhythm.
            ReaderStyleMode.ENHANCED -> drawPage(tint, Offset.Zero, page, lines = 6)

            // Nothing but the words: no heading, no indent, no styling at all.
            ReaderStyleMode.STRIPPED -> {
                drawPage(tint, Offset.Zero, page, lines = 0)
                val spacing = lineSpacing(page)
                repeat(6) { i ->
                    drawBar(
                        tint,
                        page.width * 0.16f,
                        spacing * (i + 1.2f),
                        page.width * 0.68f,
                        0.5f,
                    )
                }
            }
        }
    }
}

// ---- drawing ---------------------------------------------------------------

/**
 * Slides for the first third of the cycle and rests for the remainder.
 *
 * A page that turns continuously reads as a carousel. Resting is what makes it
 * read as a page that was turned and is now being looked at.
 */
private fun settle(phase: Float): Float {
    val moving = (phase / 0.35f).coerceIn(0f, 1f)
    return 1f - (1f - moving) * (1f - moving) * (1f - moving)
}

private fun DrawScope.lineSpacing(page: Size): Float = page.height / 8f

private fun DrawScope.drawPage(
    tint: Color,
    at: Offset,
    page: Size,
    lines: Int,
    fade: Float = 1f,
    inset: Float = 0.14f,
) {
    drawRect(
        color = tint.copy(alpha = 0.10f * fade),
        topLeft = at,
        size = Size(page.width - 1f, page.height),
    )
    if (lines > 0) drawLines(tint.copy(alpha = fade), at, page, lines, inset)
}

private fun DrawScope.drawLines(
    tint: Color,
    at: Offset,
    page: Size,
    lines: Int,
    inset: Float = 0.14f,
) {
    val spacing = lineSpacing(page)
    val left = at.x + page.width * inset
    val width = page.width * (1f - inset * 2f)
    repeat(lines) { i ->
        val y = at.y + spacing * (i + 1f)
        if (y < at.y - spacing || y > at.y + page.height + spacing) return@repeat
        // The last line of a paragraph is short, which is what makes a block of
        // bars read as prose rather than as a barcode.
        val short = i % 3 == 2
        drawBar(tint, left, y, if (short) width * 0.6f else width, 0.6f)
    }
}

private fun DrawScope.drawBar(
    tint: Color,
    x: Float,
    y: Float,
    width: Float,
    alpha: Float,
) {
    drawRect(
        color = tint.copy(alpha = alpha),
        topLeft = Offset(x, y),
        size = Size(width, size.height * 0.035f),
    )
}
