package com.techhurts.librisinfernem.ui.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.composed
import kotlin.math.hypot

/**
 * Turns raw touches into guarded taps.
 *
 * All the judgement lives in [TouchGuard], which is pure and tested; this only
 * measures. The separation is what lets the settings screen show a live preview
 * that behaves exactly like the reader does, with no duplicated rules.
 */
fun Modifier.guardedTaps(
    settings: TouchGuard.Settings,
    enabled: Boolean = true,
    onTouch: (GuardedTouch) -> Unit,
): Modifier = composed {
    val density = LocalDensity.current
    pointerInput(settings, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            // Watched in the Initial pass so a touch is measured even when a
            // child (the WebView, the zoomable page) would otherwise consume it.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val startedAt = down.uptimeMillis
            var maxTravelPx = 0f
            // The signed offset at release, which is what says *which way* —
            // the maximum distance alone cannot tell a swipe from a wobble
            // that came back.
            var lastOffset = androidx.compose.ui.geometry.Offset.Zero
            // Any second pointer marks this as a multi-touch gesture (e.g.
            // pinch-to-zoom). We wait until every pointer has lifted and never
            // emit a tap or swipe, so pinching never turns a page.
            var multiTouch = false

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size > 1) multiTouch = true

                val pointer = event.changes.firstOrNull { it.id == down.id }
                if (pointer != null) {
                    val travelled = pointer.position - down.position
                    lastOffset = travelled
                    maxTravelPx = maxOf(maxTravelPx, hypot(travelled.x, travelled.y))
                }

                if (event.changes.none { it.pressed }) {
                    if (!multiTouch && pointer != null) {
                        val widthDp = with(density) { size.width.toDp().value }
                        val heightDp = with(density) { size.height.toDp().value }
                        val x = with(density) { down.position.x.toDp().value }
                        val y = with(density) { down.position.y.toDp().value }
                        val verdict = TouchGuard.evaluate(
                            dwellMs = pointer.uptimeMillis - startedAt,
                            movedDp = with(density) { maxTravelPx.toDp().value },
                            x = x, y = y,
                            widthDp = widthDp, heightDp = heightDp,
                            settings = settings,
                        )
                        onTouch(
                            GuardedTouch(
                                verdict = verdict,
                                zone = TouchGuard.zoneOf(x, widthDp),
                                dwellMs = pointer.uptimeMillis - startedAt,
                                movedDp = with(density) { maxTravelPx.toDp().value },
                                swipe = TouchGuard.swipeOf(
                                    dx = with(density) { lastOffset.x.toDp().value },
                                    dy = with(density) { lastOffset.y.toDp().value },
                                ),
                            )
                        )
                    }
                    break
                }
                // Deliberately never consumed: a refused touch must still be
                // free to scroll or select in the view underneath.
            }
        }
    }
}

/** One evaluated touch, including the refusals — the settings pad shows those. */
data class GuardedTouch(
    val verdict: TouchGuard.Verdict,
    val zone: TouchGuard.Zone,
    val dwellMs: Long,
    val movedDp: Float,
    /** Set when the drag was long enough to mean something. */
    val swipe: TouchGuard.Swipe = TouchGuard.Swipe.NONE,
) {
    val accepted: Boolean get() = verdict.accepted
}
