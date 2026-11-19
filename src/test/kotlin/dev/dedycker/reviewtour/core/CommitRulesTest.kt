package dev.dedycker.reviewtour.core

import dev.dedycker.reviewtour.core.CommitRules.Availability
import dev.dedycker.reviewtour.core.TestTours.change
import dev.dedycker.reviewtour.core.TestTours.context
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class CommitRulesTest {

    private fun summary(reviewed: Int = 3, total: Int = 3, uncovered: Int = 0, uncoveredReviewed: Int = 0) =
        ReviewSummary(reviewed, total, 0, 0, uncovered, uncoveredReviewed, 0, 0)

    @ParameterizedTest(name = "{0}, changed={1} -> {2}")
    @CsvSource(
        "UNCOMMITTED, false, ENABLED",
        "STAGED,      false, ENABLED",
        "SNAPSHOT,    false, ENABLED",
        "COMMIT,      false, HIDDEN",
        "RANGE,       false, HIDDEN",
        "BRANCH,      false, HIDDEN",
        "COMMIT,      true,  ENABLED",
        "BRANCH,      true,  ENABLED",
    )
    fun `offered per scope`(scope: ScopeType, changed: Boolean, expected: Availability) {
        assertEquals(expected, CommitRules.availability(scope, summary(), changed))
    }

    @Test
    fun `enabled only when every step and uncovered change is reviewed`() {
        assertEquals(Availability.NOT_ALL_REVIEWED, CommitRules.availability(ScopeType.UNCOMMITTED, summary(reviewed = 2), false))
        assertEquals(Availability.NOT_ALL_REVIEWED, CommitRules.availability(ScopeType.UNCOMMITTED, summary(uncovered = 2, uncoveredReviewed = 1), false))
        assertEquals(Availability.ENABLED, CommitRules.availability(ScopeType.UNCOMMITTED, summary(uncovered = 2, uncoveredReviewed = 2), false))
    }

    @Test
    fun `changed during the review`() {
        val state = ReviewState(tourId = "t")
        assertFalse(CommitRules.changedDuringReview(state, hasOwnEdits = false))
        assertTrue(CommitRules.changedDuringReview(state, hasOwnEdits = true))
        assertTrue(CommitRules.changedDuringReview(state.copy(remarksSentAt = "2026-11-18T14:20:03Z"), false))
        assertTrue(CommitRules.changedDuringReview(state.copy(steps = mapOf("s1" to StepState(reverted = true))), false))
    }

    private fun tour(scope: ScopeType, vararg steps: Step) = Tour(
        schemaVersion = 1, id = "t", title = "Pizza order validation", createdAt = "2026-11-18T14:02:11Z",
        repository = Repository("/r"), scope = Scope(scope, "abc", "WORKTREE"),
        flows = listOf(Flow("f", "F", steps = steps.toList())),
    )

    @Test
    fun `message for uncommitted code is the title and what each change step changed`() {
        val tour = tour(
            ScopeType.UNCOMMITTED,
            context("c1", "A.kt", 1, 2),
            change("s1", "A.kt", 3, 4).copy(what = "Added validate(): checks the pizza size and allows at most 8 toppings per order, so invalid orders never reach pricing."),
            change("s2", "B.kt", 1, 2).copy(what = "Removed the old size check."),
            change("s3", "C.kt", 1, 2).copy(what = "Reverted thing."),
            change("s4", "D.kt", 1, 2).copy(what = "Removed the old size check."),
        )
        val state = ReviewState(tourId = "t", steps = mapOf("s3" to StepState(reverted = true)))
        assertEquals(
            """
            Pizza order validation

            - Added validate(): checks the pizza size and allows at most 8 toppings
              per order, so invalid orders never reach pricing.
            - Removed the old size check.
            """.trimIndent(),
            CommitRules.message(tour, state, ownEditFiles = listOf("X.kt")),
        )
    }

    @Test
    fun `message for a branch tour lists what changed during the review`() {
        val tour = tour(ScopeType.BRANCH, change("s1", "A.kt", 3, 4), change("s2", "B.kt", 1, 2).copy(title = "Old check"))
        val state = ReviewState(
            tourId = "t",
            steps = mapOf(
                "s1" to StepState(remarks = listOf(
                    Remark("r1", RemarkType.CHANGE_REQUEST, "Take the max toppings from config", "2026-11-18T14:20:03Z"),
                    Remark("r2", RemarkType.COMMENT, "Nice", "2026-11-18T14:20:03Z"),
                )),
                "s2" to StepState(reverted = true),
            ),
        )
        assertEquals(
            """
            Apply review changes: Pizza order validation

            - Take the max toppings from config
            - Revert: Old check
            - Update src/A.kt
            """.trimIndent(),
            CommitRules.message(tour, state, ownEditFiles = listOf("src/A.kt")),
        )
    }

    @Test
    fun `wrap keeps long words whole`() {
        assertEquals("- a\n  verylongword", CommitRules.wrap("- a verylongword", 5, "  "))
    }
}
