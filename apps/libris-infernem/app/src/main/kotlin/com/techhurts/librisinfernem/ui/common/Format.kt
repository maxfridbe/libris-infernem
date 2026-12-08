package com.techhurts.librisinfernem.ui.common

import java.util.Locale
import java.util.concurrent.TimeUnit

/** Formatting shared by the reader, the library rows and the contents list. */
object Format {

    /**
     * How far in, as a book reader thinks of it.
     *
     * Pages when the format really has them, a percentage when it doesn't —
     * claiming "page 340" for a reflowable EPUB whose page count depends on the
     * font size would be a number that changes when you change the text size.
     */
    fun position(progress: Float, pageCount: Int, paged: Boolean): String = when {
        paged && pageCount > 0 -> "Page ${page(progress, pageCount)} of $pageCount"
        else -> "${percent(progress)}%"
    }

    /** The 1-based page a fractional progress lands on. */
    fun page(progress: Float, pageCount: Int): Int =
        if (pageCount <= 0) 0
        else ((progress * pageCount).toInt() + 1).coerceIn(1, pageCount)

    /** Length for a library row: `340 pages`, or nothing when it isn't known. */
    fun length(pageCount: Int, paged: Boolean): String = when {
        pageCount <= 0 -> "—"
        paged -> "$pageCount pages"
        // Reflowable page counts are estimates from character count, and saying
        // so is more honest than presenting an estimate as a fact.
        else -> "~$pageCount pages"
    }

    /** How much is left, phrased the way a reader thinks about it. */
    fun remaining(progress: Float, pageCount: Int, paged: Boolean): String = when {
        progress >= 1f -> "Finished"
        pageCount > 0 && paged -> "${pageCount - page(progress, pageCount) + 1} pages left"
        else -> "${100 - percent(progress)}% left"
    }

    fun percent(progress: Float): Int =
        (progress * 100).toInt().coerceIn(0, 100)

    fun bytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (unit == 0 || value >= 100) {
            String.format(Locale.US, "%.0f %s", value, units[unit])
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unit])
        }
    }

    /** `1×`, `1.5×`, `1.25×` — trailing zeros dropped rather than padded. */
    fun relativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diff = nowMs - timestampMs
        if (diff < 0) return "just now"
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        val days = TimeUnit.MILLISECONDS.toDays(diff)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "${minutes}m ago"
            hours < 24 -> "${hours}h ago"
            days < 7 -> "${days}d ago"
            else -> {
                val date = java.text.SimpleDateFormat("d MMM", Locale.getDefault())
                date.format(java.util.Date(timestampMs))
            }
        }
    }

}
