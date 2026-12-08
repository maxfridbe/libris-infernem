package com.techhurts.librisinfernem.data.backup

/**
 * The rule for resolving a position that exists on both sides of an import.
 *
 * Kept apart from the database so the policy can be reasoned about — and
 * tested — on its own, since getting it wrong silently loses someone's place
 * in a book.
 */
object MergeDecision {

    data class Candidate(val progress: Float, val updatedAt: Long)

    /** True when the imported position should overwrite what's on the device. */
    fun shouldWrite(local: Candidate?, imported: Candidate, mode: MergeMode): Boolean {
        // Nothing to lose: a book the device has never played always takes the
        // imported position, whatever the mode.
        if (local == null) return true

        return when (mode) {
            MergeMode.REPLACE_ALL, MergeMode.PREFER_IMPORTED -> true
            MergeMode.PREFER_LOCAL -> false
            MergeMode.KEEP_NEWEST -> imported.updatedAt > local.updatedAt
            MergeMode.KEEP_FURTHEST -> imported.progress > local.progress
        }
    }
}
