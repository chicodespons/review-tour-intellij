package dev.dedycker.reviewtour.core

import dev.dedycker.reviewtour.core.TestTours.change
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class OwnEditTrackerTest {

    private val s1 = change("s1", "A.kt", 10, 15)
    private val s2 = change("s2", "A.kt", 30, 35)
    private val s3 = change("s3", "B.kt", 1, 5)
    private val tour = Tour(
        schemaVersion = 1, id = "t", title = "T", createdAt = "2026-11-18T14:02:11Z",
        repository = Repository("/r"), scope = Scope(ScopeType.UNCOMMITTED, "abc", "WORKTREE"),
        flows = listOf(Flow("f", "F", steps = listOf(s1, s2, s3))),
    )
    private val ranges = tour.steps.associate { it.id to it.range }
    private val fileA = (1..40).map { "a$it" }

    @ParameterizedTest(name = "{0}-{1} after edit {2}..{3}→{4} = {5}-{6}")
    @CsvSource(
        // edit above: moves
        "10, 15,  2,  2,  4,  12, 17",
        "10, 15,  2,  4,  2,   8, 13",
        // edit below: unchanged
        "10, 15, 20, 20, 25,  10, 15",
        // edit inside: end follows
        "10, 15, 12, 12, 14,  10, 17",
        "10, 15, 11, 13, 11,  10, 13",
        // deletion overlapping the start
        "10, 15,  8, 11,  8,   8, 12",
        // deletion swallowing the whole range
        " 10, 15, 5, 20,  5,   5,  5",
    )
    fun shift(start: Int, end: Int, editStart: Int, oldEnd: Int, newEnd: Int, expStart: Int, expEnd: Int) {
        assertEquals(LineRange(expStart, expEnd), OwnEditTracker.shift(LineRange(start, end), editStart, oldEnd, newEnd))
    }

    @Test
    fun `an edit inside a step marks it and moves the steps below`() {
        val tracker = OwnEditTracker(tour, ranges, stepsFollowWorkingFiles = true)
        assertTrue(tracker.beforeChange("A.kt") { fileA })
        // Typing Enter on line 12 adds a line: s1 grows, s2 moves down.
        assertEquals(listOf("s1"), tracker.changed("A.kt", 12, 12, 13))
        assertEquals(LineRange(10, 16), tracker.liveRange("s1"))
        assertEquals(LineRange(31, 36), tracker.liveRange("s2"))
        assertEquals(LineRange(1, 5), tracker.liveRange("s3"))

        assertFalse(tracker.beforeChange("A.kt") { error("baseline is taken only once") })
        // Now s2 starts at 31.
        assertEquals(listOf("s2"), tracker.changed("A.kt", 31, 31, 31))
        assertEquals(emptyList<String>(), tracker.changed("A.kt", 20, 20, 20))
    }

    @Test
    fun `edits are the diff to the file before the first edit`() {
        val tracker = OwnEditTracker(tour, ranges, stepsFollowWorkingFiles = true)
        tracker.beforeChange("A.kt") { fileA }
        val now = fileA.toMutableList().apply { this[11] = "changed12"; this[19] = "changed20" }
        val current = mapOf("A.kt" to now)

        val edits = tracker.edits(current::get, editedSteps = listOf("s1"))
        assertEquals(listOf(LineRange(12, 12) to "s1", LineRange(20, 20) to null), edits.map { it.range to it.stepId })

        val diff = tracker.diff(current::get)!!
        assertTrue(diff.startsWith("--- a/A.kt\n+++ b/A.kt\n"), diff)
        assertTrue("-a12\n+changed12\n" in diff && "-a20\n+changed20\n" in diff, diff)
    }

    @Test
    fun `undone edits leave nothing`() {
        val tracker = OwnEditTracker(tour, ranges, stepsFollowWorkingFiles = true)
        tracker.beforeChange("A.kt") { fileA }
        assertEquals(emptyList<OwnEdit>(), tracker.edits({ fileA }, emptyList()))
        assertNull(tracker.diff { fileA })
    }

    @Test
    fun `edited steps from an earlier session are listed without a diff`() {
        val tracker = OwnEditTracker(tour, ranges, stepsFollowWorkingFiles = true)
        val edits = tracker.edits({ null }, editedSteps = listOf("s3"))
        assertEquals(listOf(OwnEdit("B.kt", LineRange(1, 5), "s3", null)), edits)
    }

    @Test
    fun `steps of commit scopes are never marked, edits are still listed`() {
        val tracker = OwnEditTracker(tour, ranges, stepsFollowWorkingFiles = false)
        tracker.beforeChange("A.kt") { fileA }
        assertEquals(emptyList<String>(), tracker.changed("A.kt", 12, 12, 12))
        val now = fileA.toMutableList().apply { this[11] = "x" }
        assertEquals(listOf(OwnEdit("A.kt", LineRange(12, 12), null, Hunk("A.kt", 12, 1, 12, 1))), tracker.edits({ now }, emptyList()))
    }

    @Test
    fun `a deleted file shows as one deletion`() {
        val tracker = OwnEditTracker(tour, ranges, stepsFollowWorkingFiles = true)
        tracker.beforeChange("B.kt") { listOf("b1", "b2") }
        assertEquals(listOf(Hunk("B.kt", 1, 2, 0, 0)), tracker.edits({ null }, emptyList()).map { it.hunk })
    }
}
