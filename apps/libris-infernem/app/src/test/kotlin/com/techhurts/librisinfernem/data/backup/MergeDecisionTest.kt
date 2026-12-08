package com.techhurts.librisinfernem.data.backup

import com.techhurts.librisinfernem.data.backup.MergeDecision.Candidate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Merge policy decides whose listening position survives a restore, so every
 * mode is checked in both directions.
 */
class MergeDecisionTest {

    private val older = Candidate(progress = 0.80f, updatedAt = 1000)
    private val newer = Candidate(progress = 0.40f, updatedAt = 9000)

    @Test
    fun `a book the device has never opened always takes the imported position`() {
        MergeMode.entries.forEach { mode ->
            assertTrue(
                mode.name,
                MergeDecision.shouldWrite(local = null, imported = older, mode = mode),
            )
        }
    }

    @Test
    fun `keep newest compares timestamps not positions`() {
        // The imported position is earlier in the book but was saved later,
        // which is exactly the case where "furthest" would be wrong.
        assertTrue(
            MergeDecision.shouldWrite(local = older, imported = newer, MergeMode.KEEP_NEWEST),
        )
        assertFalse(
            MergeDecision.shouldWrite(local = newer, imported = older, MergeMode.KEEP_NEWEST),
        )
    }

    @Test
    fun `keep newest does not overwrite on a tie`() {
        val a = Candidate(0.1f, 5000)
        val b = Candidate(0.2f, 5000)
        assertFalse(MergeDecision.shouldWrite(local = a, imported = b, MergeMode.KEEP_NEWEST))
    }

    @Test
    fun `keep furthest compares positions not timestamps`() {
        assertTrue(
            MergeDecision.shouldWrite(local = newer, imported = older, MergeMode.KEEP_FURTHEST),
        )
        assertFalse(
            MergeDecision.shouldWrite(local = older, imported = newer, MergeMode.KEEP_FURTHEST),
        )
    }

    @Test
    fun `prefer imported always wins`() {
        assertTrue(
            MergeDecision.shouldWrite(local = newer, imported = older, MergeMode.PREFER_IMPORTED),
        )
    }

    @Test
    fun `prefer local never overwrites an existing position`() {
        assertFalse(
            MergeDecision.shouldWrite(local = older, imported = newer, MergeMode.PREFER_LOCAL),
        )
    }

    @Test
    fun `replace all overwrites everything`() {
        assertTrue(
            MergeDecision.shouldWrite(local = newer, imported = older, MergeMode.REPLACE_ALL),
        )
    }

    @Test
    fun `every mode is described for the user`() {
        MergeMode.entries.forEach {
            assertTrue(it.label.isNotBlank())
            assertTrue(it.description.isNotBlank())
        }
    }
}
