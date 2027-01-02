package com.ncorti.kotlin.template.app

import org.junit.Assert.*
import org.junit.Test

class PerformanceRulesTest {
    @Test fun stableCandidateNeedsTwoSeparatedObservations() {
        val gate = CandidateStability()
        assertTrue(gate.observe(setOf("a"), 0).isEmpty())
        assertTrue(gate.observe(setOf("a"), 75).isEmpty())
        assertEquals(setOf("a"), gate.observe(setOf("a"), 120))
        assertEquals(setOf("a"), gate.observe(setOf("a", "b"), 150))
        assertEquals(setOf("a", "b"), gate.observe(setOf("a", "b"), 270))
    }

    @Test fun changedOrMissingCandidateRestartsConfirmation() {
        val gate = CandidateStability()
        gate.observe(setOf("a-size1"), 0)
        assertTrue(gate.observe(setOf("a-size2"), 120).isEmpty())
        assertTrue(gate.observe(emptySet(), 240).isEmpty())
        assertTrue(gate.observe(setOf("a-size2"), 360).isEmpty())
        assertEquals(setOf("a-size2"), gate.observe(setOf("a-size2"), 480))
        gate.clear()
        assertTrue(gate.observe(setOf("a-size2"), 600).isEmpty())
    }

    private fun eligible(
        authority: String = "com.android.externalstorage.documents",
        root: String = "primary:Pictures/Screenshots",
        source: String = "$root/shot.png",
        target: String = "$root/Work",
        size: Long = 1234,
        supportsMove: Boolean = true,
        names: List<String> = emptyList()
    ) = NativeMoveRules.eligible(authority, root, source, target, "shot.png", "Work",
        size, supportsMove, names)

    @Test fun nativeMoveOutcomeRequiresProofAndNeverRetriesAmbiguity() {
        val moved = NativeMoveRules.Outcome.MOVED
        val fallback = NativeMoveRules.Outcome.FALLBACK
        val review = NativeMoveRules.Outcome.REVIEW
        assertEquals(moved, NativeMoveRules.outcome(true, true, true, false, true, false))
        assertEquals(fallback, NativeMoveRules.outcome(false, false, false, true, false, true))
        assertEquals(review, NativeMoveRules.outcome(false, false, true, false, true, false))
        assertEquals(review, NativeMoveRules.outcome(false, false, false, true, false, false))
        assertEquals(review, NativeMoveRules.outcome(true, false, true, false, true, false))
        assertEquals(review, NativeMoveRules.outcome(true, true, true, false, false, true))
        assertEquals(review, NativeMoveRules.outcome(true, true, false, true, true, false))
    }

    @Test fun nativeMoveOnlyForSupportedUnoccupiedLocalDirectChildren() {
        assertTrue(eligible())
        assertTrue(eligible(names = listOf("other.png")))
        assertFalse(eligible(names = listOf("SHOT.PNG")))
        assertFalse(eligible(authority = "cloud.provider"))
        assertFalse(eligible(root = "ABCD-1234:Screenshots"))
        assertFalse(eligible(source = "primary:Pictures/Other/shot.png"))
        assertFalse(eligible(target = "primary:Pictures/Screenshots/Nested/Work"))
        assertFalse(eligible(size = -1))
        assertFalse(eligible(size = 0))
        assertFalse(eligible(supportsMove = false))
    }
}
