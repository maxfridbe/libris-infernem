package com.techhurts.librisinfernem.ui.reader

/**
 * Decides whether a touch was meant as a tap.
 *
 * Holding a tablet means resting fingers on the glass. Left alone, that turns
 * pages and starts text selections at random — the single most irritating fault
 * a reader can have. So a touch has to earn its way through four independent
 * checks, all of them adjustable, because the right numbers depend on how a
 * person holds their particular device.
 *
 * Deliberately pure: no Compose, no Android. The gesture layer supplies four
 * numbers and gets a verdict, which is also what lets Settings offer a "try it
 * here" pad that reports exactly why a touch was refused.
 */
object TouchGuard {

    /** Long enough to rule out a brush, short enough not to feel laggy. */
    const val DEFAULT_MIN_DWELL_MS = 60L

    /** Past this the finger is resting, not tapping. */
    const val DEFAULT_MAX_HOLD_MS = 400L

    /** A tap that travels this far was a drag. */
    const val DEFAULT_SLOP_DP = 12f

    /** The strip down each side where a gripping hand actually sits. */
    const val DEFAULT_EDGE_DEAD_ZONE_DP = 24f

    data class Settings(
        val minDwellMs: Long = DEFAULT_MIN_DWELL_MS,
        val maxHoldMs: Long = DEFAULT_MAX_HOLD_MS,
        val slopDp: Float = DEFAULT_SLOP_DP,
        val edgeDeadZoneDp: Float = DEFAULT_EDGE_DEAD_ZONE_DP,
    ) {
        /** Guards against a configuration that could never accept anything. */
        val isCoherent: Boolean get() = minDwellMs <= maxHoldMs
    }

    /** Why a touch was accepted or refused — surfaced in the settings preview. */
    enum class Verdict(val explanation: String) {
        ACCEPTED("Tap"),
        TOO_BRIEF("Too quick — brushed the screen"),
        HELD_TOO_LONG("Held — treated as resting your hand"),
        MOVED_TOO_FAR("Moved — treated as a swipe"),
        IN_EDGE_ZONE("Too close to the edge — where you grip"),
        ;

        val accepted: Boolean get() = this == ACCEPTED
    }

    /**
     * @param dwellMs how long the finger was down
     * @param movedDp how far it travelled between down and up
     * @param x,y where it went down, in dp from the top-left
     * @param widthDp,heightDp the size of the reading surface, in dp
     */
    fun evaluate(
        dwellMs: Long,
        movedDp: Float,
        x: Float,
        y: Float,
        widthDp: Float,
        heightDp: Float,
        settings: Settings = Settings(),
    ): Verdict {
        // The edge test runs first: a resting thumb should be reported as a
        // grip, not as whatever its duration happened to be.
        if (settings.edgeDeadZoneDp > 0f && isInEdgeZone(x, y, widthDp, heightDp, settings.edgeDeadZoneDp)) {
            return Verdict.IN_EDGE_ZONE
        }
        if (movedDp > settings.slopDp) return Verdict.MOVED_TOO_FAR
        if (dwellMs < settings.minDwellMs) return Verdict.TOO_BRIEF
        if (dwellMs > settings.maxHoldMs) return Verdict.HELD_TOO_LONG
        return Verdict.ACCEPTED
    }

    fun isInEdgeZone(
        x: Float,
        y: Float,
        widthDp: Float,
        heightDp: Float,
        edgeDp: Float,
    ): Boolean = x < edgeDp || y < edgeDp || x > widthDp - edgeDp || y > heightDp - edgeDp

    /**
     * Which third of the width a tap landed in — the page-turn zones.
     * Returned separately from the verdict so an ignored touch costs no work.
     */
    enum class Zone { PREVIOUS, MENU, NEXT }

    /** A deliberate drag, once it is long enough to be more than a wobble. */
    enum class Swipe { NONE, LEFT, RIGHT, UP, DOWN }

    /** Past this a movement is a swipe rather than a tap that wandered. */
    const val SWIPE_THRESHOLD_DP = 32f

    /**
     * What a drag was, if it was anything.
     *
     * The reader turns pages on these rather than letting the document scroll
     * itself. A flung multi-column document is tens of thousands of pixels
     * wide, and the engine cannot rasterise that fast enough to keep up — the
     * page goes blank and then reappears. Turning exactly one page per swipe
     * keeps every movement small, deliberate and rendered.
     *
     * The dominant axis wins, so a diagonal drag still does the obvious thing
     * rather than nothing.
     */
    fun swipeOf(
        dx: Float,
        dy: Float,
        threshold: Float = SWIPE_THRESHOLD_DP,
    ): Swipe {
        val horizontal = kotlin.math.abs(dx) >= kotlin.math.abs(dy)
        val travel = if (horizontal) kotlin.math.abs(dx) else kotlin.math.abs(dy)
        if (travel < threshold) return Swipe.NONE
        return when {
            horizontal && dx < 0 -> Swipe.LEFT
            horizontal -> Swipe.RIGHT
            dy < 0 -> Swipe.UP
            else -> Swipe.DOWN
        }
    }

    fun zoneOf(x: Float, widthDp: Float, menuFraction: Float = 0.34f): Zone {
        if (widthDp <= 0f) return Zone.MENU
        val fraction = (x / widthDp).coerceIn(0f, 1f)
        val half = menuFraction / 2f
        return when {
            fraction < 0.5f - half -> Zone.PREVIOUS
            fraction > 0.5f + half -> Zone.NEXT
            else -> Zone.MENU
        }
    }
}
