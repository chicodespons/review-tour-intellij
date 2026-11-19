package dev.dedycker.reviewtour.core

import dev.dedycker.reviewtour.core.TestTours.change
import dev.dedycker.reviewtour.core.TestTours.context
import dev.dedycker.reviewtour.core.TestTours.hunk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReviewSessionTest {

    private val tour = TestTours.pizzaTour().copy(
        flows = listOf(
            Flow("order", "Order", steps = listOf(context("s1", "C.kt", 1, 5), change("s2", "S.kt", 10, 20), change("s3", "R.kt", 1, 3))),
            Flow("report", "Report", steps = listOf(change("s4", "Rep.kt", 5, 9))),
        ),
    )
    private val hunks = listOf(hunk("S.kt", 12, 2), hunk("Rep.kt", 6, 1), hunk("build.gradle.kts", 34, 1))
    private val coverage = CoverageCalculator(IgnorePatterns.NONE).calculate(tour.steps, hunks)

    private fun session(state: ReviewState = ReviewState(tourId = tour.id), missing: Set<String> = emptySet()) =
        ReviewSession(tour, state, coverage, missing)

    private val ReviewSession.currentId: String?
        get() = when (val c = current) {
            is ReviewItem.StepItem -> c.step.id
            is ReviewItem.UncoveredItem -> "uncovered:${c.hunk.file}"
            null -> null
        }

    @Test
    fun `items are all steps in flow order then uncovered hunks`() {
        val s = session()
        assertEquals(5, s.items.size)
        assertEquals(listOf(1, 2, 3, 4), s.items.filterIsInstance<ReviewItem.StepItem>().map { it.number })
        assertEquals("report", (s.items[3] as ReviewItem.StepItem).flow.id)
        assertEquals(hunk("build.gradle.kts", 34, 1), (s.items[4] as ReviewItem.UncoveredItem).hunk)
        assertEquals(listOf(UncoveredChange("build.gradle.kts", 34, 34, false)), s.state.uncovered)
    }

    @Test
    fun `next walks through items and ends on the summary`() {
        val s = session()
        val visited = mutableListOf(s.currentId)
        repeat(5) { s.next(); visited += s.currentId }
        assertEquals(listOf("s1", "s2", "s3", "s4", "uncovered:build.gradle.kts", null), visited)
        assertTrue(s.isAtSummary)

        s.previous()
        assertEquals("uncovered:build.gradle.kts", s.currentId)
        s.goTo(0); s.previous()
        assertEquals("s1", s.currentId)
    }

    @Test
    fun `leaving a context step with next counts it as reviewed`() {
        val s = session()
        s.goTo(1) // jumping away does not
        assertEquals(StepStatus.NOT_REVIEWED, s.stepState("s1").status)
        s.goTo(0)
        s.next()
        assertEquals(StepStatus.REVIEWED, s.stepState("s1").status)
        s.next() // change step s2: Next alone does not mark it
        assertEquals(StepStatus.NOT_REVIEWED, s.stepState("s2").status)
    }

    @Test
    fun `resumes at the saved current step and records the position`() {
        val s = session(ReviewState(tourId = tour.id, currentStepId = "s3"))
        assertEquals("s3", s.currentId)
        s.goToStep("s4")
        assertEquals("s4", s.state.currentStepId)
    }

    @Test
    fun `steps with a missing file are skipped`() {
        val s = session(missing = setOf("S.kt"))
        s.next()
        assertEquals("s3", s.currentId)
        s.previous()
        assertEquals("s1", s.currentId)
        assertTrue(s.isFileMissing(tour.step("s2")!!))
    }

    @Test
    fun `mark reviewed toggles and jumps to the next item`() {
        val s = session()
        var events = 0
        s.addListener { events++ }

        s.toggleReviewed()
        assertEquals("s2", s.currentId)
        assertEquals(StepStatus.REVIEWED, s.stepState("s1").status)

        s.toggleReviewed(s.items[0])
        assertEquals(StepStatus.NOT_REVIEWED, s.stepState("s1").status)
        assertEquals("s2", s.currentId)
        assertTrue(events >= 2)
    }

    @Test
    fun `summary counts and allReviewed`() {
        val s = session()
        s.addRemark("s2", RemarkType.CHANGE_REQUEST, " take it from config ", "2026-11-18T14:20:03Z")
        s.addRemark("s4", RemarkType.COMMENT, "transactional?", "2026-11-18T14:21:00Z")
        s.markEditedByUser("s3")
        s.updateAnchor("s4", LineRange(6, 10), null, null, stale = true)

        var summary = s.summary()
        assertEquals(ReviewSummary(0, 4, 2, 1, 1, 0, 1, 1), summary)
        assertFalse(summary.allReviewed)

        repeat(5) { s.toggleReviewed() }
        summary = s.summary()
        assertTrue(summary.allReviewed, summary.toString())
        assertTrue(s.isAtSummary)
    }

    @Test
    fun `remarks get sequential ids and can be marked sent`() {
        val s = session()
        val r1 = s.addRemark("s2", RemarkType.COMMENT, "a", "t")
        val r2 = s.addRemark("s3", RemarkType.CHANGE_REQUEST, "b", "t")
        assertEquals(listOf("r1", "r2"), listOf(r1.id, r2.id))
        assertEquals("a", s.remarks().first().second.text)

        s.markRemarksSent("2026-11-18T15:00:00Z", "fix-tour")
        assertEquals(emptyList<Pair<Step, Remark>>(), s.unsentRemarks())
        assertEquals("fix-tour", s.state.fixTourId)

        s.removeRemark("s3", "r2")
        assertEquals(1, s.remarks().size)
    }

    @Test
    fun `uncovered reviewed flags survive a new coverage result`() {
        val s = session()
        s.goTo(4)
        s.toggleReviewed()
        assertTrue(s.state.uncovered.single().reviewed)

        val resumed = session(s.state)
        assertTrue(resumed.isReviewed(resumed.items[4]))
    }

    @Test
    fun `step without change and current range`() {
        val s = session()
        assertTrue(s.hasNoChange(tour.step("s3")!!))
        assertFalse(s.hasNoChange(tour.step("s1")!!))
        assertEquals(listOf(hunk("S.kt", 12, 2)), s.hunksOf(tour.step("s2")!!))
        assertEquals(LineRange(10, 20), s.currentRange(tour.step("s2")!!))
        s.updateAnchor("s2", LineRange(12, 22), "sha256:x", 0, stale = false)
        assertEquals(LineRange(12, 22), s.currentRange(tour.step("s2")!!))
    }
}
