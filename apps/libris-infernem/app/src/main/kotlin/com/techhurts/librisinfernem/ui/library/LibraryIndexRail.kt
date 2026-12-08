package com.techhurts.librisinfernem.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Total width of the rail, most of which is invisible grab area. */
val RAIL_WIDTH: Dp = 44.dp

/** Below this there is no room for a useful rail (landscape, split screen). */
private val MIN_RAIL_HEIGHT = 240.dp

private val LABEL_HEIGHT = 18.dp

/**
 * The A–Z strip down the right edge of the library.
 *
 * One pointer handler covers the whole strip rather than making each letter
 * clickable: a drag that started on "A" would never deliver events to "M", and
 * 27 tappable targets is 27 ripples and 27 semantics nodes for what is really
 * one gesture. The letters are drawn; the arithmetic decides what you hit.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryIndexRail(
    buckets: List<LibraryIndex.Bucket>,
    activeLabel: String?,
    modifier: Modifier = Modifier,
    onSelect: (LibraryIndex.Bucket) -> Unit,
) {
    if (buckets.isEmpty()) return

    val haptics = LocalHapticFeedback.current
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var bubbleY by remember { mutableIntStateOf(0) }
    var railHeightPx by remember { mutableIntStateOf(0) }

    BoxWithConstraints(modifier) {
        if (maxHeight < MIN_RAIL_HEIGHT) return@BoxWithConstraints

        // Measure rather than assume, so a large accessibility font scale
        // thins the rail out instead of overflowing it.
        val slots = (maxHeight / LABEL_HEIGHT).toInt().coerceAtLeast(1)
        val drawn = LibraryIndex.elide(buckets.map { it.label }, slots)

        /** Maps a finger position to a bucket, and fires at most once per bucket. */
        fun selectAt(y: Float) {
            if (railHeightPx <= 0) return
            val fraction = (y / railHeightPx).coerceIn(0f, 0.9999f)
            val index = (fraction * buckets.size).toInt().coerceIn(0, buckets.lastIndex)
            bubbleY = y.roundToInt()
            // Without this guard a drag re-scrolls and buzzes on every frame.
            if (index != draggingIndex) {
                draggingIndex = index
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelect(buckets[index])
            }
        }

        Column(
            modifier = Modifier
                .width(RAIL_WIDTH)
                .fillMaxHeight()
                // The rail sits exactly where the back-swipe gesture lives.
                .systemGestureExclusion()
                .onSizeChanged { railHeightPx = it.height }
                .semantics { contentDescription = "Alphabetical index" }
                .pointerInput(buckets.size, railHeightPx) {
                    awaitEachGesture {
                        // Acting on touch-down, not after touch slop, is what
                        // makes this feel like a scrubber and lets one code
                        // path serve both a tap and a drag.
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        selectAt(down.position.y)
                        drag(down.id) { change ->
                            change.consume()
                            selectAt(change.position.y)
                        }
                        draggingIndex = null
                    }
                },
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            drawn.forEach { label ->
                val bucket = buckets.firstOrNull { it.label == label }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (label == activeLabel) FontWeight.Bold else FontWeight.Normal,
                    color = if (label == activeLabel) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        // Gives TalkBack a real target per letter without
                        // installing a pointer handler that would fight the
                        // container's gesture.
                        .semantics {
                            role = Role.Button
                            contentDescription = label
                            onClick(label = "Jump to $label") {
                                bucket?.let(onSelect)
                                bucket != null
                            }
                        },
                )
            }
        }

        AnimatedVisibility(
            visible = draggingIndex != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopEnd),
        ) {
            IndexBubble(
                label = draggingIndex?.let { buckets.getOrNull(it)?.label }.orEmpty(),
                offsetY = bubbleY,
            )
        }
    }
}

/**
 * The letter under your thumb, shown clear of it. Letter only — a title would
 * make the bubble wide enough to cover the list it is helping you navigate.
 */
@Composable
private fun IndexBubble(label: String, offsetY: Int) {
    val density = LocalDensity.current
    val bubbleSize = 56.dp
    val halfHeight = with(density) { (bubbleSize / 2).roundToPx() }
    val clearOfRail = with(density) { (RAIL_WIDTH + 8.dp).roundToPx() }

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 3.dp,
        modifier = Modifier
            .offset { IntOffset(-clearOfRail, (offsetY - halfHeight).coerceAtLeast(0)) }
            .size(bubbleSize),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                // Spoken as it changes, for magnifier users who cannot see the
                // bubble their own thumb is next to.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
