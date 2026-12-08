package com.techhurts.librisinfernem.data.repo

import com.techhurts.librisinfernem.data.db.ProgressEntity

/**
 * Chooses which book "continue reading" should open.
 *
 * The honest answer is the book read most recently — but not one that was only
 * opened for a moment, and not one already finished. Kept pure so the rule can
 * be tested without a database.
 */
object ResumeSelection {

    /** Below this the book was barely started; resuming it would be a guess. */
    const val MIN_PROGRESS = 0.005f

    /** Within this of the end, the book is done and resuming replays the credits. */
    const val FINISH_THRESHOLD = 0.98f

    fun pick(candidates: List<ProgressEntity>): ProgressEntity? =
        candidates
            .filter { it.progress >= MIN_PROGRESS }
            .filterNot { isEffectivelyFinished(it) }
            .maxByOrNull { it.updatedAt }

    fun isEffectivelyFinished(progress: ProgressEntity): Boolean =
        progress.progress >= FINISH_THRESHOLD

    /**
     * Reading resumes exactly where it stopped.
     *
     * The audiobook original rewound a few seconds here, to recover the words
     * lost to whatever interrupted listening. A reader has no equivalent: the
     * page you stopped on is still on the screen, and moving it would be the
     * annoyance rather than the fix.
     */
    fun startLocator(progress: ProgressEntity): String = progress.locator
}
